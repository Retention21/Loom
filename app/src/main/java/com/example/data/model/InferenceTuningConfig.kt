package com.example.data.model

import com.example.llm.CpuTopologyHelper
import com.example.ui.theme.ThemePreference

const val DEFAULT_LOREBOOK_RULES: String =
    "Extract durable facts from the dialogue. Follow strictly:\n" +
        "1. Output 0-4 lines only: UPSERT | <Title> | <kw1, kw2> | <Fact <= 22 words>\n" +
        "2. Update existing titles if changed; ignore greetings and small talk.\n" +
        "3. Never invent unstated details.\n" +
        "4. If nothing durable changed, output: NONE"

data class InferenceTuningConfig(
    val chatContextLength: Int = 2048,
    val lorebookContextLength: Int = 1024,
    val cpuThreads: Int = CpuTopologyHelper.detectedProfile.bigCoreCount,
    val litertAutoCpuThreads: Boolean = true,
    val enableYnnpack: Boolean = true,
    val useMmap: Boolean = true,
    val halfKvCache: Boolean = false,
    val useFp16Activations: Boolean = false,
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val topP: Float = 0.92f,
    val maxGenerateTokens: Int = 512,
    val systemPrompt: String = "You are a concise, helpful, offline local assistant.",
    val lorebookAutoIntervalN: Int = 50,
    val lorebookTokenBudget: Int = 384,
    val lorebookRulesPrompt: String = DEFAULT_LOREBOOK_RULES,
    val unloadOnBackground: Boolean = true,
    val showTelemetryStrip: Boolean = true,
    val adaptiveHighRefreshRate: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val dynamicColor: Boolean = true,
) {
    fun effectiveContextLength(baseContextLength: Int): Int {
        return if (halfKvCache) {
            (baseContextLength / 2).coerceAtLeast(512)
        } else {
            baseContextLength
        }
    }
}
