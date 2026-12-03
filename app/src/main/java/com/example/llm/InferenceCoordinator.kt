package com.example.llm

import android.content.Context
import com.example.data.local.ImportedModelEntity
import com.example.data.local.PocketLmRepository
import com.example.data.model.BenchmarkResult
import com.example.data.model.BenchmarkRunConfig
import com.example.data.model.FlashAttentionMode
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTelemetry
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.ModelRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

data class ActiveModelState(
    val loadedModel: ImportedModelEntity? = null,
    val activeEngineType: InferenceEngineType? = null,
    val activeBackend: HardwareBackend? = null,
    val runtimeDetail: String? = null,
    val loadedWithKleidiai: Boolean? = null,
    val loadedBatchSize: Int? = null,
    val loadedUbatchSize: Int? = null,
    val loadedFlashAttention: FlashAttentionMode? = null,
    val loadedDraftActive: Boolean = false,
    val isLoading: Boolean = false,
    val loadingStatus: String? = null,
)

data class BenchmarkProgressState(
    val isRunning: Boolean = false,
    val phase: String = "",
    val progressFraction: Float = 0f,
    val elapsedMs: Long = 0L,
    val liveTokensGenerated: Int = 0,
    val liveDecodeTps: Double = 0.0,
)

class InferenceCoordinator(
    private val appContext: Context,
    private val repository: PocketLmRepository,
) {
    private val engineMutex = Mutex()
    private val litertAdapter = LiteRtLmEngineAdapter(appContext)
    private val _modelState = MutableStateFlow(ActiveModelState())
    val modelState: StateFlow<ActiveModelState> = _modelState.asStateFlow()

    private val _benchmarkProgress = MutableStateFlow(BenchmarkProgressState())
    val benchmarkProgress: StateFlow<BenchmarkProgressState> = _benchmarkProgress.asStateFlow()

    @Volatile
    private var benchmarkCancelled: Boolean = false

    private val llamaAdapter = LlamaCppEngineAdapter(
        appContext = appContext,
        onLocalPathStaged = { modelId, path ->
            repository.updateModelLocalPath(modelId, path)
        },
        onStatusUpdate = { status ->
            _modelState.update { it.copy(loadingStatus = status) }
        },
    )

    private var activeAdapter: LlmInferenceEngine? = null

    private val _telemetry = MutableStateFlow(
        InferenceTelemetry(
            appPssMb = TelemetryHelper.sampleRam(appContext).appPssMb,
            systemAvailRamMb = TelemetryHelper.sampleRam(appContext).systemAvailableMb,
        )
    )
    val telemetry: StateFlow<InferenceTelemetry> = _telemetry.asStateFlow()

    fun refreshRamTelemetry(engineLabelOverride: String? = null) {
        val ram = TelemetryHelper.sampleRam(appContext)
        _telemetry.update { current ->
            current.copy(
                appPssMb = ram.appPssMb,
                systemAvailRamMb = ram.systemAvailableMb,
                engineLabel = engineLabelOverride ?: current.engineLabel,
            )
        }
    }

    /**
     * Enforces single-model residency by default, unloading any resident model first, and
     * optionally attaches an opt-in GGUF Draft Model only when Speculative Decoding is enabled.
     */
    suspend fun loadModel(
        model: ImportedModelEntity,
        contextLength: Int,
        tuning: InferenceTuningConfig,
    ): EngineLoadResult = engineMutex.withLock {
        loadModelLocked(model, contextLength, tuning)
    }

    private suspend fun loadModelLocked(
        model: ImportedModelEntity,
        contextLength: Int,
        tuning: InferenceTuningConfig,
        explicitDraftModel: ImportedModelEntity? = null,
        hasExplicitDraftOverride: Boolean = false,
    ): EngineLoadResult {
        _modelState.update {
            it.copy(
                isLoading = true,
                loadingStatus = "Loading ${model.displayName} (${model.preferredEngine.displayName} · ${model.preferredBackend.displayName})...",
            )
        }

        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "Coordinator",
            message = "Loading ${model.displayName} (${model.preferredEngine.displayName})",
            details = "PreferredBackend=${model.preferredBackend.name}, ContextLength=$contextLength, Speculative=${tuning.enableSpeculativeDecoding}",
        )

        activeAdapter?.release()
        activeAdapter = null

        val targetAdapter: LlmInferenceEngine = when (model.preferredEngine) {
            InferenceEngineType.LITERT_LM -> litertAdapter
            InferenceEngineType.LLAMA_CPP -> llamaAdapter
        }

        val effectiveCtx = tuning.effectiveContextLength(contextLength)
        if (targetAdapter === llamaAdapter) {
            val resolvedDraft = when {
                hasExplicitDraftOverride -> explicitDraftModel
                model.role == ModelRole.CHAT && tuning.enableSpeculativeDecoding ->
                    repository.getActiveModelForRole(ModelRole.DRAFT)
                else -> null
            }
            llamaAdapter.setDraftModelForLoad(resolvedDraft)
        }

        val result = targetAdapter.loadModel(model, effectiveCtx, tuning)
        when (result) {
            is EngineLoadResult.Success -> {
                activeAdapter = targetAdapter
                val latestModel = repository.getModelById(model.id) ?: model
                val detail = targetAdapter.runtimeDetail
                val detailSuffix = if (!detail.isNullOrBlank()) " ($detail)" else ""
                val label = "${latestModel.preferredEngine.displayName}$detailSuffix · ${result.actualBackend.name}"
                _modelState.value = ActiveModelState(
                    loadedModel = latestModel,
                    activeEngineType = latestModel.preferredEngine,
                    activeBackend = result.actualBackend,
                    runtimeDetail = detail,
                    loadedWithKleidiai = if (latestModel.preferredEngine == InferenceEngineType.LLAMA_CPP) {
                        detail?.startsWith("KleidiAI") == true
                    } else {
                        null
                    },
                    loadedBatchSize = tuning.effectiveBatchSize(effectiveCtx),
                    loadedUbatchSize = tuning.effectiveUbatchSize(effectiveCtx),
                    loadedFlashAttention = tuning.flashAttentionMode,
                    loadedDraftActive = (targetAdapter === llamaAdapter && llamaAdapter.isDraftModelActive),
                    isLoading = false,
                )
                refreshRamTelemetry(engineLabelOverride = label)
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "Coordinator",
                    message = "Active model ready: ${latestModel.displayName} on $label",
                    details = result.fallbackNotice,
                )
            }
            is EngineLoadResult.Failure -> {
                activeAdapter = null
                _modelState.value = ActiveModelState(isLoading = false)
                refreshRamTelemetry(engineLabelOverride = "No model loaded")
                TechnicalLogManager.error(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "Coordinator",
                    message = "Failed to load ${model.displayName}: ${result.errorMessage}",
                )
            }
        }
        return result
    }

    suspend fun unloadActiveModel() = engineMutex.withLock {
        unloadActiveModelLocked()
    }

    private suspend fun unloadActiveModelLocked() {
        val prevName = _modelState.value.loadedModel?.displayName
        activeAdapter?.release()
        activeAdapter = null
        _modelState.value = ActiveModelState(isLoading = false)
        refreshRamTelemetry(engineLabelOverride = "Unloaded · 0 MB model RAM")
        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "Coordinator",
            message = "Unloaded active model ($prevName), 0 MB model RAM pinned",
        )
    }

    suspend fun cancelActiveGeneration() {
        activeAdapter?.cancelGeneration()
    }

    suspend fun cancelBenchmark() {
        benchmarkCancelled = true
        activeAdapter?.cancelGeneration()
    }

    suspend fun resetActiveConversationCache() {
        activeAdapter?.resetConversationCache()
    }

    suspend fun ensureChatModelLoaded(tuning: InferenceTuningConfig): EngineLoadResult {
        val state = _modelState.value
        val current = state.loadedModel
        val kleidiaiMismatch = requiresKleidiaiReload(
            loadedModel = current,
            loadedWithKleidiai = state.loadedWithKleidiai,
            tuningEnableKleidiai = tuning.enableKleidiai,
        )
        val effectiveCtx = tuning.effectiveContextLength(tuning.chatContextLength)
        val ggufParamMismatch = current != null &&
            current.preferredEngine == InferenceEngineType.LLAMA_CPP &&
            tuning.enableKleidiai &&
            (state.loadedBatchSize != tuning.effectiveBatchSize(effectiveCtx) ||
                state.loadedUbatchSize != tuning.effectiveUbatchSize(effectiveCtx) ||
                state.loadedFlashAttention != tuning.flashAttentionMode)

        if (current != null &&
            current.role == ModelRole.CHAT &&
            activeAdapter != null &&
            !kleidiaiMismatch &&
            !ggufParamMismatch
        ) {
            return EngineLoadResult.Success(
                actualBackend = state.activeBackend ?: current.preferredBackend,
            )
        }
        val activeChat = current?.takeIf { it.role == ModelRole.CHAT }
            ?: repository.getActiveModelForRole(ModelRole.CHAT)
            ?: return EngineLoadResult.Failure("No Chat Model selected. Tap Select Model to load one.")
        return loadModel(activeChat, tuning.chatContextLength, tuning)
    }

    suspend fun runBenchmark(
        config: BenchmarkRunConfig,
        baseTuning: InferenceTuningConfig,
    ): Result<BenchmarkResult> = engineMutex.withLock {
        benchmarkCancelled = false
        val targetModel = repository.getModelById(config.modelId)
            ?: return@withLock Result.failure(IllegalStateException("Selected benchmark model was not found."))

        val baselinePssMb = TelemetryHelper.sampleRam(appContext).appPssMb
        var peakPssMb = baselinePssMb

        _benchmarkProgress.value = BenchmarkProgressState(
            isRunning = true,
            phase = "Preparing memory...",
            progressFraction = 0.05f,
        )

        unloadActiveModelLocked()
        val afterUnloadPss = TelemetryHelper.sampleRam(appContext).appPssMb
        val cleanBaselinePss = minOf(baselinePssMb, afterUnloadPss)
        peakPssMb = maxOf(cleanBaselinePss, TelemetryHelper.sampleRam(appContext).appPssMb)

        val draftModel = if (config.useSpeculativeDraft && config.engineType == InferenceEngineType.LLAMA_CPP) {
            repository.getActiveModelForRole(ModelRole.DRAFT)
        } else {
            null
        }

        val benchModel = targetModel.copy(
            preferredEngine = config.engineType,
            preferredBackend = config.backend,
        )
        val clampedBatch = config.clampedBatchSize()
        val clampedUbatch = config.clampedUbatchSize()
        val benchTuning = baseTuning.copy(
            chatContextLength = config.contextLength,
            cpuThreads = config.cpuThreads,
            enableKleidiai = config.enableKleidiai,
            halfKvCache = config.halfKvCache,
            useFp16Activations = config.useFp16Activations,
            batchSize = clampedBatch,
            ubatchSize = clampedUbatch,
            flashAttentionMode = config.flashAttentionMode,
            enablePrefixCaching = false,
            enableSpeculativeDecoding = draftModel != null,
            enableThinkingMode = false,
            enableBufferedStreaming = false,
            temperature = 0.2f,
            maxGenerateTokens = if (config.useFixedTokenCount) config.targetTokens.coerceIn(32, 1024) else 512,
        )

        _benchmarkProgress.value = BenchmarkProgressState(
            isRunning = true,
            phase = "Loading ${targetModel.displayName}...",
            progressFraction = 0.15f,
        )

        val loadRes = loadModelLocked(
            model = benchModel,
            contextLength = config.contextLength,
            tuning = benchTuning,
            explicitDraftModel = draftModel,
            hasExplicitDraftOverride = true,
        )
        if (loadRes is EngineLoadResult.Failure) {
            _benchmarkProgress.value = BenchmarkProgressState()
            return@withLock Result.failure(IllegalStateException(loadRes.errorMessage))
        }

        val adapter = activeAdapter
            ?: run {
                _benchmarkProgress.value = BenchmarkProgressState()
                return@withLock Result.failure(IllegalStateException("Benchmark engine failed to remain active."))
            }

        peakPssMb = maxOf(peakPssMb, TelemetryHelper.sampleRam(appContext).appPssMb)

        val benchPrompt = buildString {
            append("Write a structured technical overview of mobile LLM inference optimizations covering ")
            append("quantized matrix multiplication, KV-cache memory bandwidth bottlenecks, prompt prefill batching, ")
            append("micro-batching L2 cache locality, FlashAttention tiled softmax execution, and speculative verification. ")
            append("Provide crisp explanations, bullet points, and quantitative intuition across paragraphs.")
        }

        val benchmarkStartMs = System.currentTimeMillis()
        val durationCapMs = if (config.useFixedTokenCount) {
            180_000L
        } else {
            config.durationSeconds.coerceIn(3, 60) * 1000L
        }

        var firstTurnTtftMs = 0L
        var totalGeneratedTokens = 0
        var totalDecodeMs = 0L
        var sumPrefillTps = 0.0
        var prefillSamples = 0

        try {
            var iteration = 0
            while (!benchmarkCancelled) {
                val now = System.currentTimeMillis()
                val totalElapsed = now - benchmarkStartMs
                if (!config.useFixedTokenCount && totalElapsed >= durationCapMs) break
                if (config.useFixedTokenCount && totalGeneratedTokens >= config.targetTokens) break

                iteration += 1
                adapter.resetConversationCache()

                val turnStartMs = System.currentTimeMillis()
                var turnFirstTokenMs = 0L
                var turnTokens = 0

                _benchmarkProgress.update {
                    it.copy(
                        phase = if (iteration == 1) "Prefill & Decode..." else "Sustained Decode (Pass $iteration)...",
                        elapsedMs = totalElapsed,
                    )
                }

                coroutineScope {
                    val timerJob = if (!config.useFixedTokenCount) {
                        launch {
                            val remaining = (durationCapMs - (System.currentTimeMillis() - benchmarkStartMs)).coerceAtLeast(1L)
                            delay(remaining)
                            adapter.cancelGeneration()
                        }
                    } else {
                        null
                    }

                    try {
                        adapter.generateStream(
                            history = emptyList(),
                            userPrompt = if (iteration == 1) benchPrompt else "$benchPrompt (Variant $iteration)",
                            systemInstruction = "Respond directly without tags. Be concise and technical.",
                            tuning = benchTuning,
                            conversationId = null,
                            loreContext = "",
                        ).collect { chunk ->
                            if (chunk.isNotEmpty()) {
                                val chunkNow = System.currentTimeMillis()
                                if (turnFirstTokenMs == 0L) {
                                    turnFirstTokenMs = chunkNow
                                    val ttft = (chunkNow - turnStartMs).coerceAtLeast(1L)
                                    if (firstTurnTtftMs == 0L) {
                                        firstTurnTtftMs = ttft
                                    }
                                }
                                turnTokens += 1
                                val runningTotal = totalGeneratedTokens + turnTokens
                                if (turnTokens % 6 == 0) {
                                    peakPssMb = maxOf(peakPssMb, TelemetryHelper.sampleRam(appContext).appPssMb)
                                    val elapsedSoFar = (chunkNow - benchmarkStartMs).coerceAtLeast(1L)
                                    val turnDecodeElapsed = (chunkNow - turnFirstTokenMs).coerceAtLeast(1L)
                                    val liveTps = if (turnTokens > 1) ((turnTokens - 1) / (turnDecodeElapsed / 1000.0)) else 0.0
                                    val frac = if (config.useFixedTokenCount) {
                                        0.2f + 0.8f * (runningTotal.toFloat() / config.targetTokens.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    } else {
                                        0.2f + 0.8f * (elapsedSoFar.toFloat() / durationCapMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                    }
                                    _benchmarkProgress.value = BenchmarkProgressState(
                                        isRunning = true,
                                        phase = "Decoding @ %.1f tok/s".format(Locale.ROOT, liveTps),
                                        progressFraction = frac,
                                        elapsedMs = elapsedSoFar,
                                        liveTokensGenerated = runningTotal,
                                        liveDecodeTps = liveTps,
                                    )
                                }
                                if (config.useFixedTokenCount && runningTotal >= config.targetTokens) {
                                    adapter.cancelGeneration()
                                }
                            }
                        }
                    } catch (_: CancellationException) {
                        // Cut cleanly at deadline or token target
                    } finally {
                        timerJob?.cancel()
                    }
                }

                val turnEndMs = System.currentTimeMillis()
                val nativeBench = adapter.consumeLastTurnBenchmark()
                if (turnFirstTokenMs > 0L && turnTokens > 0) {
                    totalDecodeMs += (turnEndMs - turnFirstTokenMs).coerceAtLeast(1L)
                    totalGeneratedTokens += nativeBench?.decodeTokenCount?.takeIf { it > 0 && it >= turnTokens } ?: turnTokens
                }
                if (nativeBench != null && nativeBench.prefillTokensPerSecond > 0.0) {
                    sumPrefillTps += nativeBench.prefillTokensPerSecond
                    prefillSamples += 1
                } else if (turnFirstTokenMs > turnStartMs) {
                    val approxPrefillTokens = (benchPrompt.length / 4.0).coerceAtLeast(24.0)
                    val approxPrefillSec = ((turnFirstTokenMs - turnStartMs).coerceAtLeast(1L)) / 1000.0
                    sumPrefillTps += approxPrefillTokens / approxPrefillSec
                    prefillSamples += 1
                }

                peakPssMb = maxOf(peakPssMb, TelemetryHelper.sampleRam(appContext).appPssMb)
                if (config.useFixedTokenCount || turnTokens == 0) break
            }

            if (benchmarkCancelled) {
                return@withLock Result.failure(IllegalStateException("Benchmark cancelled."))
            }

            val totalElapsedMs = (System.currentTimeMillis() - benchmarkStartMs).coerceAtLeast(1L)
            val finalDecodeTps = if (totalGeneratedTokens > 1 && totalDecodeMs > 0L) {
                (totalGeneratedTokens - 1) / (totalDecodeMs / 1000.0)
            } else {
                0.0
            }
            val finalPrefillTps = if (prefillSamples > 0) sumPrefillTps / prefillSamples else 0.0
            val detail = adapter.runtimeDetail?.let { " ($it)" }.orEmpty()
            val resolvedLabel = "${config.engineType.displayName}$detail · ${adapter.activeBackend.name}"
            val deltaRamMb = (peakPssMb - cleanBaselinePss).coerceAtLeast(0L)

            val result = BenchmarkResult(
                id = System.currentTimeMillis(),
                timestampMs = System.currentTimeMillis(),
                modelName = targetModel.displayName,
                engineLabel = resolvedLabel,
                durationMs = totalElapsedMs,
                contextLength = config.contextLength,
                batchSize = clampedBatch,
                ubatchSize = clampedUbatch,
                cpuThreads = config.cpuThreads,
                halfKvCache = config.halfKvCache,
                flashAttentionMode = config.flashAttentionMode,
                speculativeUsed = (adapter === llamaAdapter && llamaAdapter.isDraftModelActive),
                prefillTokensPerSecond = finalPrefillTps,
                decodeTokensPerSecond = finalDecodeTps,
                timeToFirstTokenMs = firstTurnTtftMs,
                totalTokensGenerated = totalGeneratedTokens,
                baselinePssMb = cleanBaselinePss,
                peakPssMb = peakPssMb,
                deltaRamMb = deltaRamMb,
            )

            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "Benchmark",
                message = "${result.modelName}: decode=%.1f tok/s, prefill=%.1f tok/s, TTFT=%d ms, ΔRAM=+%d MB"
                    .format(Locale.ROOT, result.decodeTokensPerSecond, result.prefillTokensPerSecond, result.timeToFirstTokenMs, result.deltaRamMb),
                details = "Engine=${result.engineLabel}, nCtx=${result.contextLength}, batch=${result.batchSize}, ubatch=${result.ubatchSize}, flash=${result.flashAttentionMode.label}, threads=${result.cpuThreads}, halfKV=${result.halfKvCache}, spec=${result.speculativeUsed}",
            )

            Result.success(result)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            unloadActiveModelLocked()
            _benchmarkProgress.value = BenchmarkProgressState()
        }
    }

    fun streamChatReply(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        conversationId: Long? = null,
        loreContext: String = "",
    ): Flow<String> {
        val adapter = activeAdapter
            ?: throw IllegalStateException("No active inference engine loaded.")
        val startMs = System.currentTimeMillis()
        var firstTokenEpochMs = 0L
        var firstTokenMs = 0L
        var tokenCount = 0

        return adapter.generateStream(
            history = history,
            userPrompt = userPrompt,
            systemInstruction = systemInstruction,
            tuning = tuning,
            conversationId = conversationId,
            loreContext = loreContext,
        )
            .onEach { chunk ->
                if (chunk.isNotEmpty()) {
                    val nowMs = System.currentTimeMillis()
                    if (firstTokenEpochMs == 0L) {
                        firstTokenEpochMs = nowMs
                        firstTokenMs = (nowMs - startMs).coerceAtLeast(1L)
                    }
                    tokenCount += 1
                    if (tokenCount % 8 == 0) {
                        val tps = computePureDecodeTps(tokenCount, firstTokenEpochMs, nowMs)
                        val ram = TelemetryHelper.sampleRam(appContext)
                        _telemetry.update {
                            it.copy(
                                tokensPerSecond = tps,
                                timeToFirstTokenMs = firstTokenMs,
                                totalTokens = tokenCount,
                                appPssMb = ram.appPssMb,
                                systemAvailRamMb = ram.systemAvailableMb,
                            )
                        }
                    }
                }
            }
            .onCompletion {
                val nowMs = System.currentTimeMillis()
                val nativeBench = adapter.consumeLastTurnBenchmark()
                val fallbackTps = computePureDecodeTps(tokenCount, firstTokenEpochMs, nowMs)
                val finalTps = nativeBench?.decodeTokensPerSecond?.takeIf { it > 0.0 } ?: fallbackTps
                val finalTtft = nativeBench?.timeToFirstTokenMs?.takeIf { it > 0L } ?: firstTokenMs
                val finalTokens = nativeBench?.decodeTokenCount?.takeIf { it > 0 } ?: tokenCount
                val resolvedBackend = adapter.activeBackend
                val detail = adapter.runtimeDetail
                val detailSuffix = if (!detail.isNullOrBlank()) " ($detail)" else ""
                val updatedLabel = "${adapter.engineType.displayName}$detailSuffix · ${resolvedBackend.name}"
                if (_modelState.value.activeBackend != resolvedBackend || _modelState.value.runtimeDetail != detail) {
                    _modelState.update { it.copy(activeBackend = resolvedBackend, runtimeDetail = detail) }
                }
                val ram = TelemetryHelper.sampleRam(appContext)
                _telemetry.update {
                    it.copy(
                        tokensPerSecond = finalTps,
                        timeToFirstTokenMs = finalTtft,
                        totalTokens = finalTokens,
                        engineLabel = updatedLabel,
                        appPssMb = ram.appPssMb,
                        systemAvailRamMb = ram.systemAvailableMb,
                    )
                }
            }
    }

    companion object {
        internal fun requiresKleidiaiReload(
            loadedModel: ImportedModelEntity?,
            loadedWithKleidiai: Boolean?,
            tuningEnableKleidiai: Boolean,
        ): Boolean {
            return loadedModel != null &&
                loadedModel.preferredEngine == InferenceEngineType.LLAMA_CPP &&
                loadedWithKleidiai != null &&
                loadedWithKleidiai != tuningEnableKleidiai
        }

        internal fun computePureDecodeTps(
            chunkCount: Int,
            firstTokenEpochMs: Long,
            nowMs: Long,
        ): Double {
            if (chunkCount < 2 || firstTokenEpochMs <= 0L) return 0.0
            val decodeSec = ((nowMs - firstTokenEpochMs).coerceAtLeast(1L)) / 1000.0
            return (chunkCount - 1) / decodeSec
        }
    }

    /**
     * Sequential Swap-Execute-Release Lorebook updater:
     * 1. Unloads Chat model so zero double-residency RAM is used.
     * 2. Loads the dedicated tiny Lorebook model at lean context (`lorebookContextLength`).
     * 3. Applies the user's editable concise rules to extract durable `UPSERT` lines.
     * 4. Releases the Lorebook model immediately so 0 MB remains pinned.
     */
    suspend fun executeLorebookUpdate(
        conversationId: Long,
        tuning: InferenceTuningConfig,
        turnWindow: Int,
        keepChatModelUnloadedAfter: Boolean,
    ): Result<Int> = engineMutex.withLock {
        val loreModel = repository.getActiveModelForRole(ModelRole.LOREBOOK)
            ?: return@withLock Result.failure(
                IllegalStateException("No dedicated Lorebook Model assigned. Assign a small model in Models.")
            )

        val messages = repository.getMessagesSnapshot(conversationId)
        if (messages.isEmpty()) {
            return@withLock Result.success(0)
        }

        val existing = repository.getEnabledLorebookEntries(conversationId)
        val extractionPrompt = LorebookEngineHelper.buildLoreExtractionPrompt(
            rulesPrompt = tuning.lorebookRulesPrompt,
            existingEntries = existing,
            recentMessages = messages,
            turnWindow = turnWindow,
        )

        val previousChatModel = _modelState.value.loadedModel?.takeIf { it.role == ModelRole.CHAT }

        _modelState.update {
            it.copy(
                isLoading = true,
                loadingStatus = "Swapping to Lorebook model (${loreModel.displayName})...",
            )
        }

        val loadRes = loadModelLocked(
            model = loreModel,
            contextLength = tuning.lorebookContextLength,
            tuning = tuning,
        )
        if (loadRes is EngineLoadResult.Failure) {
            return@withLock Result.failure(IllegalStateException(loadRes.errorMessage))
        }

        val rawOutput = try {
            _modelState.update {
                it.copy(isLoading = true, loadingStatus = "Updating Lorebook...")
            }
            activeAdapter?.generateSingleShot(
                prompt = extractionPrompt,
                systemInstruction = "Follow the Lorebook rules verbatim.",
                tuning = tuning,
                maxTokens = 220,
            ).orEmpty()
        } finally {
            // Immediately release the tiny Lorebook model to keep RAM footprint minimal
            unloadActiveModelLocked()
        }

        val updates = LorebookEngineHelper.parseLorebookUpdates(rawOutput)
        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "Lorebook",
            message = "Lorebook extraction complete: parsed ${updates.size} entries",
            details = if (updates.isNotEmpty()) updates.joinToString("\n") { "• ${it.title} [${it.keywords}]" } else "No updates emitted",
        )
        for (item in updates) {
            repository.upsertLorebookByTitle(
                title = item.title,
                keywords = item.keywords,
                content = item.content,
                conversationId = conversationId,
            )
        }
        repository.resetTurnCount(conversationId)

        if (!keepChatModelUnloadedAfter && previousChatModel != null) {
            loadModelLocked(
                model = previousChatModel,
                contextLength = tuning.chatContextLength,
                tuning = tuning,
            )
        }

        Result.success(updates.size)
    }

    suspend fun shutdownAll() {
        engineMutex.withLock {
            unloadActiveModelLocked()
        }
        litertAdapter.shutdownExecutor()
        llamaAdapter.shutdownExecutor()
    }
}
