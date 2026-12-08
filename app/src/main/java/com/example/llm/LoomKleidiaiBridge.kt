package com.example.llm

object LoomKleidiaiBridge {

    interface StreamCallback {
        fun onDelta(delta: String)
        fun onBenchmark(
            ttftMs: Long,
            decodeCount: Int,
            decodeTps: Double,
            prefillCount: Int,
            prefillTps: Double,
        )
        fun onComplete()
        fun onError(message: String)
    }

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    var lastDiagnosticError: String? = null
        private set

    @Synchronized
    fun ensureLoaded(): Boolean {
        if (loaded) return true
        val isEmulator = runCatching { LiteRtGpuEnvironment.isEmulator() }.getOrDefault(false)
        val res = runCatching {
            // Preload optional companion Vulkan SPIR-V shader bundle (packaged on arm64-v8a)
            // before dlopen'ing libloom_kleidiai_jni.so so its DT_NEEDED entry resolves cleanly.
            runCatching { System.loadLibrary("loom_vk_shaders") }
            System.loadLibrary("loom_kleidiai_jni")
            val ok = nativeInitBackend()
            if (!ok) {
                lastDiagnosticError = runCatching { nativeGetLastError() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "nativeInitBackend() returned false"
                TechnicalLogManager.error(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "nativeInitBackend() returned false",
                    details = lastDiagnosticError,
                )
            } else {
                lastDiagnosticError = null
                val hasKernels = runCatching { nativeHasKleidiai() }.getOrDefault(false)
                val hasVulkan = if (isEmulator) {
                    vulkanSupported = false
                    false
                } else {
                    runCatching { nativeHasVulkanSupport() }.getOrDefault(false)
                }
                val sysInfo = runCatching { nativeGetSystemInfo() }.getOrDefault("")
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "Loaded libloom_kleidiai_jni.so successfully (KLEIDIAI kernels = $hasKernels, Vulkan = $hasVulkan)",
                    details = sysInfo.takeIf { it.isNotBlank() },
                )
            }
            ok
        }
        loaded = res.getOrDefault(false)
        if (!loaded && res.isFailure) {
            lastDiagnosticError = res.exceptionOrNull()?.let { "${it::class.simpleName}: ${it.message}" }
                ?: "Failed to load libloom_kleidiai_jni.so"
            TechnicalLogManager.error(
                category = TechnicalLogCategory.NATIVE,
                tag = "KleidiAI",
                message = "Failed to load native KleidiAI library",
                details = lastDiagnosticError,
            )
        }
        return loaded
    }

    fun recordError(message: String?) {
        val native = if (loaded) runCatching { nativeGetLastError() }.getOrNull()?.takeIf { it.isNotBlank() } else null
        lastDiagnosticError = listOfNotNull(message?.takeIf { it.isNotBlank() }, native)
            .distinct()
            .joinToString(" | ")
            .takeIf { it.isNotBlank() }
        if (lastDiagnosticError != null) {
            TechnicalLogManager.warn(
                category = TechnicalLogCategory.NATIVE,
                tag = "KleidiAI",
                message = lastDiagnosticError!!,
            )
        }
    }

    fun clearError() {
        lastDiagnosticError = null
    }

    @Volatile
    private var extendedControlsSupported: Boolean? = null

    @Volatile
    private var vulkanSupported: Boolean? = null

    fun hasExtendedControls(): Boolean {
        if (!ensureLoaded()) return false
        extendedControlsSupported?.let { return it }
        val supported = runCatching { nativeHasExtendedControls() }.getOrElse { false }
        extendedControlsSupported = supported
        TechnicalLogManager.info(
            category = TechnicalLogCategory.NATIVE,
            tag = "KleidiAI",
            message = "Extended JNI controls capability = $supported (n_batch/n_ubatch/FlashAttention/PrefixRewind)",
        )
        return supported
    }

    fun hasVulkanSupport(): Boolean {
        if (runCatching { LiteRtGpuEnvironment.isEmulator() }.getOrDefault(false)) {
            vulkanSupported = false
            return false
        }
        if (!ensureLoaded()) return false
        vulkanSupported?.let { return it }
        val supported = runCatching { nativeHasVulkanSupport() }.getOrElse { false }
        vulkanSupported = supported
        val devName = if (supported) vulkanDeviceName() else ""
        TechnicalLogManager.info(
            category = TechnicalLogCategory.NATIVE,
            tag = "Vulkan",
            message = "Native ggml-vulkan capability = $supported" + if (devName.isNotBlank()) " ($devName)" else "",
        )
        return supported
    }

    fun vulkanDeviceName(): String {
        if (runCatching { LiteRtGpuEnvironment.isEmulator() }.getOrDefault(false)) {
            return ""
        }
        if (!ensureLoaded()) return ""
        return runCatching { nativeGetVulkanDeviceName() }.getOrDefault("")
    }

    fun isVulkanActiveForLoadedModel(): Boolean {
        if (!loaded) return false
        return runCatching { nativeIsVulkanActive() }.getOrDefault(false)
    }

    fun loadModelWithConfig(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        halfKvCache: Boolean,
        batchSize: Int,
        ubatchSize: Int,
        flashAttnMode: Int,
        gpuLayers: Int = 0,
    ): Int {
        if (!ensureLoaded()) return -1
        if (gpuLayers > 0 && hasVulkanSupport()) {
            val vulkanAttempt = runCatching {
                nativeLoadModelVulkanEx(
                    modelPath = modelPath,
                    nCtx = nCtx,
                    nThreads = nThreads,
                    useMmap = useMmap,
                    halfKvCache = halfKvCache,
                    nBatch = batchSize,
                    nUbatch = ubatchSize,
                    flashAttnMode = flashAttnMode,
                    nGpuLayers = gpuLayers.coerceIn(1, 999),
                )
            }
            vulkanAttempt.onSuccess { rc ->
                return rc
            }.onFailure { err ->
                recordError("nativeLoadModelVulkanEx unavailable/failed: ${err.message}")
                return -4
            }
        }
        return if (hasExtendedControls()) {
            runCatching {
                nativeLoadModelEx(
                    modelPath = modelPath,
                    nCtx = nCtx,
                    nThreads = nThreads,
                    useMmap = useMmap,
                    halfKvCache = halfKvCache,
                    nBatch = batchSize,
                    nUbatch = ubatchSize,
                    flashAttnMode = flashAttnMode,
                )
            }.getOrElse { err ->
                recordError("nativeLoadModelEx failed: ${err.message}")
                -1
            }
        } else {
            TechnicalLogManager.info(
                category = TechnicalLogCategory.NATIVE,
                tag = "KleidiAI",
                message = "Using standard prebuilt nativeLoadModel (batch=$batchSize, ubatch=$ubatchSize, flashAttn=$flashAttnMode tracked via Kotlin)",
            )
            nativeLoadModel(
                modelPath = modelPath,
                nCtx = nCtx,
                nThreads = nThreads,
                useMmap = useMmap,
                halfKvCache = halfKvCache,
            )
        }
    }

    fun getCurrentKvPos(): Int {
        if (!hasExtendedControls()) return -1
        return runCatching { nativeGetCurrentKvPos() }.getOrDefault(-1)
    }

    fun rewindKvToPrefix(prefixTokenPos: Int): Boolean {
        if (prefixTokenPos < 0 || !hasExtendedControls()) return false
        return runCatching { nativeRewindKvToPrefix(prefixTokenPos) }.getOrDefault(false)
    }

    fun loadDraftModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
    ): Int {
        if (!hasExtendedControls()) return -3
        return runCatching {
            nativeLoadDraftModel(modelPath, nCtx, nThreads, useMmap)
        }.getOrElse { err ->
            recordError("nativeLoadDraftModel failed: ${err.message}")
            -1
        }
    }

    fun releaseDraftModel() {
        if (!loaded || extendedControlsSupported != true) return
        runCatching { nativeReleaseDraftModel() }
    }

    fun hasDraftModelLoaded(): Boolean {
        if (!hasExtendedControls()) return false
        return runCatching { nativeHasDraftLoaded() }.getOrDefault(false)
    }

    fun setSpeculativeDraftTokens(draftTokens: Int) {
        if (!hasExtendedControls()) return
        runCatching { nativeSetSpeculativeDraftTokens(draftTokens.coerceIn(2, 8)) }
    }

    fun getLoadedArchitectureInfo(fallbackDisplayName: String = ""): com.example.data.model.LoadedArchitectureMetadata? {
        if (!loaded) return null
        val raw = runCatching { nativeGetLoadedArchitectureInfo() }.getOrNull() ?: return null
        return com.example.data.model.LoadedArchitectureMetadata.parseKeyValueString(
            raw = raw,
            fallbackDisplayName = fallbackDisplayName,
        )
    }

    fun setThreadSchedule(decodeThreads: Int, prefillThreads: Int) {
        if (!loaded) return
        runCatching {
            nativeSetThreadSchedule(
                decodeThreads = decodeThreads.coerceIn(1, 12),
                prefillThreads = prefillThreads.coerceIn(1, 12),
            )
        }
    }

    fun setCustomStops(stops: List<String>) {
        if (!loaded) return
        runCatching {
            nativeSetCustomStops(stops.filter { it.isNotEmpty() }.distinct().toTypedArray())
        }
    }

    fun isAvailable(): Boolean = ensureLoaded()

    fun hasKleidiaiKernels(): Boolean =
        ensureLoaded() && runCatching { nativeHasKleidiai() }.getOrDefault(false)

    fun supportsThinkingTemplate(): Boolean =
        ensureLoaded() && runCatching { nativeSupportsThinkingTemplate() }.getOrDefault(false)

    fun systemInfoSummary(): String =
        if (ensureLoaded()) runCatching { nativeGetSystemInfo() }.getOrDefault("") else ""

    fun lastNativeError(): String =
        if (loaded) runCatching { nativeGetLastError() }.getOrDefault("") else ""

    external fun nativeInitBackend(): Boolean

    external fun nativeHasKleidiai(): Boolean

    external fun nativeHasExtendedControls(): Boolean

    external fun nativeHasVulkanSupport(): Boolean

    external fun nativeGetVulkanDeviceName(): String

    external fun nativeIsVulkanActive(): Boolean

    external fun nativeGetLoadedArchitectureInfo(): String

    external fun nativeSetThreadSchedule(decodeThreads: Int, prefillThreads: Int)

    external fun nativeSetCustomStops(stops: Array<String>)

    external fun nativeGetSystemInfo(): String

    external fun nativeGetLastError(): String

    external fun nativeSupportsThinkingTemplate(): Boolean

    external fun nativeLoadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        halfKvCache: Boolean,
    ): Int

    external fun nativeLoadModelEx(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        halfKvCache: Boolean,
        nBatch: Int,
        nUbatch: Int,
        flashAttnMode: Int,
    ): Int

    external fun nativeLoadModelVulkanEx(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        halfKvCache: Boolean,
        nBatch: Int,
        nUbatch: Int,
        flashAttnMode: Int,
        nGpuLayers: Int,
    ): Int

    external fun nativeGetCurrentKvPos(): Int

    external fun nativeRewindKvToPrefix(prefixPos: Int): Boolean

    external fun nativeLoadDraftModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
    ): Int

    external fun nativeReleaseDraftModel()

    external fun nativeHasDraftLoaded(): Boolean

    external fun nativeSetSpeculativeDraftTokens(draftTokens: Int)

    external fun nativeFormatChatPrompt(
        roles: Array<String>,
        contents: Array<String>,
        addGenerationPrompt: Boolean,
        enableThinking: Boolean,
    ): String

    external fun nativeResetKv()

    external fun nativeCancel()

    external fun nativeGenerateStream(
        prompt: String,
        resetKv: Boolean,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
        maxTokens: Int,
        nThreads: Int,
        callback: StreamCallback,
    )

    external fun nativeRelease()
}
