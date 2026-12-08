package com.example.llm

import android.content.Context
import com.example.data.local.ImportedModelEntity
import com.example.data.local.PocketLmRepository
import com.example.data.model.BenchmarkResult
import com.example.data.model.BenchmarkRunConfig
import com.example.data.model.FallbackCategory
import com.example.data.model.FallbackNoticeEvent
import com.example.data.model.FlashAttentionMode
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTelemetry
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.LoadedArchitectureMetadata
import com.example.data.model.MessageRole
import com.example.data.model.ModelRole
import com.example.data.model.PromptTemplatePreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

internal object BenchmarkPromptBuilder {
    private val TOPIC_CHUNKS = listOf(
        "Analyze how grouped-query attention reduces KV-cache memory pressure across multi-turn mobile sessions without losing key-value retrieval precision.",
        "Explain the interaction between physical prefill batch size n_batch and L2-resident micro-batch size n_ubatch during matrix multiplication on ARM big cores.",
        "Compare FP16 KV storage against Q8_0 quantized key-value tensors when scaling local context windows from 1024 tokens up to 8192 tokens on 8 GB phones.",
        "Detail how tiled online softmax inside FlashAttention avoids materializing the quadratic N-squared score matrix during long-context prompt prefill.",
        "Describe speculative draft-target verification where K candidate tokens from a compact model are evaluated in a single batched target forward pass.",
        "Break down POSIX zero-copy mmap page fault behavior under Android memory pressure versus buffered allocation for quantized GGUF weight tensors.",
        "Evaluate OpenCL shader disk caching and FP16 activation tradeoffs for on-device transformer execution on modern mobile GPUs.",
        "Outline deterministic cache key invalidation strategies so incremental multi-turn prefix reuse stays strictly consistent across edited chat histories.",
    )

    fun buildSyntheticTurnPrompt(
        turnIndex: Int,
        targetTokens: Int,
        previousAssistantReply: String?,
    ): String {
        val safeTargetTokens = targetTokens.coerceIn(32, 2048)
        val targetChars = (safeTargetTokens * 4).coerceAtLeast(120)
        return buildString(targetChars + 64) {
            append("Turn ").append(turnIndex + 1).append(": ")
            val priorAnchor = previousAssistantReply
                ?.trim()
                ?.lineSequence()
                ?.firstOrNull { it.isNotBlank() }
                ?.take(72)
            if (!priorAnchor.isNullOrBlank()) {
                append("Building directly on your point (\"").append(priorAnchor).append("\"), ")
            }
            var chunkIdx = turnIndex % TOPIC_CHUNKS.size
            while (length < targetChars) {
                if (isNotEmpty() && this[length - 1] != ' ') append(' ')
                append(TOPIC_CHUNKS[chunkIdx % TOPIC_CHUNKS.size])
                chunkIdx += 1
            }
            append(" Summarize the core mechanism clearly in concise technical prose.")
        }
    }
}

data class ActiveModelState(
    val loadedModel: ImportedModelEntity? = null,
    val activeEngineType: InferenceEngineType? = null,
    val activeBackend: HardwareBackend? = null,
    val runtimeDetail: String? = null,
    val loadedWithKleidiai: Boolean? = null,
    val loadedVulkanGpuLayers: Int? = null,
    val loadedBatchSize: Int? = null,
    val loadedUbatchSize: Int? = null,
    val loadedFlashAttention: FlashAttentionMode? = null,
    val architecture: LoadedArchitectureMetadata? = null,
    val fallbackNotices: List<FallbackNoticeEvent> = emptyList(),
    val contextOccupancy: Pair<Int, Int>? = null,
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
        onFallbackNoticesChanged = { adapterNotices ->
            _modelState.update { current ->
                val vmNotices = current.fallbackNotices.filter {
                    it.category == FallbackCategory.THINKING || it.category == FallbackCategory.CONTEXT
                }
                val merged = (adapterNotices + vmNotices).distinctBy { it.category }
                current.copy(fallbackNotices = merged)
            }
        },
    )

    private var activeAdapter: LlmInferenceEngine? = null

    private val _telemetry = MutableStateFlow(
        TelemetryHelper.sampleRam(appContext, fastRssOnly = true).let { ram ->
            InferenceTelemetry(
                appPssMb = ram.appPssMb,
                systemAvailRamMb = ram.systemAvailableMb,
            )
        }
    )
    val telemetry: StateFlow<InferenceTelemetry> = _telemetry.asStateFlow()

    fun refreshRamTelemetry(engineLabelOverride: String? = null) {
        val ram = TelemetryHelper.sampleRam(appContext, fastRssOnly = true)
        _telemetry.update { current ->
            current.copy(
                appPssMb = ram.appPssMb,
                systemAvailRamMb = ram.systemAvailableMb,
                engineLabel = engineLabelOverride ?: current.engineLabel,
            )
        }
    }

    /**
     * Enforces single-model residency by default, unloading any resident model first.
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
        isBenchmarkRun: Boolean = false,
    ): EngineLoadResult {
        val effectiveBackend = if (model.preferredEngine == InferenceEngineType.LITERT_LM) {
            HardwareBackend.GPU
        } else {
            model.preferredBackend
        }
        val backendDisplay = effectiveBackend.displayNameForEngine(model.preferredEngine)
        _modelState.update {
            it.copy(
                isLoading = true,
                loadingStatus = "Loading ${model.displayName} (${model.preferredEngine.displayName} · $backendDisplay)...",
            )
        }

        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "Coordinator",
            message = "Loading ${model.displayName} (${model.preferredEngine.displayName})",
            details = "Backend=$backendDisplay, ContextLength=$contextLength, Benchmark=$isBenchmarkRun",
        )

        activeAdapter?.release()
        activeAdapter = null

        val targetAdapter: LlmInferenceEngine = when (model.preferredEngine) {
            InferenceEngineType.LITERT_LM -> {
                litertAdapter.nextLoadIsBenchmark = isBenchmarkRun
                litertAdapter
            }
            InferenceEngineType.LLAMA_CPP -> llamaAdapter
        }

        val effectiveCtx = tuning.effectiveContextLength(contextLength)
        val result = targetAdapter.loadModel(model, effectiveCtx, tuning)
        when (result) {
            is EngineLoadResult.Success -> {
                activeAdapter = targetAdapter
                val latestModel = repository.getModelById(model.id) ?: model
                val detail = targetAdapter.runtimeDetail
                val detailSuffix = if (!detail.isNullOrBlank()) " ($detail)" else ""
                val label = "${latestModel.preferredEngine.displayName}$detailSuffix · ${result.actualBackend.name}"
                val resolvedArch = result.architecture ?: targetAdapter.loadedArchitecture
                val resolvedNotices = (result.fallbackNotices.ifEmpty { targetAdapter.fallbackNotices })
                    .distinctBy { it.category }
                _modelState.value = ActiveModelState(
                    loadedModel = latestModel,
                    activeEngineType = latestModel.preferredEngine,
                    activeBackend = result.actualBackend,
                    runtimeDetail = detail,
                    loadedWithKleidiai = if (latestModel.preferredEngine == InferenceEngineType.LLAMA_CPP) {
                        detail?.contains("KleidiAI") == true
                    } else {
                        null
                    },
                    loadedVulkanGpuLayers = if (latestModel.preferredEngine == InferenceEngineType.LLAMA_CPP && result.actualBackend == HardwareBackend.GPU) {
                        tuning.vulkanGpuLayers
                    } else {
                        null
                    },
                    loadedBatchSize = tuning.effectiveBatchSize(effectiveCtx),
                    loadedUbatchSize = tuning.effectiveUbatchSize(effectiveCtx),
                    loadedFlashAttention = tuning.flashAttentionMode,
                    architecture = resolvedArch,
                    fallbackNotices = resolvedNotices,
                    contextOccupancy = targetAdapter.currentContextOccupancy(),
                    isLoading = false,
                )
                refreshRamTelemetry(engineLabelOverride = label)
                val archLog = resolvedArch?.let {
                    " | Arch=${it.arch} (${it.family.label}, recurrent=${it.isRecurrent}, hybrid=${it.isHybrid}, canShift=${it.canShift})"
                }.orEmpty()
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "Coordinator",
                    message = "Active model ready: ${latestModel.displayName} on $label",
                    details = listOfNotNull(result.fallbackNotice, archLog.takeIf { it.isNotBlank() }).joinToString(""),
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
        _modelState.update { it.copy(contextOccupancy = activeAdapter?.currentContextOccupancy()) }
    }

    fun getContextOccupancy(): Pair<Int, Int>? = activeAdapter?.currentContextOccupancy()

    fun updateLoadedTemplatePreset(preset: PromptTemplatePreset) {
        llamaAdapter.updateLoadedModelTemplatePreset(preset)
        _modelState.update { state ->
            state.copy(
                loadedModel = state.loadedModel?.copy(promptTemplateOverride = preset),
            )
        }
    }

    fun recordFallbackNotice(event: FallbackNoticeEvent) {
        _modelState.update { current ->
            val updated = current.fallbackNotices.toMutableList()
            val existingIdx = updated.indexOfFirst { it.category == event.category }
            if (existingIdx >= 0) {
                updated[existingIdx] = event
            } else {
                updated.add(event)
            }
            current.copy(fallbackNotices = updated)
        }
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
            (tuning.enableKleidiai || state.activeBackend == HardwareBackend.GPU) &&
            (state.loadedBatchSize != tuning.effectiveBatchSize(effectiveCtx) ||
                state.loadedUbatchSize != tuning.effectiveUbatchSize(effectiveCtx) ||
                state.loadedFlashAttention != tuning.flashAttentionMode ||
                (current.preferredBackend == HardwareBackend.GPU && state.loadedVulkanGpuLayers != tuning.vulkanGpuLayers))

        val latestRepoChat = repository.getActiveModelForRole(ModelRole.CHAT)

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
        val activeChat = latestRepoChat
            ?: current?.takeIf { it.role == ModelRole.CHAT }
            ?: return EngineLoadResult.Failure("No Chat Model selected. Tap Select Model to load one.")
        return loadModel(activeChat, tuning.chatContextLength, tuning)
    }

    /**
     * Multi-turn realistic conversation benchmark: runs [config.turnCount] sequential turns
     * within one persistent KV cache (no KV wipe between turns) using synthetic user prompts
     * scaled to [config.averagePromptTokens] and genuine model assistant replies.
     */
    suspend fun runBenchmark(
        config: BenchmarkRunConfig,
        baseTuning: InferenceTuningConfig,
    ): Result<BenchmarkResult> = engineMutex.withLock {
        benchmarkCancelled = false
        val targetModel = repository.getModelById(config.modelId)
            ?: return@withLock Result.failure(IllegalStateException("Selected benchmark model was not found."))

        val safeTurns = config.turnCount.coerceIn(1, 12)
        val safeAvgPromptTokens = config.averagePromptTokens.coerceIn(32, 2048)
        val safeMaxReplyTokens = config.maxTokensPerTurn.coerceIn(64, 256)

        val baselinePssMb = TelemetryHelper.sampleRam(appContext, fastRssOnly = true).appPssMb
        var peakPssMb = baselinePssMb

        _benchmarkProgress.value = BenchmarkProgressState(
            isRunning = true,
            phase = "Preparing memory...",
            progressFraction = 0.04f,
        )

        unloadActiveModelLocked()
        val afterUnloadPss = TelemetryHelper.sampleRam(appContext, fastRssOnly = true).appPssMb
        val cleanBaselinePss = minOf(baselinePssMb, afterUnloadPss)
        peakPssMb = maxOf(cleanBaselinePss, afterUnloadPss)

        val enforcedBackend = if (config.engineType == InferenceEngineType.LITERT_LM) {
            HardwareBackend.GPU
        } else {
            config.backend
        }

        val benchModel = targetModel.copy(
            preferredEngine = config.engineType,
            preferredBackend = enforcedBackend,
        )
        val clampedBatch = config.clampedBatchSize()
        val clampedUbatch = config.clampedUbatchSize()
        val benchTuning = baseTuning.copy(
            chatContextLength = config.contextLength,
            cpuThreads = config.cpuThreads,
            prefillThreads = config.prefillThreads,
            enableKleidiai = config.enableKleidiai,
            vulkanGpuLayers = config.vulkanGpuLayers,
            halfKvCache = config.halfKvCache,
            useFp16Activations = config.useFp16Activations,
            batchSize = clampedBatch,
            ubatchSize = clampedUbatch,
            flashAttentionMode = config.flashAttentionMode,
            enablePrefixCaching = true,
            enableThinkingMode = false,
            lineDisplayDurationMs = 0,
            temperature = 0.2f,
            maxGenerateTokens = safeMaxReplyTokens,
        )

        _benchmarkProgress.value = BenchmarkProgressState(
            isRunning = true,
            phase = "Loading ${targetModel.displayName} (nCtx=${config.contextLength})...",
            progressFraction = 0.12f,
        )

        val loadRes = loadModelLocked(
            model = benchModel,
            contextLength = config.contextLength,
            tuning = benchTuning,
            isBenchmarkRun = true,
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

        peakPssMb = maxOf(peakPssMb, TelemetryHelper.sampleRam(appContext, fastRssOnly = true).appPssMb)

        val benchmarkStartMs = System.currentTimeMillis()
        val benchmarkConvId = -benchmarkStartMs
        val benchHistory = mutableListOf<ChatTurn>()
        val benchSystemPrompt = "Respond directly without tags. Be concise and technical."

        var firstTurnTtftMs = 0L
        var totalGeneratedTokens = 0
        var totalDecodeMs = 0L
        var totalPrefillTokens = 0
        var totalPrefillSec = 0.0
        var lastReply: String? = null

        try {
            for (turnIdx in 0 until safeTurns) {
                if (benchmarkCancelled) break

                val turnPrompt = BenchmarkPromptBuilder.buildSyntheticTurnPrompt(
                    turnIndex = turnIdx,
                    targetTokens = safeAvgPromptTokens,
                    previousAssistantReply = lastReply,
                )
                val turnStartMs = System.currentTimeMillis()
                var turnFirstTokenMs = 0L
                var turnTokens = 0
                val replyBuffer = StringBuilder()

                _benchmarkProgress.value = BenchmarkProgressState(
                    isRunning = true,
                    phase = "Turn ${turnIdx + 1}/$safeTurns · Prefill (~$safeAvgPromptTokens tok)...",
                    progressFraction = 0.15f + 0.85f * (turnIdx.toFloat() / safeTurns.toFloat()),
                    elapsedMs = (turnStartMs - benchmarkStartMs).coerceAtLeast(1L),
                    liveTokensGenerated = totalGeneratedTokens,
                )

                try {
                    adapter.generateStream(
                        history = benchHistory.toList(),
                        userPrompt = turnPrompt,
                        systemInstruction = benchSystemPrompt,
                        tuning = benchTuning,
                        conversationId = benchmarkConvId,
                        loreContext = "",
                    ).collect { chunk ->
                        if (chunk.isNotEmpty()) {
                            val now = System.currentTimeMillis()
                            if (turnFirstTokenMs == 0L) {
                                turnFirstTokenMs = now
                                val ttft = (now - turnStartMs).coerceAtLeast(1L)
                                if (firstTurnTtftMs == 0L) {
                                    firstTurnTtftMs = ttft
                                }
                            }
                            replyBuffer.append(chunk)
                            turnTokens += 1
                        }
                    }
                } catch (_: CancellationException) {
                    break
                }

                val turnEndMs = System.currentTimeMillis()
                val nativeBench = adapter.consumeLastTurnBenchmark()

                val turnDecoded = nativeBench?.decodeTokenCount?.takeIf { it > 0 && it >= turnTokens } ?: turnTokens
                val turnDecodeElapsedMs = if (turnFirstTokenMs > 0L) (turnEndMs - turnFirstTokenMs).coerceAtLeast(1L) else 0L
                if (turnDecoded > 0 && turnDecodeElapsedMs > 0L) {
                    totalGeneratedTokens += turnDecoded
                    totalDecodeMs += turnDecodeElapsedMs
                }

                val measuredPrefillTok = nativeBench?.prefillTokenCount?.takeIf { it > 0 }
                    ?: (turnPrompt.length / 4).coerceAtLeast(16)
                totalPrefillTokens += measuredPrefillTok
                if (nativeBench != null && nativeBench.prefillTokensPerSecond > 0.0) {
                    totalPrefillSec += measuredPrefillTok.toDouble() / nativeBench.prefillTokensPerSecond
                } else if (turnFirstTokenMs > turnStartMs) {
                    totalPrefillSec += ((turnFirstTokenMs - turnStartMs).coerceAtLeast(1L)) / 1000.0
                }

                val replyText = replyBuffer.toString().trim()
                if (replyText.isNotEmpty()) {
                    benchHistory.add(ChatTurn(MessageRole.USER, turnPrompt))
                    benchHistory.add(ChatTurn(MessageRole.ASSISTANT, replyText))
                    lastReply = replyText
                }

                // Sample lightweight VmRSS cleanly at turn boundaries (zero decode loop interference)
                peakPssMb = maxOf(peakPssMb, TelemetryHelper.sampleRam(appContext, fastRssOnly = true).appPssMb)

                val turnDecodeTps = if (turnDecoded > 1 && turnDecodeElapsedMs > 0L) {
                    (turnDecoded - 1) / (turnDecodeElapsedMs / 1000.0)
                } else {
                    0.0
                }
                _benchmarkProgress.value = BenchmarkProgressState(
                    isRunning = true,
                    phase = "Turn ${turnIdx + 1}/$safeTurns done @ %.1f tok/s".format(Locale.ROOT, turnDecodeTps),
                    progressFraction = 0.15f + 0.85f * ((turnIdx + 1).toFloat() / safeTurns.toFloat()),
                    elapsedMs = (turnEndMs - benchmarkStartMs).coerceAtLeast(1L),
                    liveTokensGenerated = totalGeneratedTokens,
                    liveDecodeTps = turnDecodeTps,
                )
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
            val finalPrefillTps = if (totalPrefillTokens > 0 && totalPrefillSec > 0.0) {
                totalPrefillTokens.toDouble() / totalPrefillSec
            } else {
                0.0
            }
            val detail = adapter.runtimeDetail?.let { " ($it)" }.orEmpty()
            val resolvedLabel = "${config.engineType.displayName}$detail · ${adapter.activeBackend.name}"
            val deltaRamMb = (peakPssMb - cleanBaselinePss).coerceAtLeast(0L)

            val result = BenchmarkResult(
                id = System.currentTimeMillis(),
                timestampMs = System.currentTimeMillis(),
                modelName = targetModel.displayName,
                engineLabel = resolvedLabel,
                durationMs = totalElapsedMs,
                turnCount = safeTurns,
                averagePromptTokens = safeAvgPromptTokens,
                totalPrefillTokens = totalPrefillTokens,
                contextLength = config.contextLength,
                batchSize = clampedBatch,
                ubatchSize = clampedUbatch,
                cpuThreads = config.cpuThreads,
                halfKvCache = config.halfKvCache,
                flashAttentionMode = config.flashAttentionMode,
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
                message = "${result.modelName} ($safeTurns turns · ~${safeAvgPromptTokens} tok): decode=%.1f tok/s, prefill=%.1f tok/s, TTFT=%d ms, ΔRAM=+%d MB"
                    .format(Locale.ROOT, result.decodeTokensPerSecond, result.prefillTokensPerSecond, result.timeToFirstTokenMs, result.deltaRamMb),
                details = "Engine=${result.engineLabel}, nCtx=${result.contextLength}, batch=${result.batchSize}, ubatch=${result.ubatchSize}, flash=${result.flashAttentionMode.label}, threads=${result.cpuThreads}, halfKV=${result.halfKvCache}",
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
                    // Pure arithmetic UI telemetry update every 12 tokens — zero Binder IPC during decode
                    if (tokenCount % 12 == 0) {
                        val tps = computePureDecodeTps(tokenCount, firstTokenEpochMs, nowMs)
                        _telemetry.update {
                            it.copy(
                                tokensPerSecond = tps,
                                timeToFirstTokenMs = firstTokenMs,
                                totalTokens = tokenCount,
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
                val occupancy = adapter.currentContextOccupancy()
                val adapterNotices = adapter.fallbackNotices
                _modelState.update { current ->
                    val vmNotices = current.fallbackNotices.filter {
                        it.category == FallbackCategory.THINKING || it.category == FallbackCategory.CONTEXT
                    }
                    val mergedNotices = (adapterNotices + vmNotices).distinctBy { it.category }
                    current.copy(
                        activeBackend = resolvedBackend,
                        runtimeDetail = detail,
                        fallbackNotices = mergedNotices,
                        contextOccupancy = occupancy,
                    )
                }
                val ram = TelemetryHelper.sampleRam(appContext, fastRssOnly = true)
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

    suspend fun executeLorebookUpdate(
        conversationId: Long,
        tuning: InferenceTuningConfig,
        turnWindow: Int,
        keepChatModelUnloadedAfter: Boolean,
    ): Result<Int> = engineMutex.withLock {
        val dedicatedLoreModel = repository.getActiveModelForRole(ModelRole.LOREBOOK)
        val previousChatModel = _modelState.value.loadedModel?.takeIf { it.role == ModelRole.CHAT }
        val fallbackChatModel = previousChatModel ?: repository.getActiveModelForRole(ModelRole.CHAT)
        val loreModel = dedicatedLoreModel ?: fallbackChatModel
            ?: return@withLock Result.failure(
                IllegalStateException("No Lorebook or Chat model available to extract Lorebook updates.")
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

        val reuseLoadedChatModel = dedicatedLoreModel == null &&
            activeAdapter != null &&
            previousChatModel?.id == loreModel.id

        val rawOutput = if (reuseLoadedChatModel) {
            try {
                _modelState.update {
                    it.copy(
                        isLoading = true,
                        loadingStatus = "Extracting Lorebook via active Chat model (${loreModel.displayName})...",
                    )
                }
                activeAdapter?.generateSingleShot(
                    prompt = extractionPrompt,
                    systemInstruction = "Follow the Lorebook rules verbatim.",
                    tuning = tuning,
                    maxTokens = 220,
                ).orEmpty()
            } finally {
                if (keepChatModelUnloadedAfter) {
                    unloadActiveModelLocked()
                } else {
                    activeAdapter?.resetConversationCache()
                    _modelState.update {
                        it.copy(
                            isLoading = false,
                            loadingStatus = null,
                            contextOccupancy = activeAdapter?.currentContextOccupancy(),
                        )
                    }
                }
            }
        } else {
            val swapLabel = if (dedicatedLoreModel != null) {
                "Swapping to Lorebook model (${loreModel.displayName})..."
            } else {
                "Loading Chat model (${loreModel.displayName}) for Lorebook extraction..."
            }
            _modelState.update {
                it.copy(
                    isLoading = true,
                    loadingStatus = swapLabel,
                )
            }

            val loadRes = loadModelLocked(
                model = loreModel,
                contextLength = if (dedicatedLoreModel != null) tuning.lorebookContextLength else tuning.chatContextLength,
                tuning = tuning,
            )
            if (loadRes is EngineLoadResult.Failure) {
                return@withLock Result.failure(IllegalStateException(loadRes.errorMessage))
            }

            try {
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
                unloadActiveModelLocked()
            }
        }

        val updates = LorebookEngineHelper.parseLorebookUpdates(rawOutput)
        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "Lorebook",
            message = "Lorebook extraction complete (${if (dedicatedLoreModel != null) "dedicated" else "chat-model fallback"}): parsed ${updates.size} entries",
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

        if (!reuseLoadedChatModel && !keepChatModelUnloadedAfter && previousChatModel != null) {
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
