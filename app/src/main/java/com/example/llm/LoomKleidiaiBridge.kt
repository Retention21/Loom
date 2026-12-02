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
        val res = runCatching {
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
                val sysInfo = runCatching { nativeGetSystemInfo() }.getOrDefault("")
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.NATIVE,
                    tag = "KleidiAI",
                    message = "Loaded libloom_kleidiai_jni.so successfully (KLEIDIAI kernels = $hasKernels)",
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
