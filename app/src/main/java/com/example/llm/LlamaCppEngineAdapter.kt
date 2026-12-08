package com.example.llm

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.data.local.ImportedModelEntity
import com.example.data.model.ArchitectureFamily
import com.example.data.model.FallbackCategory
import com.example.data.model.FallbackNoticeEvent
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.LoadedArchitectureMetadata
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.example.data.model.PromptTemplatePreset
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
    private val onFallbackNoticesChanged: ((List<FallbackNoticeEvent>) -> Unit)? = null,
) : LlmInferenceEngine {

    private data class SessionSnapshot(
        val conversationId: Long,
        val modelId: Long,
        val systemInstruction: String,
        val enableThinkingMode: Boolean,
        val promptPreset: PromptTemplatePreset,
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
    private var activeResolvedPath: String? = null
    private var activeLoadedModel: ImportedModelEntity? = null
    private var _loadedArchitecture: LoadedArchitectureMetadata? = null
    private val _fallbackNotices = mutableListOf<FallbackNoticeEvent>()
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

    override val loadedArchitecture: LoadedArchitectureMetadata?
        get() = _loadedArchitecture

    override val fallbackNotices: List<FallbackNoticeEvent>
        get() = synchronized(_fallbackNotices) { _fallbackNotices.toList() }

    override val runtimeDetail: String
        get() {
            val archPrefix = _loadedArchitecture?.family
                ?.takeIf { it.isRecurrentOrHybrid }
                ?.let { "${it.label} · " }
                .orEmpty()
            val backendPart = when {
                useVulkanRuntime && useKleidiaiRuntime -> "Vulkan + KleidiAI"
                useVulkanRuntime -> "Vulkan"
                useKleidiaiRuntime -> "KleidiAI"
                else -> "NEON"
            }
            return "$archPrefix$backendPart"
        }

    private var loadedModelDisplayName: String = ""

    fun updateLoadedModelTemplatePreset(preset: PromptTemplatePreset) {
        activeLoadedModel = activeLoadedModel?.copy(promptTemplateOverride = preset)
        sessionSnapshot = null
    }

    private fun recordFallbackNotice(event: FallbackNoticeEvent) {
        val snapshot = synchronized(_fallbackNotices) {
            val idx = _fallbackNotices.indexOfFirst { it.category == event.category }
            if (idx >= 0) {
                _fallbackNotices[idx] = event
            } else {
                _fallbackNotices.add(event)
            }
            _fallbackNotices.toList()
        }
        onFallbackNoticesChanged?.invoke(snapshot)
    }

    private fun clearFallbackNotices() {
        synchronized(_fallbackNotices) { _fallbackNotices.clear() }
        onFallbackNoticesChanged?.invoke(emptyList())
    }

    override fun consumeLastTurnBenchmark(): EngineTurnBenchmark? =
        lastTurnBenchmark.getAndSet(null)

    override fun currentContextOccupancy(): Pair<Int, Int>? {
        if (!isModelLoaded.get() || !useKleidiaiRuntime) return null
        val curPos = LoomKleidiaiBridge.getCurrentKvPos()
        if (curPos < 0) return null
        val cap = (_loadedArchitecture?.nCtx ?: loadedContextLength).coerceAtLeast(256)
        return curPos to cap
    }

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
        clearFallbackNotices()
        lastTurnBenchmark.set(null)
        LoomKleidiaiBridge.clearError()

        val wantsVulkan = model.preferredBackend == HardwareBackend.GPU
        var gpuFallbackNotice: String? = null

        val effectiveThreads = tuning.cpuThreads.coerceIn(1, 12)
        val effectivePrefillThreads = tuning.prefillThreads.coerceIn(effectiveThreads, 12)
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
            message = "Loading ${model.displayName} (backend=${model.preferredBackend.name}, ngl=${if (wantsVulkan) tuning.vulkanGpuLayers else 0}, nCtx=$nCtxSafe, batch=$effectiveBatch, ubatch=$effectiveUbatch, flash=${tuning.flashAttentionMode.label}, dec=$effectiveThreads, prefill=$effectivePrefillThreads, halfKv=${tuning.halfKvCache}, kleidiai=${tuning.enableKleidiai})",
            details = "Format=${model.format.label}, Size=${TelemetryHelper.formatBytes(model.fileSizeBytes)}, Preset=${model.promptTemplateOverride.label}",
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
                recordFallbackNotice(
                    FallbackNoticeEvent(
                        category = FallbackCategory.KERNEL,
                        title = "KleidiAI -> Legacy NEON",
                        detail = kleidiaiFailureNotice,
                    )
                )
                TechnicalLogManager.warn(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "Native bridge not loaded: $kleidiaiFailureNotice",
                )
            } else {
                val isEmulator = runCatching { LiteRtGpuEnvironment.isEmulator() }.getOrDefault(false)
                val nativeVulkanReady = wantsVulkan && !isEmulator && LoomKleidiaiBridge.hasVulkanSupport()
                if (wantsVulkan && !nativeVulkanReady) {
                    val notice = if (isEmulator) {
                        "Android Emulator detected (no GPU render node); running GGUF on llama.cpp CPU."
                    } else {
                        "Vulkan native backend unavailable on this device; running on ARM KleidiAI CPU."
                    }
                    gpuFallbackNotice = notice
                    recordFallbackNotice(
                        FallbackNoticeEvent(
                            category = FallbackCategory.BACKEND,
                            title = "Vulkan -> KleidiAI CPU",
                            detail = notice,
                        )
                    )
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
                        recordFallbackNotice(
                            FallbackNoticeEvent(
                                category = FallbackCategory.BACKEND,
                                title = "Vulkan -> KleidiAI CPU",
                                detail = notice,
                            )
                        )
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
                    LoomKleidiaiBridge.setThreadSchedule(effectiveThreads, effectivePrefillThreads)
                    val archMeta = LoomKleidiaiBridge.getLoadedArchitectureInfo(model.displayName)
                    _loadedArchitecture = archMeta
                    activeLoadedModel = model
                    activeResolvedPath = resolvedPath

                    val vulkanActive = LoomKleidiaiBridge.isVulkanActiveForLoadedModel()
                    useVulkanRuntime = vulkanActive
                    useKleidiaiRuntime = true
                    loadedModelDisplayName = model.displayName
                    val resolvedBackend = if (vulkanActive) HardwareBackend.GPU else HardwareBackend.CPU
                    onModelInitialized(model.id, contextLength, attachLegacySession = false, backend = resolvedBackend)

                    if (archMeta?.vulkanFallback == true) {
                        recordFallbackNotice(
                            FallbackNoticeEvent(
                                category = FallbackCategory.BACKEND,
                                title = "Vulkan -> KleidiAI CPU",
                                detail = archMeta.fallbackReason.ifBlank {
                                    "Native Vulkan context creation failed; fell back to ARM KleidiAI CPU."
                                },
                            )
                        )
                    }
                    if (archMeta?.flaFallback == true) {
                        recordFallbackNotice(
                            FallbackNoticeEvent(
                                category = FallbackCategory.ATTENTION,
                                title = "Attn -> Standard Kernel",
                                detail = archMeta.fallbackReason.ifBlank {
                                    "Flash Linear Attention unavailable or failed on this model; automatically switched to standard attention."
                                },
                            )
                        )
                    }
                    if (!LoomKleidiaiBridge.hasKleidiaiKernels()) {
                        recordFallbackNotice(
                            FallbackNoticeEvent(
                                category = FallbackCategory.KERNEL,
                                title = "KleidiAI -> NEON",
                                detail = "KleidiAI hardware kernels inactive on this ABI; running standard ARM NEON.",
                            )
                        )
                    }

                    // Probe template status upfront so AUTO template fallback is immediately visible after load
                    val probeTemplate = PromptTemplateFormatter.format(
                        preset = model.promptTemplateOverride,
                        archFamily = archMeta?.family ?: ArchitectureFamily.fromArchAndName("", model.displayName),
                        hasExplicitGgufTemplate = archMeta?.hasExplicitTemplate ?: false,
                        templatedFromGguf = if (archMeta?.hasExplicitTemplate == true) "<ok>" else null,
                        history = emptyList(),
                        userPrompt = "probe",
                        systemInstruction = "",
                        modelDisplayName = model.displayName,
                        supportsThinkingTemplate = archMeta?.supportsThinking ?: false,
                        enableThinking = tuning.enableThinkingMode,
                    )
                    probeTemplate.fallbackNotice?.let { recordFallbackNotice(it) }

                    val currentNotices = fallbackNotices
                    val kernelNotice = gpuFallbackNotice
                        ?: currentNotices.firstOrNull()?.detail
                    val gpuInfo = if (vulkanActive) {
                        "Vulkan (${LoomKleidiaiBridge.vulkanDeviceName().ifBlank { "GPU" }}, ngl=${tuning.vulkanGpuLayers})"
                    } else {
                        "KleidiAI CPU"
                    }
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.NATIVE,
                        tag = if (vulkanActive) "Vulkan" else "KleidiAI",
                        message = "Model loaded via $gpuInfo (arch=${archMeta?.arch?.ifBlank { "?" } ?: "gguf"}, family=${archMeta?.family?.label}, recurrent=${archMeta?.isRecurrent}, hybrid=${archMeta?.isHybrid}, canShift=${archMeta?.canShift}, threads=$effectiveThreads/$effectivePrefillThreads, batch=$effectiveBatch, ubatch=$effectiveUbatch)",
                        details = "Path: $resolvedPath\nKernels: ${LoomKleidiaiBridge.hasKleidiaiKernels()}\nVulkanActive: $vulkanActive\nNotice: $kernelNotice",
                    )
                    return@withContext EngineLoadResult.Success(
                        actualBackend = resolvedBackend,
                        fallbackNotice = kernelNotice,
                        architecture = archMeta,
                        fallbackNotices = currentNotices,
                    )
                }

                val detail = LoomKleidiaiBridge.lastDiagnosticError ?: "rc=$rc"
                kleidiaiFailureNotice = "Native load fallback to NEON ($detail)"
                recordFallbackNotice(
                    FallbackNoticeEvent(
                        category = FallbackCategory.KERNEL,
                        title = "KleidiAI -> Legacy NEON",
                        detail = kleidiaiFailureNotice,
                    )
                )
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
            activeLoadedModel = model
            activeResolvedPath = resolvedPath
            _loadedArchitecture = LoadedArchitectureMetadata(
                modelName = model.displayName,
                family = ArchitectureFamily.fromArchAndName("", model.displayName),
            )
            loadedModelDisplayName = model.displayName
            onModelInitialized(model.id, contextLength, attachLegacySession = true, backend = HardwareBackend.CPU)
            if (!tuning.enableKleidiai) {
                recordFallbackNotice(
                    FallbackNoticeEvent(
                        category = FallbackCategory.KERNEL,
                        title = "Standard NEON CPU",
                        detail = "KleidiAI optimization disabled in Advanced Tuning.",
                    )
                )
            }
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "llama.cpp",
                message = "Model loaded with legacy NEON bridge (batch=$effectiveBatch)",
                details = "Path: $resolvedPath\nNotice: ${kleidiaiFailureNotice ?: gpuFallbackNotice}",
            )
            return@withContext EngineLoadResult.Success(
                actualBackend = HardwareBackend.CPU,
                fallbackNotice = kleidiaiFailureNotice ?: gpuFallbackNotice,
                architecture = _loadedArchitecture,
                fallbackNotices = fallbackNotices,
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
                if (useKleidiaiRuntime) {
                    LoomKleidiaiBridge.setThreadSchedule(
                        decodeThreads = tuning.cpuThreads.coerceIn(1, 12),
                        prefillThreads = tuning.prefillThreads.coerceIn(tuning.cpuThreads.coerceIn(1, 12), 12),
                    )
                }

                val prev = sessionSnapshot
                val currentModelId = loadedModelId
                val activePreset = activeLoadedModel?.promptTemplateOverride ?: PromptTemplatePreset.AUTO
                val archMeta = _loadedArchitecture
                val isRecurrentOrHybrid = archMeta?.isRecurrent == true || archMeta?.isHybrid == true
                val replyBudget = tuning.maxGenerateTokens.coerceAtLeast(128)
                val estDeltaTokens = (effectiveUserPrompt.length / 3) + 32

                var continuationDelta: String? = null
                var candidateFullTranscript: String? = null
                var usedIncrementalContinuation = false
                var formattedForTurn: FormattedPromptResult? = null

                val canReuseSession = tuning.enablePrefixCaching &&
                    (useKleidiaiRuntime || activeSession != null) &&
                    prev != null &&
                    conversationId != null &&
                    currentModelId != null &&
                    prev.conversationId == conversationId &&
                    prev.modelId == currentModelId &&
                    prev.promptPreset == activePreset &&
                    prev.systemInstruction == effectiveSystemInstruction &&
                    prev.enableThinkingMode == tuning.enableThinkingMode &&
                    history.size == prev.expectedNextHistorySize &&
                    history.lastOrNull()?.content?.trim() == prev.lastReplyRaw.trim() &&
                    (prev.approxTokenCount + estDeltaTokens + replyBudget) < loadedContextLength

                if (canReuseSession && prev != null) {
                    val fullFormatted = formatChatPromptWithTemplate(
                        history = prev.recordedTurns,
                        userPrompt = effectiveUserPrompt,
                        systemInstruction = effectiveSystemInstruction,
                        enableThinking = tuning.enableThinkingMode,
                        preset = activePreset,
                        capHistory = false,
                    )
                    val delta = LlamaPromptContinuationHelper.extractIncrementalDelta(
                        previousPromptPlusReply = prev.lastFormattedPrompt + prev.lastReplyRaw,
                        newFullPrompt = fullFormatted.prompt,
                    )
                    if (delta != null) {
                        continuationDelta = delta
                        candidateFullTranscript = fullFormatted.prompt
                        formattedForTurn = fullFormatted
                        usedIncrementalContinuation = true
                    }
                }

                val freshHistoryLimit = if (isRecurrentOrHybrid) 4 else 8
                val sentPrompt = if (usedIncrementalContinuation && continuationDelta != null) {
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.INFERENCE,
                        tag = "llama.cpp",
                        message = "Prefix/state cache hit: incremental delta (${continuationDelta.length} chars)",
                        details = "Conversation: $conversationId, Family: ${archMeta?.family?.label ?: "Transformer"}",
                    )
                    continuationDelta
                } else {
                    if (useKleidiaiRuntime) {
                        LoomKleidiaiBridge.nativeResetKv()
                    } else {
                        activeSession?.let { runCatching { it.reset() } }
                    }
                    sessionSnapshot = null
                    val freshHistory = history.takeLast(freshHistoryLimit)
                    val freshFormatted = formatChatPromptWithTemplate(
                        history = freshHistory,
                        userPrompt = effectiveUserPrompt,
                        systemInstruction = effectiveSystemInstruction,
                        enableThinking = tuning.enableThinkingMode,
                        preset = activePreset,
                        capHistory = false,
                    )
                    formattedForTurn = freshFormatted
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.INFERENCE,
                        tag = "llama.cpp",
                        message = "Starting fresh generation (thinking=${tuning.enableThinkingMode}, preset=${freshFormatted.resolvedPreset.label}, historyTurns=${freshHistory.size})",
                        details = "Prompt Length: ${freshFormatted.prompt.length} chars, Runtime: $runtimeDetail",
                    )
                    candidateFullTranscript = freshFormatted.prompt
                    freshFormatted.prompt
                }

                formattedForTurn?.let { res ->
                    if (useKleidiaiRuntime) {
                        LoomKleidiaiBridge.setCustomStops(res.customStops)
                    }
                    res.fallbackNotice?.let { recordFallbackNotice(it) }
                }

                if (useKleidiaiRuntime) {
                    fun runNativeStream(promptText: String, resetKvFlag: Boolean) {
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
                            }

                            override fun onError(message: String) {
                                errorRef.compareAndSet(null, message)
                            }
                        }

                        LoomKleidiaiBridge.nativeGenerateStream(
                            prompt = promptText,
                            resetKv = resetKvFlag,
                            temperature = tuning.temperature,
                            topK = tuning.topK.coerceAtLeast(1),
                            topP = tuning.topP.coerceIn(0.05f, 1.0f),
                            repeatPenalty = tuning.repetitionPenalty.coerceIn(1.0f, 2.0f),
                            maxTokens = tuning.maxGenerateTokens.coerceAtLeast(32),
                            nThreads = tuning.cpuThreads.coerceIn(1, 12),
                            callback = kleidiaiCallback,
                        )
                    }

                    runNativeStream(sentPrompt, !usedIncrementalContinuation)

                    val firstError = errorRef.get()
                    val canRetryVulkanOnCpu = !generatedCleanly &&
                        firstError != null &&
                        !firstError.startsWith("LOOM_CONTEXT_LIMIT_NON_SHIFTABLE:") &&
                        rawReply.isEmpty() &&
                        useVulkanRuntime &&
                        activeResolvedPath != null

                    if (canRetryVulkanOnCpu) {
                        val path = activeResolvedPath!!
                        TechnicalLogManager.warn(
                            category = TechnicalLogCategory.NATIVE,
                            tag = "Vulkan",
                            message = "Vulkan decode failed ($firstError); automatically falling back to ARM KleidiAI CPU",
                        )
                        runCatching { LoomKleidiaiBridge.nativeRelease() }
                        val flashInt = when (tuning.flashAttentionMode) {
                            com.example.data.model.FlashAttentionMode.AUTO -> 0
                            com.example.data.model.FlashAttentionMode.ENABLED -> 1
                            com.example.data.model.FlashAttentionMode.DISABLED -> 2
                        }
                        val cpuRc = attemptNativeLoad(
                            path = path,
                            nCtx = loadedContextLength,
                            nThreads = tuning.cpuThreads.coerceIn(1, 12),
                            useMmap = tuning.useMmap,
                            halfKvCache = tuning.halfKvCache,
                            nBatch = tuning.effectiveBatchSize(loadedContextLength),
                            nUbatch = tuning.effectiveUbatchSize(loadedContextLength),
                            flashAttnMode = flashInt,
                            gpuLayers = 0,
                        )
                        if (cpuRc == 0) {
                            LoomKleidiaiBridge.setThreadSchedule(
                                tuning.cpuThreads.coerceIn(1, 12),
                                tuning.prefillThreads.coerceIn(tuning.cpuThreads.coerceIn(1, 12), 12),
                            )
                            formattedForTurn?.let { LoomKleidiaiBridge.setCustomStops(it.customStops) }
                            _loadedArchitecture = LoomKleidiaiBridge.getLoadedArchitectureInfo(loadedModelDisplayName)
                            useVulkanRuntime = false
                            activeBackend = HardwareBackend.CPU
                            recordFallbackNotice(
                                FallbackNoticeEvent(
                                    category = FallbackCategory.BACKEND,
                                    title = "Vulkan -> KleidiAI CPU",
                                    detail = "GPU inference error ($firstError); automatically switched to KleidiAI CPU.",
                                )
                            )
                            errorRef.set(null)
                            val fallbackPrompt = candidateFullTranscript ?: sentPrompt
                            runNativeStream(fallbackPrompt, true)
                        }
                    }
                    tokenChannel.close()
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
                if (useKleidiaiRuntime) {
                    val freshPos = LoomKleidiaiBridge.getCurrentKvPos()
                    if (freshPos >= 0) {
                        _loadedArchitecture = _loadedArchitecture?.copy(curPos = freshPos)
                    }
                }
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
                        history.takeLast(freshHistoryLimit)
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
                        promptPreset = activePreset,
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
                if (err.startsWith("LOOM_CONTEXT_LIMIT_NON_SHIFTABLE:")) {
                    throw NonShiftableContextOverflowException(
                        err.removePrefix("LOOM_CONTEXT_LIMIT_NON_SHIFTABLE:").trim()
                    )
                }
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

        val activePreset = activeLoadedModel?.promptTemplateOverride ?: PromptTemplatePreset.AUTO
        val formatted = formatChatPromptWithTemplate(
            history = emptyList(),
            userPrompt = prompt,
            systemInstruction = buildEffectiveSystemInstruction(systemInstruction, enableThinkingMode = false),
            enableThinking = false,
            preset = activePreset,
            capHistory = false,
        )
        val formattedPrompt = formatted.prompt

        try {
            if (useKleidiaiRuntime) {
                LoomKleidiaiBridge.setThreadSchedule(
                    decodeThreads = tuning.cpuThreads.coerceIn(1, 12),
                    prefillThreads = tuning.prefillThreads.coerceIn(tuning.cpuThreads.coerceIn(1, 12), 12),
                )
                LoomKleidiaiBridge.setCustomStops(formatted.customStops)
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
            val rawOut = output.toString()
            ThoughtParser.stripThinkingTags(rawOut)
                .ifBlank { ThoughtParser.recoverVisibleFromExhaustedThinking(rawOut).orEmpty() }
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

    private fun formatChatPromptWithTemplate(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        enableThinking: Boolean,
        preset: PromptTemplatePreset,
        capHistory: Boolean = true,
    ): FormattedPromptResult {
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

        val shouldQueryNativeTemplate = preset == PromptTemplatePreset.AUTO ||
            preset == PromptTemplatePreset.GGUF_EMBEDDED

        val templated = if (!shouldQueryNativeTemplate) {
            null
        } else if (useKleidiaiRuntime) {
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

        val arch = _loadedArchitecture
        val supportsThinking = (useKleidiaiRuntime && (arch?.supportsThinking == true || LoomKleidiaiBridge.supportsThinkingTemplate()))
        val formatted = PromptTemplateFormatter.format(
            preset = preset,
            archFamily = arch?.family ?: ArchitectureFamily.fromArchAndName("", loadedModelDisplayName),
            hasExplicitGgufTemplate = arch?.hasExplicitTemplate ?: (!templated.isNullOrBlank()),
            templatedFromGguf = templated,
            history = turnsToUse,
            userPrompt = userPrompt,
            systemInstruction = systemInstruction,
            modelDisplayName = loadedModelDisplayName,
            supportsThinkingTemplate = supportsThinking,
            enableThinking = enableThinking,
        )

        TechnicalLogManager.debug(
            category = TechnicalLogCategory.INFERENCE,
            tag = "Template",
            message = "Formatted prompt (${formatted.prompt.length} chars, preset=${formatted.resolvedPreset.label}, stops=${formatted.customStops.size})",
        )

        return formatted
    }

    override suspend fun resetConversationCache() {
        withContext(dispatcher) {
            sessionSnapshot = null
            if (useKleidiaiRuntime) {
                runCatching { LoomKleidiaiBridge.nativeResetKv() }
            } else {
                runCatching { activeSession?.reset() }
            }
            _loadedArchitecture = _loadedArchitecture?.copy(curPos = 0)
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "llama.cpp",
                message = "Conversation state/KV cache reset",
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
        activeResolvedPath = null
        activeLoadedModel = null
        _loadedArchitecture = null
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
