package com.example.llm

import java.util.concurrent.atomic.AtomicBoolean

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

    private val loadAttempted = AtomicBoolean(false)

    @Volatile
    private var loaded: Boolean = false

    fun ensureLoaded(): Boolean {
        if (loadAttempted.compareAndSet(false, true)) {
            loaded = runCatching {
                System.loadLibrary("loom_kleidiai_jni")
                nativeInitBackend()
            }.getOrDefault(false)
        }
        return loaded
    }

    fun isAvailable(): Boolean = ensureLoaded()

    fun hasKleidiaiKernels(): Boolean =
        ensureLoaded() && runCatching { nativeHasKleidiai() }.getOrDefault(false)

    fun systemInfoSummary(): String =
        if (ensureLoaded()) runCatching { nativeGetSystemInfo() }.getOrDefault("") else ""

    external fun nativeInitBackend(): Boolean

    external fun nativeHasKleidiai(): Boolean

    external fun nativeGetSystemInfo(): String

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
