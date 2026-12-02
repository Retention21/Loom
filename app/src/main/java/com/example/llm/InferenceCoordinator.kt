package com.example.llm

import android.content.Context
import com.example.data.local.ImportedModelEntity
import com.example.data.local.PocketLmRepository
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTelemetry
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.ModelRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ActiveModelState(
    val loadedModel: ImportedModelEntity? = null,
    val activeEngineType: InferenceEngineType? = null,
    val activeBackend: HardwareBackend? = null,
    val runtimeDetail: String? = null,
    val loadedWithKleidiai: Boolean? = null,
    val isLoading: Boolean = false,
    val loadingStatus: String? = null,
)

class InferenceCoordinator(
    private val appContext: Context,
    private val repository: PocketLmRepository,
) {
    private val engineMutex = Mutex()
    private val litertAdapter = LiteRtLmEngineAdapter(appContext)
    private val _modelState = MutableStateFlow(ActiveModelState())
    val modelState: StateFlow<ActiveModelState> = _modelState.asStateFlow()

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
     * Strictly guarantees single-model residency: unloads any resident model before
     * loading the requested model with its chosen engine and CPU/GPU backend.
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
            message = "Enforcing single-model residency: loading ${model.displayName} (${model.preferredEngine.displayName})",
            details = "PreferredBackend=${model.preferredBackend.name}, ContextLength=$contextLength",
        )

        // Strict single-model residency: release any currently loaded engine first
        activeAdapter?.release()
        activeAdapter = null

        val targetAdapter: LlmInferenceEngine = when (model.preferredEngine) {
            InferenceEngineType.LITERT_LM -> litertAdapter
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
                _modelState.value = ActiveModelState(
                    loadedModel = latestModel,
                    activeEngineType = latestModel.preferredEngine,
                    activeBackend = result.actualBackend,
                    runtimeDetail = detail,
                    loadedWithKleidiai = if (latestModel.preferredEngine == InferenceEngineType.LLAMA_CPP) {
                        detail == "KleidiAI"
                    } else {
                        null
                    },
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

    suspend fun resetActiveConversationCache() {
        activeAdapter?.resetConversationCache()
    }

    suspend fun ensureChatModelLoaded(tuning: InferenceTuningConfig): EngineLoadResult {
        val current = _modelState.value.loadedModel
        val kleidiaiMismatch = requiresKleidiaiReload(
            loadedModel = current,
            loadedWithKleidiai = _modelState.value.loadedWithKleidiai,
            tuningEnableKleidiai = tuning.enableKleidiai,
        )
        if (current != null && current.role == ModelRole.CHAT && activeAdapter != null && !kleidiaiMismatch) {
            return EngineLoadResult.Success(
                actualBackend = _modelState.value.activeBackend ?: current.preferredBackend,
            )
        }
        val activeChat = current?.takeIf { it.role == ModelRole.CHAT }
            ?: repository.getActiveModelForRole(ModelRole.CHAT)
            ?: return EngineLoadResult.Failure("No Chat Model selected. Tap Select Model to load one.")
        return loadModel(activeChat, tuning.chatContextLength, tuning)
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
