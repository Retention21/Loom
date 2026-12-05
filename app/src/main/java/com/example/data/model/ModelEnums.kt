package com.example.data.model

enum class ModelFormat {
    LITERT_LM,
    GGUF;

    val label: String
        get() = when (this) {
            LITERT_LM -> "LiteRT"
            GGUF -> "GGUF"
        }
}

enum class InferenceEngineType {
    LITERT_LM,
    LLAMA_CPP;

    val displayName: String
        get() = when (this) {
            LITERT_LM -> "LiteRT-LM"
            LLAMA_CPP -> "llama.cpp"
        }
}

enum class HardwareBackend {
    CPU,
    GPU;

    val displayName: String
        get() = when (this) {
            CPU -> "CPU"
            GPU -> "GPU (OpenCL)"
        }

    fun displayNameForEngine(engine: InferenceEngineType): String = when (this) {
        CPU -> "CPU"
        GPU -> when (engine) {
            InferenceEngineType.LLAMA_CPP -> "GPU (Vulkan)"
            InferenceEngineType.LITERT_LM -> "GPU (OpenCL)"
        }
    }
}

enum class ModelRole {
    CHAT,
    LOREBOOK;

    val displayName: String
        get() = when (this) {
            CHAT -> "Chat Model"
            LOREBOOK -> "Lorebook Model"
        }
}

enum class FlashAttentionMode(val label: String) {
    AUTO("Auto"),
    ENABLED("On"),
    DISABLED("Off"),
}

enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM,
}

data class InferenceTelemetry(
    val tokensPerSecond: Double = 0.0,
    val timeToFirstTokenMs: Long = 0L,
    val totalTokens: Int = 0,
    val appPssMb: Long = 0L,
    val systemAvailRamMb: Long = 0L,
    val engineLabel: String = "No model loaded",
)

data class BenchmarkRunConfig(
    val modelId: Long,
    val turnCount: Int = 4,
    val averagePromptTokens: Int = 256,
    val maxTokensPerTurn: Int = 128,
    val engineType: InferenceEngineType,
    val backend: HardwareBackend,
    val enableKleidiai: Boolean = true,
    val vulkanGpuLayers: Int = 99,
    val contextLength: Int = 2048,
    val halfKvCache: Boolean = false,
    val cpuThreads: Int = 4,
    val useFp16Activations: Boolean = false,
    val batchSize: Int = 512,
    val ubatchSize: Int = 512,
    val flashAttentionMode: FlashAttentionMode = FlashAttentionMode.AUTO,
) {
    fun clampedBatchSize(): Int = batchSize.coerceIn(64, contextLength.coerceAtLeast(128))
    fun clampedUbatchSize(): Int = ubatchSize.coerceIn(32, clampedBatchSize())
}

data class BenchmarkResult(
    val id: Long,
    val timestampMs: Long,
    val modelName: String,
    val engineLabel: String,
    val durationMs: Long,
    val turnCount: Int,
    val averagePromptTokens: Int,
    val totalPrefillTokens: Int,
    val contextLength: Int,
    val batchSize: Int,
    val ubatchSize: Int,
    val cpuThreads: Int,
    val halfKvCache: Boolean,
    val flashAttentionMode: FlashAttentionMode,
    val prefillTokensPerSecond: Double,
    val decodeTokensPerSecond: Double,
    val timeToFirstTokenMs: Long,
    val totalTokensGenerated: Int,
    val baselinePssMb: Long,
    val peakPssMb: Long,
    val deltaRamMb: Long,
)

