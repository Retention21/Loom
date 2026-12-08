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

const val LINE_DISPLAY_DURATION_MIN_MS: Int = 0
const val LINE_DISPLAY_DURATION_MAX_MS: Int = 5000
const val CURTAIN_FIXED_EDGE_SOFTNESS: Float = 0.42f
const val CHAT_FONT_SIZE_MIN_SP: Float = 13f
const val CHAT_FONT_SIZE_MAX_SP: Float = 22f
const val CHAT_LINE_SPACING_MIN: Float = 1.1f
const val CHAT_LINE_SPACING_MAX: Float = 2.0f
const val UI_FONT_SIZE_MIN_SP: Float = 12f
const val UI_FONT_SIZE_MAX_SP: Float = 18f

data class InferenceTuningConfig(
    val chatContextLength: Int = 2048,
    val lorebookContextLength: Int = 1024,
    val cpuThreads: Int = CpuTopologyHelper.detectedProfile.bigCoreCount,
    val prefillThreads: Int = CpuTopologyHelper.detectedProfile.prefillThreadCount,
    val useMmap: Boolean = true,
    // Advanced kernel & precision controls
    val enableKleidiai: Boolean = SocCapabilityDetector.detectedProfile.supportsKleidiaiByDefault,
    val vulkanGpuLayers: Int = SocCapabilityDetector.detectedProfile.recommendedVulkanLayers,
    val halfKvCache: Boolean = false,
    val useFp16Activations: Boolean = false,
    val batchSize: Int = 512,
    val ubatchSize: Int = SocCapabilityDetector.detectedProfile.recommendedUbatchSize,
    val flashAttentionMode: FlashAttentionMode = FlashAttentionMode.AUTO,
    val enablePrefixCaching: Boolean = true,
    // Granular sampling
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val topP: Float = 0.92f,
    val repetitionPenalty: Float = 1.1f,
    val maxGenerateTokens: Int = 512,
    // Output, line-duration pacing & GPU sliding curtain sweep
    val enableThinkingMode: Boolean = false,
    val lineDisplayDurationMs: Int = 700,
    val enableSweepAnimation: Boolean = true,
    val sweepInactiveOpacity: Float = 0.0f,
    val systemPrompt: String = "You are a concise, helpful, offline local assistant.",
    // Chat font size & spacing
    val chatFontSizeSp: Float = 16f,
    val chatLineSpacingMultiplier: Float = 1.5f,
    // App UI font size (whole application except chat)
    val uiFontSizeSp: Float = 14f,
    // Lorebook
    val lorebookAutoIntervalN: Int = 50,
    val lorebookTokenBudget: Int = 384,
    val lorebookRulesPrompt: String = DEFAULT_LOREBOOK_RULES,
    // Runtime & theme
    val showTelemetryStrip: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val customThemeSeedHex: String = "",
) {
    val isLinePacingUnthrottled: Boolean
        get() = lineDisplayDurationMs <= 0

    val isSweepEffectivelyEnabled: Boolean
        get() = enableSweepAnimation && !isLinePacingUnthrottled

    val derivedWordSweepDurationMs: Int
        get() = if (lineDisplayDurationMs <= 0) {
            0
        } else {
            (lineDisplayDurationMs / 4).coerceIn(90, 650)
        }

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

    /**
     * Tunes Loom explicitly for Dimensity 7200 Pro (MT6886: 2x Cortex-A715 + 6x A510, Mali-G610 MC4)
     * paired with 8 GB unified LPDDR4X (~4-5 GB free RAM under multitasking pressure).
     */
    fun withDimensity7200ProPreset(): InferenceTuningConfig = copy(
        cpuThreads = 2,
        prefillThreads = 4,
        vulkanGpuLayers = 16,
        batchSize = 512,
        ubatchSize = 256,
        halfKvCache = true,
        flashAttentionMode = FlashAttentionMode.AUTO,
        enableKleidiai = true,
        enablePrefixCaching = true,
    )
}
