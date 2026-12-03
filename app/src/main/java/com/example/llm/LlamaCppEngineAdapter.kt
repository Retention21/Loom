package com.example.llm

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.data.local.ImportedModelEntity
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.LlamaBridge
import com.llamatik.core.platform.LlamaSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal object LlamaPromptContinuationHelper {
    fun extractIncrementalDelta(
        previousPromptPlusReply: String,
        newFullPrompt: String,
    ): String? {
        if (previousPromptPlusReply.isEmpty()) return null
        if (!newFullPrompt.startsWith(previousPromptPlusReply)) return null
        val delta = newFullPrompt.substring(previousPromptPlusReply.length)
        return delta.takeIf { it.isNotEmpty() }
    }
}

class LlamaCppEngineAdapter(
    private val appContext: Context,
    private val onLocalPathStaged: (suspend (Long, String) -> Unit)? = null,
    private val onStatusUpdate: ((String) -> Unit)? = null,
) : LlmInferenceEngine {

    private data class SessionSnapshot(
        val conversationId: Long,
        val modelId: Long,
        val systemInstruction: String,
        val enableThinkingMode: Boolean,
        val lastFormattedPrompt: String,
        val lastReplyRaw: String,
        val recordedTurns: List<ChatTurn>,
        val expectedNextHistorySize: Int,
        val approxTokenCount: Int,
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Loom-LlamaCpp").apply { priority = Thread.NORM_PRIORITY }
    }
    // Single-threaded native dispatcher serializing all JNI calls to KleidiAI / LlamaBridge
    private val dispatcher = executor.asCoroutineDispatcher()
    private val hintHelper = PerformanceHintHelper(appContext)

    private var activePfd: ParcelFileDescriptor? = null
    private var activeDraftPfd: ParcelFileDescriptor? = null
    private var activeSession: LlamaSession? = null
    private var sessionSnapshot: SessionSnapshot? = null
    private var loadedContextLength: Int = 2048
    private var useKleidiaiRuntime: Boolean = false
    private var activeDraftModelId: Long? = null
    private var pendingDraftModel: ImportedModelEntity? = null
    private val isModelLoaded = AtomicBoolean(false)
    private val isGenerating = AtomicBoolean(false)
    private val lastTurnBenchmark = AtomicReference<EngineTurnBenchmark?>(null)

    override val engineType: InferenceEngineType = InferenceEngineType.LLAMA_CPP

    @Volatile
    override var activeBackend: HardwareBackend = HardwareBackend.CPU
        private set

    @Volatile
    override var loadedModelId: Long? = null
        private set

    val isDraftModelActive: Boolean
        get() = activeDraftModelId != null

    override val runtimeDetail: String
        get() = buildString {
            append(if (useKleidiaiRuntime) "KleidiAI" else "NEON")
            if (activeDraftModelId != null) append(" +Draft")
        }

    private var loadedModelDisplayName: String = ""

    fun setDraftModelForLoad(draftModel: ImportedModelEntity?) {
        pendingDraftModel = draftModel
    }

    override fun consumeLastTurnBenchmark(): EngineTurnBenchmark? =
        lastTurnBenchmark.getAndSet(null)

    override suspend fun loadModel(
        model: ImportedModelEntity,
        contextLength: Int,
        tuning: InferenceTuningConfig,
    ): EngineLoadResult = withContext(dispatcher) {
        if (model.format != ModelFormat.GGUF) {
            return@withContext EngineLoadResult.Failure(
                "llama.cpp only supports .gguf models. Switch engine to LiteRT-LM for .litertlm."
            )
        }

        val requestedDraft = pendingDraftModel
        releaseInternal()
        lastTurnBenchmark.set(null)
        LoomKleidiaiBridge.clearError()

        val gpuFallbackNotice = if (model.preferredBackend == HardwareBackend.GPU) {
            "GPU acceleration uses LiteRT-LM; llama.cpp is running on optimized ARM CPU."
        } else {
            null
        }

        val effectiveThreads = tuning.cpuThreads.coerceIn(1, 12)
        val nCtxSafe = contextLength.coerceAtLeast(256)
        val effectiveBatch = tuning.effectiveBatchSize(nCtxSafe)
        val effectiveUbatch = tuning.effectiveUbatchSize(nCtxSafe)
        val flashAttnInt = when (tuning.flashAttentionMode) {
            com.example.data.model.FlashAttentionMode.AUTO -> 0
            com.example.data.model.FlashAttentionMode.ENABLED -> 1
            com.example.data.model.FlashAttentionMode.DISABLED -> 2
        }

        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "llama.cpp",
            message = "Loading ${model.displayName} (nCtx=$nCtxSafe, batch=$effectiveBatch, ubatch=$effectiveUbatch, flash=${tuning.flashAttentionMode.label}, threads=$effectiveThreads, halfKv=${tuning.halfKvCache}, kleidiai=${tuning.enableKleidiai})",
            details = "Format=${model.format.label}, Size=${TelemetryHelper.formatBytes(model.fileSizeBytes)}, Speculative=${tuning.enableSpeculativeDecoding && requestedDraft != null}",
        )

        var resolvedPath = resolveGgufReadablePath(model)
            ?: run {
                TechnicalLogManager.error(
                    category = TechnicalLogCategory.STORAGE,
                    tag = "Storage",
                    message = "Unable to access or verify GGUF header for ${model.displayName}",
                )
                return@withContext EngineLoadResult.Failure(
                    "Unable to access or verify GGUF header for ${model.displayName}."
                )
            }

        var kleidiaiFailureNotice: String? = null
        if (tuning.enableKleidiai) {
            val bridgeLoaded = LoomKleidiaiBridge.ensureLoaded()
            if (!bridgeLoaded) {
                kleidiaiFailureNotice = LoomKleidiaiBridge.lastDiagnosticError
                    ?: "Native KleidiAI library unavailable on this ABI"
                TechnicalLogManager.warn(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "KleidiAI requested but native bridge not loaded: $kleidiaiFailureNotice",
                )
            } else {
                var rc = attemptNativeLoad(
                    path = resolvedPath,
                    nCtx = nCtxSafe,
                    nThreads = effectiveThreads,
                    useMmap = tuning.useMmap,
                    halfKvCache = tuning.halfKvCache,
                    nBatch = effectiveBatch,
                    nUbatch = effectiveUbatch,
                    flashAttnMode = flashAttnInt,
                )
                if (rc != 0 && resolvedPath.startsWith("/proc/self/fd/")) {
                    TechnicalLogManager.warn(
                        category = TechnicalLogCategory.STORAGE,
                        tag = "MMAP",
                        message = "Content-provider FD mmap failed (rc=$rc); staging to private storage for real POSIX mmap",
                    )
                    runCatching { activePfd?.close() }
                    activePfd = null
                    val stagedPath = stageUriToLocalFile(model)
                    if (stagedPath != null) {
                        resolvedPath = stagedPath
                        rc = attemptNativeLoad(
                            path = resolvedPath,
                            nCtx = nCtxSafe,
                            nThreads = effectiveThreads,
                            useMmap = tuning.useMmap,
                            halfKvCache = tuning.halfKvCache,
                            nBatch = effectiveBatch,
                            nUbatch = effectiveUbatch,
                            flashAttnMode = flashAttnInt,
                        )
                    }
                }
                if (rc != 0) {
                    TechnicalLogManager.warn(
                        category = TechnicalLogCategory.STORAGE,
                        tag = "MMAP",
                        message = "POSIX mmap failed (rc=$rc); retrying with non-mmap buffered loading",
                    )
                    rc = attemptNativeLoad(
                        path = resolvedPath,
                        nCtx = nCtxSafe,
                        nThreads = effectiveThreads,
                        useMmap = false,
                        halfKvCache = tuning.halfKvCache,
                        nBatch = effectiveBatch,
                        nUbatch = effectiveUbatch,
                        flashAttnMode = flashAttnInt,
                    )
                }

                if (rc == 0) {
                    useKleidiaiRuntime = true
                    loadedModelDisplayName = model.displayName
                    onModelInitialized(model.id, contextLength, attachLegacySession = false)

                    val draftNotice = maybeLoadDraftModel(
                        targetModel = model,
                        draftModel = requestedDraft,
                        tuning = tuning,
                        nCtx = nCtxSafe,
                        nThreads = effectiveThreads,
                    )

                    val kernelNotice = if (LoomKleidiaiBridge.hasKleidiaiKernels()) {
                        draftNotice ?: gpuFallbackNotice
                    } else {
                        draftNotice ?: gpuFallbackNotice ?: "Running custom llama.cpp (standard CPU ISA fallback on this ABI)."
                    }
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.NATIVE,
                        tag = "KleidiAI",
                        message = "Model loaded with custom NDK KleidiAI runtime (batch=$effectiveBatch, ubatch=$effectiveUbatch, flash=${tuning.flashAttentionMode.label})",
                        details = "Path: $resolvedPath\nKernels: ${LoomKleidiaiBridge.hasKleidiaiKernels()}\nNotice: $kernelNotice",
                    )
                    return@withContext EngineLoadResult.Success(
                        actualBackend = HardwareBackend.CPU,
                        fallbackNotice = kernelNotice,
                    )
                }

                val detail = LoomKleidiaiBridge.lastDiagnosticError ?: "rc=$rc"
                kleidiaiFailureNotice = "KleidiAI fallback to NEON ($detail)"
                TechnicalLogManager.warn(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "KleidiAI loading failed; falling back to legacy NEON",
                    details = detail,
                )
                runCatching { LoomKleidiaiBridge.nativeRelease() }
            }
        }

        applyLegacyBridgeParams(
            contextLength = contextLength,
            tuning = tuning,
            temperature = tuning.temperature,
            topK = tuning.topK,
            topP = tuning.topP,
            repetitionPenalty = tuning.repetitionPenalty,
            maxTokens = tuning.maxGenerateTokens,
        )

        val loaded = runCatching { LlamaBridge.initGenerateModel(resolvedPath) }
        if (loaded.getOrDefault(false)) {
            useKleidiaiRuntime = false
            loadedModelDisplayName = model.displayName
            onModelInitialized(model.id, contextLength, attachLegacySession = true)
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "llama.cpp",
                message = "Model loaded with legacy NEON bridge (batch=$effectiveBatch)",
                details = "Path: $resolvedPath\nNotice: ${kleidiaiFailureNotice ?: gpuFallbackNotice}",
            )
            return@withContext EngineLoadResult.Success(
                actualBackend = HardwareBackend.CPU,
                fallbackNotice = kleidiaiFailureNotice ?: gpuFallbackNotice,
            )
        }

        val err = loaded.exceptionOrNull()?.message
            ?: kleidiaiFailureNotice
            ?: "Failed to initialize llama.cpp context for ${model.displayName} (n_ctx=$contextLength). Ensure free RAM is sufficient or reduce n_ctx in Tuning."
        TechnicalLogManager.error(
            category = TechnicalLogCategory.INFERENCE,
            tag = "llama.cpp",
            message = "All llama.cpp load attempts failed",
            details = err,
        )
        EngineLoadResult.Failure(err)
    }

    private suspend fun maybeLoadDraftModel(
        targetModel: ImportedModelEntity,
        draftModel: ImportedModelEntity?,
        tuning: InferenceTuningConfig,
        nCtx: Int,
        nThreads: Int,
    ): String? {
        if (!tuning.enableSpeculativeDecoding || draftModel == null) return null
        if (draftModel.format != ModelFormat.GGUF) {
            TechnicalLogManager.warn(
                category = TechnicalLogCategory.INFERENCE,
                tag = "Speculative",
                message = "Draft model ${draftModel.displayName} is not GGUF; speculative decoding skipped.",
            )
            return "Speculative draft requires a GGUF model; running standard decode."
        }
        if (draftModel.id == targetModel.id) {
            TechnicalLogManager.warn(
                category = TechnicalLogCategory.INFERENCE,
                tag = "Speculative",
                message = "Draft model matches target model; skipping speculative dual-load.",
            )
            return null
        }

        val (totalRam, availRam) = ContextRamPredictor.queryDeviceTotalRamMb(appContext)
        val combinedEstimate = ContextRamPredictor.predictWithDraftModel(
            requestedContext = nCtx,
            halfKvCache = tuning.halfKvCache,
            targetModelSizeBytes = targetModel.fileSizeBytes,
            draftModelSizeBytes = draftModel.fileSizeBytes,
            totalDeviceRamMb = totalRam,
            availableDeviceRamMb = availRam,
        )
        if (combinedEstimate.riskLevel == RamRiskLevel.HEAVY &&
            combinedEstimate.totalPredictedMb > (availRam * 0.96)
        ) {
            TechnicalLogManager.warn(
                category = TechnicalLogCategory.INFERENCE,
                tag = "Speculative",
                message = "Draft load skipped by RAM guard (~${combinedEstimate.totalPredictedMb}MB > ${availRam}MB avail)",
            )
            return "Speculative draft skipped to protect RAM (~${combinedEstimate.totalPredictedMb}MB predicted)."
        }

        var draftPath = resolveGgufReadablePath(draftModel, isDraft = true)
            ?: return "Unable to access or verify GGUF header for Draft model ${draftModel.displayName}; running standard decode."

        if (!LoomKleidiaiBridge.hasExtendedControls()) {
            TechnicalLogManager.info(
                category = TechnicalLogCategory.NATIVE,
                tag = "Speculative",
                message = "Native bridge lacks speculative symbols; draft ${draftModel.displayName} parked.",
            )
            return "Native library running standard decode (draft config saved)."
        }

        val draftCtx = nCtx.coerceAtMost(4096)
        val draftThreads = nThreads.coerceAtMost(4)
        var rc = LoomKleidiaiBridge.loadDraftModel(
            modelPath = draftPath,
            nCtx = draftCtx,
            nThreads = draftThreads,
            useMmap = tuning.useMmap,
        )
        if (rc != 0 && draftPath.startsWith("/proc/self/fd/")) {
            TechnicalLogManager.warn(
                category = TechnicalLogCategory.STORAGE,
                tag = "Speculative",
                message = "Draft FD mmap failed (rc=$rc); staging ${draftModel.displayName} to private storage",
            )
            runCatching { activeDraftPfd?.close() }
            activeDraftPfd = null
            val stagedDraft = stageUriToLocalFile(draftModel)
            if (stagedDraft != null) {
                draftPath = stagedDraft
                rc = LoomKleidiaiBridge.loadDraftModel(
                    modelPath = draftPath,
                    nCtx = draftCtx,
                    nThreads = draftThreads,
                    useMmap = tuning.useMmap,
                )
            }
        }
        if (rc != 0 && tuning.useMmap) {
            rc = LoomKleidiaiBridge.loadDraftModel(
                modelPath = draftPath,
                nCtx = draftCtx,
                nThreads = draftThreads,
                useMmap = false,
            )
        }
        return if (rc == 0) {
            activeDraftModelId = draftModel.id
            LoomKleidiaiBridge.setSpeculativeDraftTokens(tuning.speculativeDraftTokens)
            TechnicalLogManager.info(
                category = TechnicalLogCategory.NATIVE,
                tag = "Speculative",
                message = "Loaded GGUF draft model ${draftModel.displayName} (k=${tuning.speculativeDraftTokens} draft tokens)",
                details = "Path: $draftPath\n${combinedEstimate.justification}",
            )
            null
        } else {
            runCatching { activeDraftPfd?.close() }
            activeDraftPfd = null
            TechnicalLogManager.warn(
                category = TechnicalLogCategory.NATIVE,
                tag = "Speculative",
                message = "Draft model failed to load (rc=$rc); falling back to single-model decode",
            )
            "Draft load failed (rc=$rc); running standard target decode."
        }
    }

    private fun attemptNativeLoad(
        path: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        halfKvCache: Boolean,
        nBatch: Int,
        nUbatch: Int,
        flashAttnMode: Int,
    ): Int {
        TechnicalLogManager.debug(
            category = TechnicalLogCategory.NATIVE,
            tag = "KleidiAI",
            message = "attemptNativeLoad(useMmap=$useMmap, nCtx=$nCtx, batch=$nBatch, ubatch=$nUbatch, flash=$flashAttnMode, nThreads=$nThreads, halfKv=$halfKvCache)",
            details = "Path: $path",
        )
        val result = runCatching {
            LoomKleidiaiBridge.loadModelWithConfig(
                modelPath = path,
                nCtx = nCtx,
                nThreads = nThreads,
                useMmap = useMmap,
                halfKvCache = halfKvCache,
                batchSize = nBatch,
                ubatchSize = nUbatch,
                flashAttnMode = flashAttnMode,
            )
        }
        val rc = result.getOrElse { err ->
            LoomKleidiaiBridge.recordError("${err::class.simpleName}: ${err.message}")
            -1
        }
        if (rc != 0) {
            val nativeErr = LoomKleidiaiBridge.lastNativeError().takeIf { it.isNotBlank() }
            LoomKleidiaiBridge.recordError(nativeErr ?: "nativeLoadModel rc=$rc (mmap=$useMmap)")
        } else {
            LoomKleidiaiBridge.clearError()
            TechnicalLogManager.info(
                category = TechnicalLogCategory.NATIVE,
                tag = "KleidiAI",
                message = "nativeLoadModel succeeded cleanly (rc=0, mmap=$useMmap)",
            )
        }
        return rc
    }

    private suspend fun stageUriToLocalFile(model: ImportedModelEntity): String? {
        val uri = Uri.parse(model.uriString)
        TechnicalLogManager.info(
            category = TechnicalLogCategory.STORAGE,
            tag = "Storage",
            message = "Staging ${model.displayName} to app-private storage for POSIX mmap",
            details = "URI: $uri, Size: ${TelemetryHelper.formatBytes(model.fileSizeBytes)}",
        )
        onStatusUpdate?.invoke("Staging ${model.displayName} for mmap...")
        val stagedPath = runCatching {
            ModelStorageHelper.stageModelToPrivateStorage(
                context = appContext,
                uri = uri,
                fileName = model.displayName,
                totalBytes = model.fileSizeBytes,
                onProgress = { pct ->
                    onStatusUpdate?.invoke("Staging ${model.displayName} (${(pct * 100).toInt()}%)...")
                },
            )
        }.getOrNull()

        if (stagedPath == null) {
            TechnicalLogManager.error(
                category = TechnicalLogCategory.STORAGE,
                tag = "Storage",
                message = "Failed to stage ${model.displayName} to private storage",
            )
            return null
        }

        TechnicalLogManager.info(
            category = TechnicalLogCategory.STORAGE,
            tag = "Storage",
            message = "Staged ${model.displayName} successfully: $stagedPath",
        )
        onLocalPathStaged?.invoke(model.id, stagedPath)
        onStatusUpdate?.invoke("Loading ${model.displayName} (KleidiAI)...")
        return stagedPath
    }

    private suspend fun resolveGgufReadablePath(
        model: ImportedModelEntity,
        isDraft: Boolean = false,
    ): String? {
        val existingLocalPath = model.localPath?.takeIf { it.isNotBlank() && File(it).exists() }
        if (existingLocalPath != null) {
            val verified = ModelStorageHelper.verifyGgufFileMagic(existingLocalPath)
            TechnicalLogManager.info(
                category = TechnicalLogCategory.STORAGE,
                tag = "Storage",
                message = "Resolved existing local ${if (isDraft) "draft " else ""}GGUF path (verified=$verified): $existingLocalPath",
            )
            return if (verified) existingLocalPath else null
        }

        val uri = Uri.parse(model.uriString)
        if (!ModelStorageHelper.verifyGgufUriMagic(appContext, uri)) {
            TechnicalLogManager.error(
                category = TechnicalLogCategory.STORAGE,
                tag = "Storage",
                message = "GGUF magic header check failed for URI: $uri",
            )
            return null
        }

        // Try zero-copy SAF FD (/proc/self/fd/<fd>) first when mmap works directly over provider FD
        val pfd = ModelStorageHelper.openReadOnlyFd(appContext, uri)
        if (pfd != null) {
            val fdPath = "/proc/self/fd/${pfd.fd}"
            if (File(fdPath).canRead()) {
                if (isDraft) {
                    runCatching { activeDraftPfd?.close() }
                    activeDraftPfd = pfd
                } else {
                    runCatching { activePfd?.close() }
                    activePfd = pfd
                }
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.STORAGE,
                    tag = "MMAP",
                    message = "Opened zero-copy ${if (isDraft) "draft " else ""}SAF descriptor: $fdPath (FD ${pfd.fd})",
                )
                return fdPath
            }
            runCatching { pfd.close() }
        }

        TechnicalLogManager.info(
            category = TechnicalLogCategory.STORAGE,
            tag = "Storage",
            message = "Zero-copy FD direct access unavailable; falling back to private staging",
        )
        return stageUriToLocalFile(model)
    }

    private fun onModelInitialized(
        modelId: Long,
        contextLength: Int,
        attachLegacySession: Boolean,
    ) {
        isModelLoaded.set(true)
        loadedContextLength = contextLength
        loadedModelId = modelId
        activeBackend = HardwareBackend.CPU
        sessionSnapshot = null
        activeSession = if (attachLegacySession) {
            runCatching { LlamaBridge.createSession("loom-chat") }.getOrNull()
        } else {
            null
        }
    }

    override fun generateStream(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        conversationId: Long?,
        loreContext: String,
    ): Flow<String> = channelFlow {
        if (!isModelLoaded.get()) {
            throw IllegalStateException("llama.cpp model not loaded.")
        }

        val tokenChannel = Channel<String>(Channel.UNLIMITED)
        val errorRef = AtomicReference<String?>(null)
        isGenerating.set(true)
        lastTurnBenchmark.set(null)

        val effectiveUserPrompt = if (loreContext.isNotBlank()) {
            "[Active Lore Context]\n$loreContext\n\n$userPrompt"
        } else {
            userPrompt
        }

        val effectiveSystemInstruction = buildEffectiveSystemInstruction(
            base = systemInstruction,
            enableThinkingMode = tuning.enableThinkingMode,
        )

        val generationJob = launch(dispatcher) {
            val boost = hintHelper.beginForCurrentThread()
            val rawReply = StringBuilder()
            var generatedCleanly = false

            try {
                val prev = sessionSnapshot
                val currentModelId = loadedModelId
                val replyBudget = tuning.maxGenerateTokens.coerceAtLeast(128)
                val estDeltaTokens = (effectiveUserPrompt.length / 3) + 32

                var continuationDelta: String? = null
                var candidateFullTranscript: String? = null
                var usedIncrementalContinuation = false

                val canReuseSession = tuning.enablePrefixCaching &&
                    (useKleidiaiRuntime || activeSession != null) &&
                    prev != null &&
                    conversationId != null &&
                    currentModelId != null &&
                    prev.conversationId == conversationId &&
                    prev.modelId == currentModelId &&
                    prev.systemInstruction == effectiveSystemInstruction &&
                    prev.enableThinkingMode == tuning.enableThinkingMode &&
                    history.size == prev.expectedNextHistorySize &&
                    history.lastOrNull()?.content?.trim() == prev.lastReplyRaw.trim() &&
                    (prev.approxTokenCount + estDeltaTokens + replyBudget) < loadedContextLength

                if (canReuseSession && prev != null) {
                    val fullWithContinuation = formatChatPrompt(
                        history = prev.recordedTurns,
                        userPrompt = effectiveUserPrompt,
                        systemInstruction = effectiveSystemInstruction,
                        enableThinking = tuning.enableThinkingMode,
                        capHistory = false,
                    )
                    val delta = LlamaPromptContinuationHelper.extractIncrementalDelta(
                        previousPromptPlusReply = prev.lastFormattedPrompt + prev.lastReplyRaw,
                        newFullPrompt = fullWithContinuation,
                    )
                    if (delta != null) {
                        continuationDelta = delta
                        candidateFullTranscript = fullWithContinuation
                        usedIncrementalContinuation = true
                    }
                }

                val sentPrompt = if (usedIncrementalContinuation && continuationDelta != null) {
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.INFERENCE,
                        tag = "llama.cpp",
                        message = "Static prefix/KV cache hit: incremental delta (${continuationDelta.length} chars)",
                        details = "Conversation: $conversationId, Runtime: ${if (useKleidiaiRuntime) "KleidiAI" else "NEON"}",
                    )
                    continuationDelta
                } else {
                    if (useKleidiaiRuntime) {
                        LoomKleidiaiBridge.nativeResetKv()
                    } else {
                        activeSession?.let { runCatching { it.reset() } }
                    }
                    sessionSnapshot = null
                    val freshHistory = history.takeLast(8)
                    val freshPrompt = formatChatPrompt(
                        history = freshHistory,
                        userPrompt = effectiveUserPrompt,
                        systemInstruction = effectiveSystemInstruction,
                        enableThinking = tuning.enableThinkingMode,
                        capHistory = false,
                    )
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.INFERENCE,
                        tag = "llama.cpp",
                        message = "Starting fresh generation (thinking=${tuning.enableThinkingMode}, historyTurns=${freshHistory.size})",
                        details = "Prompt Length: ${freshPrompt.length} chars, Runtime: ${if (useKleidiaiRuntime) "KleidiAI" else "NEON"}",
                    )
                    candidateFullTranscript = freshPrompt
                    freshPrompt
                }

                if (useKleidiaiRuntime) {
                    val kleidiaiCallback = object : LoomKleidiaiBridge.StreamCallback {
                        override fun onDelta(delta: String) {
                            if (delta.isNotEmpty()) {
                                rawReply.append(delta)
                                tokenChannel.trySend(delta)
                            }
                        }

                        override fun onBenchmark(
                            ttftMs: Long,
                            decodeCount: Int,
                            decodeTps: Double,
                            prefillCount: Int,
                            prefillTps: Double,
                        ) {
                            lastTurnBenchmark.set(
                                EngineTurnBenchmark(
                                    decodeTokensPerSecond = decodeTps,
                                    timeToFirstTokenMs = ttftMs,
                                    decodeTokenCount = decodeCount,
                                    prefillTokensPerSecond = prefillTps,
                                    prefillTokenCount = prefillCount,
                                )
                            )
                            TechnicalLogManager.info(
                                category = TechnicalLogCategory.INFERENCE,
                                tag = "llama.cpp",
                                message = "Turn benchmark: decode=%.1f tok/s (%d toks), TTFT=%d ms, prefill=%.1f tok/s (%d toks)"
                                    .format(Locale.ROOT, decodeTps, decodeCount, ttftMs, prefillTps, prefillCount),
                            )
                        }

                        override fun onComplete() {
                            generatedCleanly = true
                            tokenChannel.close()
                        }

                        override fun onError(message: String) {
                            errorRef.compareAndSet(null, message)
                            tokenChannel.close()
                        }
                    }

                    if (activeDraftModelId != null) {
                        LoomKleidiaiBridge.setSpeculativeDraftTokens(tuning.speculativeDraftTokens)
                    }
                    LoomKleidiaiBridge.nativeGenerateStream(
                        prompt = sentPrompt,
                        resetKv = !usedIncrementalContinuation,
                        temperature = tuning.temperature,
                        topK = tuning.topK.coerceAtLeast(1),
                        topP = tuning.topP.coerceIn(0.05f, 1.0f),
                        repeatPenalty = tuning.repetitionPenalty.coerceIn(1.0f, 2.0f),
                        maxTokens = tuning.maxGenerateTokens.coerceAtLeast(32),
                        nThreads = tuning.cpuThreads.coerceIn(1, 12),
                        callback = kleidiaiCallback,
                    )
                } else {
                    applyLegacyBridgeParams(
                        contextLength = loadedContextLength,
                        tuning = tuning,
                        temperature = tuning.temperature,
                        topK = tuning.topK,
                        topP = tuning.topP,
                        repetitionPenalty = tuning.repetitionPenalty,
                        maxTokens = tuning.maxGenerateTokens,
                    )
                    val streamCallback = object : GenStream {
                        override fun onDelta(delta: String) {
                            if (delta.isNotEmpty()) {
                                rawReply.append(delta)
                                tokenChannel.trySend(delta)
                            }
                        }

                        override fun onComplete() {
                            generatedCleanly = true
                            tokenChannel.close()
                        }

                        override fun onError(message: String) {
                            errorRef.compareAndSet(null, message)
                            tokenChannel.close()
                        }
                    }
                    val session = activeSession
                    if (session != null) {
                        session.stream(sentPrompt, streamCallback)
                    } else {
                        LlamaBridge.generateStream(sentPrompt, streamCallback)
                    }
                }

                val replyText = rawReply.toString()
                if (generatedCleanly &&
                    errorRef.get().isNullOrBlank() &&
                    replyText.isNotEmpty() &&
                    conversationId != null &&
                    currentModelId != null &&
                    candidateFullTranscript != null
                ) {
                    val baseTurns = if (usedIncrementalContinuation && prev != null) {
                        prev.recordedTurns
                    } else {
                        history.takeLast(8)
                    }
                    val baseTokens = if (usedIncrementalContinuation && prev != null) {
                        prev.approxTokenCount
                    } else {
                        0
                    }
                    sessionSnapshot = SessionSnapshot(
                        conversationId = conversationId,
                        modelId = currentModelId,
                        systemInstruction = effectiveSystemInstruction,
                        enableThinkingMode = tuning.enableThinkingMode,
                        lastFormattedPrompt = candidateFullTranscript,
                        lastReplyRaw = replyText,
                        recordedTurns = baseTurns +
                            ChatTurn(MessageRole.USER, effectiveUserPrompt) +
                            ChatTurn(MessageRole.ASSISTANT, replyText),
                        expectedNextHistorySize = history.size + 2,
                        approxTokenCount = baseTokens + (sentPrompt.length / 3) + (replyText.length / 3) + 8,
                    )
                } else if (!generatedCleanly || !errorRef.get().isNullOrBlank()) {
                    if (useKleidiaiRuntime) {
                        runCatching { LoomKleidiaiBridge.nativeResetKv() }
                    } else {
                        activeSession?.let { runCatching { it.reset() } }
                    }
                    sessionSnapshot = null
                }
            } finally {
                runCatching { boost.close() }
                tokenChannel.close()
            }
        }

        try {
            for (token in tokenChannel) {
                send(token)
            }
            generationJob.join()
            errorRef.get()?.takeIf { it.isNotBlank() }?.let { err ->
                throw IllegalStateException(err)
            }
        } catch (ce: CancellationException) {
            cancelActiveNative()
            sessionSnapshot = null
            throw ce
        } finally {
            withContext(NonCancellable) {
                if (generationJob.isActive) {
                    cancelActiveNative()
                    sessionSnapshot = null
                }
                generationJob.join()
                isGenerating.set(false)
                tokenChannel.close()
            }
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun generateSingleShot(
        prompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        maxTokens: Int,
    ): String = withContext(dispatcher) {
        if (!isModelLoaded.get()) {
            throw IllegalStateException("llama.cpp model not loaded.")
        }

        isGenerating.set(true)
        sessionSnapshot = null
        val boost = hintHelper.beginForCurrentThread()
        val output = StringBuilder()
        val errorRef = AtomicReference<String?>(null)

        val formattedPrompt = formatChatPrompt(
            history = emptyList(),
            userPrompt = prompt,
            systemInstruction = buildEffectiveSystemInstruction(systemInstruction, enableThinkingMode = false),
            enableThinking = false,
            capHistory = false,
        )

        try {
            if (useKleidiaiRuntime) {
                LoomKleidiaiBridge.nativeResetKv()
                LoomKleidiaiBridge.nativeGenerateStream(
                    prompt = formattedPrompt,
                    resetKv = true,
                    temperature = 0.2f,
                    topK = 20,
                    topP = 0.85f,
                    repeatPenalty = 1.08f,
                    maxTokens = maxTokens,
                    nThreads = tuning.cpuThreads.coerceIn(1, 12),
                    callback = object : LoomKleidiaiBridge.StreamCallback {
                        override fun onDelta(delta: String) {
                            output.append(delta)
                        }

                        override fun onBenchmark(
                            ttftMs: Long,
                            decodeCount: Int,
                            decodeTps: Double,
                            prefillCount: Int,
                            prefillTps: Double,
                        ) = Unit

                        override fun onComplete() = Unit

                        override fun onError(message: String) {
                            errorRef.compareAndSet(null, message)
                        }
                    },
                )
            } else {
                activeSession?.let { runCatching { it.reset() } }
                applyLegacyBridgeParams(
                    contextLength = loadedContextLength,
                    tuning = tuning,
                    temperature = 0.2f,
                    topK = 20,
                    topP = 0.85f,
                    repetitionPenalty = 1.08f,
                    maxTokens = maxTokens,
                )
                LlamaBridge.generateStream(
                    formattedPrompt,
                    object : GenStream {
                        override fun onDelta(delta: String) {
                            output.append(delta)
                        }

                        override fun onComplete() = Unit

                        override fun onError(message: String) {
                            errorRef.compareAndSet(null, message)
                        }
                    },
                )
            }

            errorRef.get()?.takeIf { it.isNotBlank() }?.let { err ->
                if (output.isEmpty()) throw IllegalStateException(err)
            }
            ThoughtParser.stripThinkingTags(output.toString())
        } finally {
            runCatching { boost.close() }
            isGenerating.set(false)
        }
    }

    private fun buildEffectiveSystemInstruction(
        base: String,
        enableThinkingMode: Boolean,
    ): String {
        if (enableThinkingMode) return base
        return buildString {
            if (base.isNotBlank()) {
                append(base.trim())
                append('\n')
            }
            append("/no_think Answer directly and concisely. Do not call tools or functions, and never emit <think>, <tool_call>, or <function> tags or internal monologue.")
        }
    }

    private fun applyLegacyBridgeParams(
        contextLength: Int,
        tuning: InferenceTuningConfig,
        temperature: Float,
        topK: Int,
        topP: Float,
        repetitionPenalty: Float,
        maxTokens: Int,
    ) {
        LlamaBridge.updateGenerateParams(
            temperature,
            maxTokens.coerceAtLeast(32),
            topP.coerceIn(0.05f, 1.0f),
            topK.coerceAtLeast(1),
            repetitionPenalty.coerceIn(1.0f, 2.0f),
            contextLength.coerceAtLeast(256),
            tuning.cpuThreads.coerceIn(1, 12),
            true,
            true,
            tuning.effectiveBatchSize(contextLength),
            0,
        )
    }

    private fun formatChatPrompt(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        enableThinking: Boolean,
        capHistory: Boolean = true,
    ): String {
        val turnsToUse = if (capHistory) history.takeLast(8) else history
        val pairs = buildList {
            if (systemInstruction.isNotBlank()) {
                add("system" to systemInstruction)
            }
            turnsToUse.forEach { turn ->
                val roleStr = when (turn.role) {
                    MessageRole.USER -> "user"
                    MessageRole.ASSISTANT -> "assistant"
                    MessageRole.SYSTEM -> "system"
                }
                add(roleStr to turn.content)
            }
            add("user" to userPrompt)
        }

        val templated = if (useKleidiaiRuntime) {
            runCatching {
                LoomKleidiaiBridge.nativeFormatChatPrompt(
                    roles = pairs.map { it.first }.toTypedArray(),
                    contents = pairs.map { it.second }.toTypedArray(),
                    addGenerationPrompt = true,
                    enableThinking = enableThinking,
                )
            }.getOrNull()
        } else {
            runCatching {
                LlamaBridge.applyChatTemplate(pairs, true)
            }.getOrNull()
        }

        val rawPrompt = if (!templated.isNullOrBlank()) {
            templated
        } else {
            // Compact ChatML fallback if GGUF lacks an embedded Jinja chat_template
            buildString {
                if (systemInstruction.isNotBlank()) {
                    append("<|im_start|>system\n").append(systemInstruction).append("<|im_end|>\n")
                }
                turnsToUse.forEach { turn ->
                    val role = if (turn.role == MessageRole.USER) "user" else "assistant"
                    append("<|im_start|>").append(role).append("\n")
                        .append(turn.content).append("<|im_end|>\n")
                }
                append("<|im_start|>user\n").append(userPrompt).append("<|im_end|>\n")
                append("<|im_start|>assistant\n")
            }
        }

        val finalPrompt = NonThinkingPromptEnforcer.enforceNoThinkingPrefill(
            prompt = rawPrompt,
            modelDisplayName = loadedModelDisplayName,
            supportsThinkingTemplate = useKleidiaiRuntime && LoomKleidiaiBridge.supportsThinkingTemplate(),
            enableThinking = enableThinking,
        )

        TechnicalLogManager.debug(
            category = TechnicalLogCategory.INFERENCE,
            tag = "Template",
            message = "Formatted chat prompt (${finalPrompt.length} chars, embeddedTemplate=${!templated.isNullOrBlank()}, thinkingPrefillEnforced=${finalPrompt != rawPrompt})",
        )

        return finalPrompt
    }

    override suspend fun resetConversationCache() {
        withContext(dispatcher) {
            sessionSnapshot = null
            if (useKleidiaiRuntime) {
                runCatching { LoomKleidiaiBridge.nativeResetKv() }
            } else {
                runCatching { activeSession?.reset() }
            }
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "llama.cpp",
                message = "Conversation KV cache reset",
            )
        }
    }

    private fun cancelActiveNative() {
        if (useKleidiaiRuntime) {
            runCatching { LoomKleidiaiBridge.nativeCancel() }
        } else {
            runCatching { activeSession?.cancel() }
            runCatching { LlamaBridge.nativeCancelGenerate() }
        }
    }

    override suspend fun cancelGeneration() {
        if (isGenerating.get()) {
            cancelActiveNative()
        }
    }

    override suspend fun release() {
        if (isGenerating.get()) {
            cancelActiveNative()
        }
        withContext(dispatcher) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        val wasLoaded = isModelLoaded.get()
        val prevModelId = loadedModelId
        val prevRuntime = if (useKleidiaiRuntime) "KleidiAI" else "NEON"
        sessionSnapshot = null
        runCatching { activeSession?.close() }
        activeSession = null
        if (wasLoaded) {
            if (useKleidiaiRuntime) {
                runCatching { LoomKleidiaiBridge.nativeRelease() }
            } else {
                runCatching { LlamaBridge.shutdown() }
            }
        }
        useKleidiaiRuntime = false
        activeDraftModelId = null
        pendingDraftModel = null
        runCatching { activeDraftPfd?.close() }
        activeDraftPfd = null
        runCatching { activePfd?.close() }
        activePfd = null
        isModelLoaded.set(false)
        loadedModelId = null

        if (wasLoaded) {
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "llama.cpp",
                message = "Model released (id=$prevModelId, runtime=$prevRuntime)",
            )
        }
    }

    fun shutdownExecutor() {
        executor.shutdown()
    }
}
