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
