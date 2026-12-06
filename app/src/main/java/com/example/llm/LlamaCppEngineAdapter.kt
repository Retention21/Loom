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
    private var activeSession: LlamaSession? = null
    private var sessionSnapshot: SessionSnapshot? = null
    private var loadedContextLength: Int = 2048
    private var useKleidiaiRuntime: Boolean = false
    private var useVulkanRuntime: Boolean = false
    private var loadedHasAudioMmproj: Boolean = false
    private var loadedSupportsNativeAudioGen: Boolean = false
    private val isModelLoaded = AtomicBoolean(false)
    private val isGenerating = AtomicBoolean(false)
    private val lastTurnBenchmark = AtomicReference<EngineTurnBenchmark?>(null)
    private val lastGeneratedAudioPath = AtomicReference<String?>(null)

    override val engineType: InferenceEngineType = InferenceEngineType.LLAMA_CPP

    @Volatile
    override var activeBackend: HardwareBackend = HardwareBackend.CPU
        private set

    @Volatile
    override var loadedModelId: Long? = null
        private set

    override val runtimeDetail: String
        get() = when {
            useVulkanRuntime && useKleidiaiRuntime -> "Vulkan + KleidiAI"
            useVulkanRuntime -> "Vulkan"
            useKleidiaiRuntime -> "KleidiAI"
            else -> "NEON"
        }

    override val supportsAudioInput: Boolean
        get() = loadedHasAudioMmproj

    override val supportsNativeAudioGen: Boolean
        get() = loadedSupportsNativeAudioGen

    private var loadedModelDisplayName: String = ""

    override fun consumeLastTurnBenchmark(): EngineTurnBenchmark? =
        lastTurnBenchmark.getAndSet(null)

    override fun consumeLastGeneratedAudioPath(): String? =
        lastGeneratedAudioPath.getAndSet(null)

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

        releaseInternal()
        lastTurnBenchmark.set(null)
        LoomKleidiaiBridge.clearError()

        val wantsVulkan = model.preferredBackend == HardwareBackend.GPU
        var gpuFallbackNotice: String? = null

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
            message = "Loading ${model.displayName} (backend=${model.preferredBackend.name}, ngl=${if (wantsVulkan) tuning.vulkanGpuLayers else 0}, nCtx=$nCtxSafe, batch=$effectiveBatch, ubatch=$effectiveUbatch, flash=${tuning.flashAttentionMode.label}, threads=$effectiveThreads, halfKv=${tuning.halfKvCache}, kleidiai=${tuning.enableKleidiai})",
            details = "Format=${model.format.label}, Size=${TelemetryHelper.formatBytes(model.fileSizeBytes)}",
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
        if (tuning.enableKleidiai || wantsVulkan) {
            val bridgeLoaded = LoomKleidiaiBridge.ensureLoaded()
            if (!bridgeLoaded) {
                kleidiaiFailureNotice = LoomKleidiaiBridge.lastDiagnosticError
                    ?: "Native KleidiAI/Vulkan library unavailable on this ABI"
                TechnicalLogManager.warn(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "Native bridge not loaded: $kleidiaiFailureNotice",
                )
            } else {
                val nativeVulkanReady = wantsVulkan && LoomKleidiaiBridge.hasVulkanSupport()
                if (wantsVulkan && !nativeVulkanReady) {
                    val notice = "Vulkan native backend is not bundled in this libloom_kleidiai_jni.so build yet; running on ARM KleidiAI CPU."
                    gpuFallbackNotice = notice
                    TechnicalLogManager.warn(
                        category = TechnicalLogCategory.NATIVE,
                        tag = "Vulkan",
                        message = notice,
                    )
                }

                suspend fun loadWithMmapFallbacks(gpuLayersToTry: Int): Int {
                    var rc = attemptNativeLoad(
                        path = resolvedPath,
                        nCtx = nCtxSafe,
                        nThreads = effectiveThreads,
                        useMmap = tuning.useMmap,
                        halfKvCache = tuning.halfKvCache,
                        nBatch = effectiveBatch,
                        nUbatch = effectiveUbatch,
                        flashAttnMode = flashAttnInt,
                        gpuLayers = gpuLayersToTry,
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
                                gpuLayers = gpuLayersToTry,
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
                            gpuLayers = gpuLayersToTry,
                        )
                    }
                    return rc
                }

                var rc = -1
                if (nativeVulkanReady) {
                    val requestedGpuLayers = tuning.vulkanGpuLayers.coerceIn(1, 999)
                    rc = loadWithMmapFallbacks(requestedGpuLayers)
                    if (rc != 0) {
                        val vulkanErr = LoomKleidiaiBridge.lastDiagnosticError ?: "rc=$rc"
                        val notice = "Vulkan load failed ($vulkanErr); fell back cleanly to ARM KleidiAI CPU."
                        gpuFallbackNotice = notice
                        TechnicalLogManager.warn(
                            category = TechnicalLogCategory.NATIVE,
                            tag = "Vulkan",
                            message = notice,
                            details = vulkanErr,
                        )
                        runCatching { LoomKleidiaiBridge.nativeRelease() }
                    }
                }

                if (rc != 0 && tuning.enableKleidiai) {
                    rc = loadWithMmapFallbacks(0)
                }

                if (rc == 0) {
                    val vulkanActive = LoomKleidiaiBridge.isVulkanActiveForLoadedModel()
                    useVulkanRuntime = vulkanActive
                    useKleidiaiRuntime = true
                    loadedModelDisplayName = model.displayName
                    loadedHasAudioMmproj = false
                    loadedSupportsNativeAudioGen = false
                    val mmprojPath = model.mmprojLocalPath
                    if (!mmprojPath.isNullOrBlank() && File(mmprojPath).exists()) {
                        val mmRc = LoomKleidiaiBridge.loadMmproj(mmprojPath)
                        if (mmRc == 0) {
                            loadedHasAudioMmproj = LoomKleidiaiBridge.hasAudioMmproj()
                            loadedSupportsNativeAudioGen = LoomKleidiaiBridge.supportsAudioGen()
                            TechnicalLogManager.info(
                                category = TechnicalLogCategory.NATIVE,
                                tag = "mmproj",
                                message = "Attached audio mmproj: ${model.mmprojDisplayName ?: mmprojPath} (audioIn=$loadedHasAudioMmproj, nativeAudioGen=$loadedSupportsNativeAudioGen)",
                            )
                        } else {
                            val mmErr = LoomKleidiaiBridge.lastNativeError().ifBlank { "rc=$mmRc" }
                            gpuFallbackNotice = (gpuFallbackNotice?.let { "$it " } ?: "") +
                                "Audio mmproj load failed ($mmErr)."
                            TechnicalLogManager.warn(
                                category = TechnicalLogCategory.NATIVE,
                                tag = "mmproj",
                                message = "Failed loading mmproj (${model.mmprojDisplayName}): $mmErr",
                            )
                        }
                    }
                    val resolvedBackend = if (vulkanActive) HardwareBackend.GPU else HardwareBackend.CPU
                    onModelInitialized(model.id, contextLength, attachLegacySession = false, backend = resolvedBackend)

                    val kernelNotice = when {
                        vulkanActive -> gpuFallbackNotice
                        LoomKleidiaiBridge.hasKleidiaiKernels() -> gpuFallbackNotice
                        else -> gpuFallbackNotice ?: "Running custom llama.cpp (standard CPU ISA fallback on this ABI)."
                    }
                    val gpuInfo = if (vulkanActive) {
                        "Vulkan (${LoomKleidiaiBridge.vulkanDeviceName().ifBlank { "GPU" }}, ngl=${tuning.vulkanGpuLayers})"
                    } else {
                        "KleidiAI CPU"
                    }
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.NATIVE,
                        tag = if (vulkanActive) "Vulkan" else "KleidiAI",
                        message = "Model loaded via $gpuInfo (batch=$effectiveBatch, ubatch=$effectiveUbatch, flash=${tuning.flashAttentionMode.label})",
                        details = "Path: $resolvedPath\nKernels: ${LoomKleidiaiBridge.hasKleidiaiKernels()}\nVulkanActive: $vulkanActive\nMmprojAudio: $loadedHasAudioMmproj\nNotice: $kernelNotice",
                    )
                    return@withContext EngineLoadResult.Success(
                        actualBackend = resolvedBackend,
                        fallbackNotice = kernelNotice,
                    )
                }

                val detail = LoomKleidiaiBridge.lastDiagnosticError ?: "rc=$rc"
                kleidiaiFailureNotice = "Native load fallback to NEON ($detail)"
                TechnicalLogManager.warn(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "Custom native loading failed; falling back to legacy NEON",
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
            useVulkanRuntime = false
            useKleidiaiRuntime = false
            loadedModelDisplayName = model.displayName
            onModelInitialized(model.id, contextLength, attachLegacySession = true, backend = HardwareBackend.CPU)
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

    private fun attemptNativeLoad(
        path: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        halfKvCache: Boolean,
        nBatch: Int,
        nUbatch: Int,
        flashAttnMode: Int,
        gpuLayers: Int = 0,
    ): Int {
        TechnicalLogManager.debug(
            category = TechnicalLogCategory.NATIVE,
            tag = if (gpuLayers > 0) "Vulkan" else "KleidiAI",
            message = "attemptNativeLoad(useMmap=$useMmap, nCtx=$nCtx, batch=$nBatch, ubatch=$nUbatch, flash=$flashAttnMode, nThreads=$nThreads, halfKv=$halfKvCache, gpuLayers=$gpuLayers)",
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
                gpuLayers = gpuLayers,
            )
        }
        val rc = result.getOrElse { err ->
            LoomKleidiaiBridge.recordError("${err::class.simpleName}: ${err.message}")
            -1
        }
        if (rc != 0) {
            val nativeErr = LoomKleidiaiBridge.lastNativeError().takeIf { it.isNotBlank() }
            LoomKleidiaiBridge.recordError(nativeErr ?: "nativeLoadModel rc=$rc (mmap=$useMmap, ngl=$gpuLayers)")
        } else {
            LoomKleidiaiBridge.clearError()
            TechnicalLogManager.info(
                category = TechnicalLogCategory.NATIVE,
                tag = if (gpuLayers > 0) "Vulkan" else "KleidiAI",
                message = "nativeLoadModel succeeded cleanly (rc=0, mmap=$useMmap, ngl=$gpuLayers)",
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
    ): String? {
        val existingLocalPath = model.localPath?.takeIf { it.isNotBlank() && File(it).exists() }
        if (existingLocalPath != null) {
            val verified = ModelStorageHelper.verifyGgufFileMagic(existingLocalPath)
            TechnicalLogManager.info(
                category = TechnicalLogCategory.STORAGE,
                tag = "Storage",
                message = "Resolved existing local GGUF path (verified=$verified): $existingLocalPath",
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
                runCatching { activePfd?.close() }
                activePfd = pfd
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.STORAGE,
                    tag = "MMAP",
                    message = "Opened zero-copy SAF descriptor: $fdPath (FD ${pfd.fd})",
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
        backend: HardwareBackend = HardwareBackend.CPU,
    ) {
        isModelLoaded.set(true)
        loadedContextLength = contextLength
        loadedModelId = modelId
        activeBackend = backend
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
        audioFilePath: String?,
        outputAudioPath: String?,
    ): Flow<String> = channelFlow {
        if (!isModelLoaded.get()) {
            throw IllegalStateException("llama.cpp model not loaded.")
        }

        val tokenChannel = Channel<String>(Channel.UNLIMITED)
        val errorRef = AtomicReference<String?>(null)
        isGenerating.set(true)
        lastTurnBenchmark.set(null)
        lastGeneratedAudioPath.set(null)

        val hasAudioInputTurn = !audioFilePath.isNullOrBlank() && File(audioFilePath).exists()
        val hasNativeOutAudio = !outputAudioPath.isNullOrBlank() && loadedSupportsNativeAudioGen
        val marker = if (hasAudioInputTurn) LoomKleidiaiBridge.defaultMediaMarker() else ""

        val promptWithMedia = if (hasAudioInputTurn) {
            val cleanedPrompt = userPrompt.ifBlank { "Listen carefully to the voice message and respond helpfully." }
            if (cleanedPrompt.contains(marker)) cleanedPrompt else "$marker\n$cleanedPrompt"
        } else {
            userPrompt
        }

        val effectiveUserPrompt = if (loreContext.isNotBlank()) {
            "[Active Lore Context]\n$loreContext\n\n$promptWithMedia"
        } else {
            promptWithMedia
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
                    !hasAudioInputTurn &&
                    !hasNativeOutAudio &&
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
                        message = "Starting fresh generation (thinking=${tuning.enableThinkingMode}, historyTurns=${freshHistory.size}, audioIn=$hasAudioInputTurn, audioGen=$hasNativeOutAudio)",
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

                    if (hasAudioInputTurn || hasNativeOutAudio) {
                        LoomKleidiaiBridge.nativeGenerateMultimodalStream(
                            prompt = sentPrompt,
                            audioPath = if (hasAudioInputTurn) audioFilePath else null,
                            outAudioPath = if (hasNativeOutAudio) outputAudioPath else null,
                            resetKv = !usedIncrementalContinuation,
                            temperature = tuning.temperature,
                            topK = tuning.topK.coerceAtLeast(1),
                            topP = tuning.topP.coerceIn(0.05f, 1.0f),
                            repeatPenalty = tuning.repetitionPenalty.coerceIn(1.0f, 2.0f),
                            maxTokens = tuning.maxGenerateTokens.coerceAtLeast(32),
                            nThreads = tuning.cpuThreads.coerceIn(1, 12),
                            callback = kleidiaiCallback,
                        )
                        if (hasNativeOutAudio && !outputAudioPath.isNullOrBlank()) {
                            val generatedWav = File(outputAudioPath)
                            if (generatedWav.exists() && generatedWav.length() > 44L) {
                                lastGeneratedAudioPath.set(generatedWav.absolutePath)
                            }
                        }
                    } else {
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
                    }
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
        useVulkanRuntime = false
        useKleidiaiRuntime = false
        loadedHasAudioMmproj = false
        loadedSupportsNativeAudioGen = false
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
