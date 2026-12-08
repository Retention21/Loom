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

enum class ArchitectureFamily(val label: String) {
    TRANSFORMER("Transformer"),
    RWKV("RWKV"),
    MAMBA("Mamba"),
    HYBRID_RECURRENT("Hybrid RNN");

    val isRecurrentOrHybrid: Boolean
        get() = this != TRANSFORMER

    val isPureRecurrent: Boolean
        get() = this == RWKV || this == MAMBA

    companion object {
        fun fromArchAndName(
            arch: String,
            modelName: String,
            isRecurrent: Boolean = false,
            isHybrid: Boolean = false,
        ): ArchitectureFamily {
            val combined = "${arch.lowercase()} ${modelName.lowercase()}"
            return when {
                combined.contains("rwkv") -> RWKV
                combined.contains("mamba") && !isHybrid -> MAMBA
                combined.contains("jamba") ||
                    combined.contains("lfm") ||
                    combined.contains("qwen3next") ||
                    combined.contains("qwen3_next") ||
                    combined.contains("deltanet") ||
                    combined.contains("bamba") ||
                    combined.contains("nemotron") ||
                    combined.contains("gla") -> HYBRID_RECURRENT
                isHybrid -> HYBRID_RECURRENT
                isRecurrent -> RWKV
                else -> TRANSFORMER
            }
        }
    }
}

enum class PromptTemplatePreset(val label: String) {
    AUTO("Auto"),
    GGUF_EMBEDDED("GGUF"),
    RWKV_WORLD("RWKV World"),
    CHATML("ChatML"),
    LLAMA3("Llama-3"),
    RAW("Raw"),
}

enum class FallbackCategory(val shortLabel: String) {
    BACKEND("GPU -> CPU"),
    KERNEL("CPU Kernel"),
    ATTENTION("Attention"),
    TEMPLATE("Template"),
    THINKING("Reply Recovery"),
    CONTEXT("Lore Rollover"),
}

data class FallbackNoticeEvent(
    val category: FallbackCategory,
    val title: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class LoadedArchitectureMetadata(
    val arch: String = "",
    val modelName: String = "",
    val family: ArchitectureFamily = ArchitectureFamily.TRANSFORMER,
    val isRecurrent: Boolean = false,
    val isHybrid: Boolean = false,
    val canShift: Boolean = true,
    val hasExplicitTemplate: Boolean = true,
    val supportsThinking: Boolean = false,
    val addBos: Boolean = true,
    val vulkanActive: Boolean = false,
    val kleidiaiActive: Boolean = false,
    val flaFallback: Boolean = false,
    val vulkanFallback: Boolean = false,
    val fallbackReason: String = "",
    val nCtx: Int = 2048,
    val curPos: Int = 0,
) {
    companion object {
        fun parseKeyValueString(
            raw: String,
            fallbackDisplayName: String = "",
        ): LoadedArchitectureMetadata {
            if (raw.isBlank()) {
                return LoadedArchitectureMetadata(
                    modelName = fallbackDisplayName,
                    family = ArchitectureFamily.fromArchAndName("", fallbackDisplayName),
                )
            }
            val map = buildMap {
                raw.lineSequence().forEach { line ->
                    val idx = line.indexOf('=')
                    if (idx > 0) {
                        put(line.substring(0, idx).trim(), line.substring(idx + 1).trim())
                    }
                }
            }
            fun bool(key: String, default: Boolean = false): Boolean {
                val v = map[key] ?: return default
                return v == "1" || v.equals("true", ignoreCase = true)
            }
            val arch = map["arch"].orEmpty()
            val name = map["name"].orEmpty().ifBlank { fallbackDisplayName }
            val isRecurrent = bool("isRecurrent", false)
            val isHybrid = bool("isHybrid", false)
            val rawCanShift = bool("canShift", !isRecurrent && !isHybrid)
            val family = ArchitectureFamily.fromArchAndName(
                arch = arch,
                modelName = name.ifBlank { fallbackDisplayName },
                isRecurrent = isRecurrent,
                isHybrid = isHybrid,
            )
            return LoadedArchitectureMetadata(
                arch = arch,
                modelName = name,
                family = family,
                isRecurrent = isRecurrent,
                isHybrid = isHybrid,
                canShift = rawCanShift && !isRecurrent && !isHybrid,
                hasExplicitTemplate = bool("hasExplicitTemplate", false),
                supportsThinking = bool("supportsThinking", false),
                addBos = bool("addBos", true),
                vulkanActive = bool("vulkanActive", false),
                kleidiaiActive = bool("kleidiaiActive", false),
                flaFallback = bool("flaFallback", false),
                vulkanFallback = bool("vulkanFallback", false),
                fallbackReason = map["fallbackReason"].orEmpty(),
                nCtx = map["nCtx"]?.toIntOrNull() ?: 2048,
                curPos = map["curPos"]?.toIntOrNull() ?: 0,
            )
        }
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

data class BenchmarkRunConfig(
    val modelId: Long,
    val turnCount: Int = 4,
    val averagePromptTokens: Int = 256,
    val maxTokensPerTurn: Int = 128,
    val engineType: InferenceEngineType,
    val backend: HardwareBackend,
    val enableKleidiai: Boolean = true,
    val vulkanGpuLayers: Int = 16,
    val contextLength: Int = 2048,
    val halfKvCache: Boolean = false,
    val cpuThreads: Int = 2,
    val prefillThreads: Int = 4,
    val useFp16Activations: Boolean = false,
    val batchSize: Int = 512,
    val ubatchSize: Int = 256,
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

