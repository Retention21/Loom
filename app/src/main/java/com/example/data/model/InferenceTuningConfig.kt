package com.example.data.model

import com.example.llm.CpuTopologyHelper
import com.example.llm.SocCapabilityDetector
import com.example.ui.theme.ThemePreference

const val DEFAULT_LOREBOOK_RULES: String =
    "Extract durable facts from the dialogue. Follow strictly:\n" +
        "1. Output 0-4 lines only: UPSERT | <Title> | <kw1, kw2> | <Fact <= 22 words>\n" +
        "2. Update existing titles if changed; ignore greetings and small talk.\n" +
        "3. Never invent unstated details.\n" +
        "4. If nothing durable changed, output: NONE"

const val STREAM_PACE_MIN_TPS: Float = 1f
const val STREAM_PACE_MAX_VALUE: Float = 61f

enum class SweepRevealStyle(val label: String) {
    SLIDING_CURTAIN("Curtain"),
    SHIMMER_GRADIENT("Shimmer"),
    GPU_BLUR("GPU Blur"),
}

data class InferenceTuningConfig(
    val chatContextLength: Int = 2048,
    val lorebookContextLength: Int = 1024,
    val cpuThreads: Int = CpuTopologyHelper.detectedProfile.bigCoreCount,
    val useMmap: Boolean = true,
    // Advanced kernel & precision controls
    val enableKleidiai: Boolean = SocCapabilityDetector.detectedProfile.supportsKleidiaiByDefault,
    val halfKvCache: Boolean = false,
    val useFp16Activations: Boolean = false,
    val batchSize: Int = 512,
    val ubatchSize: Int = 512,
    val flashAttentionMode: FlashAttentionMode = FlashAttentionMode.AUTO,
    val enablePrefixCaching: Boolean = true,
    // Granular sampling
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val topP: Float = 0.92f,
    val repetitionPenalty: Float = 1.1f,
    val maxGenerateTokens: Int = 512,
    // Output, streaming & GPU word reveal sweep
    val enableThinkingMode: Boolean = false,
    val enableBufferedStreaming: Boolean = false,
    val streamingPaceTokensPerSec: Float = 18f,
    val enableSweepAnimation: Boolean = true,
    val sweepRevealStyle: SweepRevealStyle = SweepRevealStyle.SLIDING_CURTAIN,
    val sweepDurationMs: Int = 220,
    val sweepEdgeSoftness: Float = 0.24f,
    val sweepShimmerIntensity: Float = 0.65f,
    val sweepBlurRadiusDp: Float = 3.5f,
    val sweepInactiveOpacity: Float = 0.0f,
    val systemPrompt: String = "You are a concise, helpful, offline local assistant.",
    // Lorebook
    val lorebookAutoIntervalN: Int = 50,
    val lorebookTokenBudget: Int = 384,
    val lorebookRulesPrompt: String = DEFAULT_LOREBOOK_RULES,
    // Runtime & theme
    val showTelemetryStrip: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val customThemeSeedHex: String = "",
) {
    val isStreamingPaceUnthrottled: Boolean
        get() = !enableBufferedStreaming || streamingPaceTokensPerSec >= STREAM_PACE_MAX_VALUE

    val isSweepEffectivelyEnabled: Boolean
        get() = enableSweepAnimation && enableBufferedStreaming && !isStreamingPaceUnthrottled

    fun effectiveBatchSize(contextLength: Int): Int =
        batchSize.coerceIn(64, contextLength.coerceAtLeast(128))

    fun effectiveUbatchSize(contextLength: Int): Int =
        ubatchSize.coerceIn(32, effectiveBatchSize(contextLength))

    /**
     * Preserves the full requested context window (Q8_0 KV quantization / LiteRT channel filtering
     * cuts KV RAM per token natively without shrinking `n_ctx`).
     */
    fun effectiveContextLength(baseContextLength: Int): Int =
        baseContextLength.coerceAtLeast(256)
}
