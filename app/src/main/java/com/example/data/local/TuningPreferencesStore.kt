package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DEFAULT_LOREBOOK_RULES
import com.example.data.model.InferenceTuningConfig
import com.example.llm.CpuTopologyHelper
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tuningDataStore by preferencesDataStore(name = "pocketlm_tuning")

class TuningPreferencesStore(private val context: Context) {

    private object Keys {
        val CHAT_CONTEXT = intPreferencesKey("chat_context_length")
        val LOREBOOK_CONTEXT = intPreferencesKey("lorebook_context_length")
        val CPU_THREADS = intPreferencesKey("cpu_threads")
        val LITERT_AUTO_CPU_THREADS = booleanPreferencesKey("litert_auto_cpu_threads")
        val ENABLE_YNNPACK = booleanPreferencesKey("enable_ynnpack")
        val USE_MMAP = booleanPreferencesKey("use_mmap")
        val HALF_KV_CACHE = booleanPreferencesKey("half_kv_cache")
        val USE_FP16_ACTIVATIONS = booleanPreferencesKey("use_fp16_activations_v2")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_K = intPreferencesKey("top_k")
        val TOP_P = floatPreferencesKey("top_p")
        val MAX_TOKENS = intPreferencesKey("max_generate_tokens")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val LOREBOOK_INTERVAL_N = intPreferencesKey("lorebook_interval_n")
        val LOREBOOK_BUDGET = intPreferencesKey("lorebook_token_budget")
        val LOREBOOK_RULES = stringPreferencesKey("lorebook_rules_prompt")
        val UNLOAD_ON_BACKGROUND = booleanPreferencesKey("unload_on_background")
        val SHOW_TELEMETRY = booleanPreferencesKey("show_telemetry_strip")
        val ADAPTIVE_HIGH_REFRESH = booleanPreferencesKey("adaptive_high_refresh_rate")
        val THEME_PREF = stringPreferencesKey("theme_preference")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
    }

    private fun defaultThreads(): Int = CpuTopologyHelper.detectedProfile.bigCoreCount

    val configFlow: Flow<InferenceTuningConfig> = context.tuningDataStore.data.map { prefs ->
        val themePref = prefs[Keys.THEME_PREF]?.let {
            runCatching { ThemePreference.valueOf(it) }.getOrNull()
        } ?: ThemePreference.SYSTEM

        InferenceTuningConfig(
            chatContextLength = prefs[Keys.CHAT_CONTEXT] ?: 2048,
            lorebookContextLength = prefs[Keys.LOREBOOK_CONTEXT] ?: 1024,
            cpuThreads = prefs[Keys.CPU_THREADS] ?: defaultThreads(),
            litertAutoCpuThreads = prefs[Keys.LITERT_AUTO_CPU_THREADS] ?: true,
            enableYnnpack = prefs[Keys.ENABLE_YNNPACK] ?: true,
            useMmap = prefs[Keys.USE_MMAP] ?: true,
            halfKvCache = prefs[Keys.HALF_KV_CACHE] ?: false,
            useFp16Activations = prefs[Keys.USE_FP16_ACTIVATIONS] ?: false,
            temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
            topK = prefs[Keys.TOP_K] ?: 40,
            topP = prefs[Keys.TOP_P] ?: 0.92f,
            maxGenerateTokens = prefs[Keys.MAX_TOKENS] ?: 512,
            systemPrompt = prefs[Keys.SYSTEM_PROMPT]
                ?: "You are a concise, helpful, offline local assistant.",
            lorebookAutoIntervalN = prefs[Keys.LOREBOOK_INTERVAL_N] ?: 50,
            lorebookTokenBudget = prefs[Keys.LOREBOOK_BUDGET] ?: 384,
            lorebookRulesPrompt = prefs[Keys.LOREBOOK_RULES] ?: DEFAULT_LOREBOOK_RULES,
            unloadOnBackground = prefs[Keys.UNLOAD_ON_BACKGROUND] ?: true,
            showTelemetryStrip = prefs[Keys.SHOW_TELEMETRY] ?: true,
            adaptiveHighRefreshRate = prefs[Keys.ADAPTIVE_HIGH_REFRESH] ?: true,
            themePreference = themePref,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
        )
    }

    suspend fun updateConfig(transform: (InferenceTuningConfig) -> InferenceTuningConfig) {
        context.tuningDataStore.edit { prefs ->
            val current = InferenceTuningConfig(
                chatContextLength = prefs[Keys.CHAT_CONTEXT] ?: 2048,
                lorebookContextLength = prefs[Keys.LOREBOOK_CONTEXT] ?: 1024,
                cpuThreads = prefs[Keys.CPU_THREADS] ?: defaultThreads(),
                litertAutoCpuThreads = prefs[Keys.LITERT_AUTO_CPU_THREADS] ?: true,
                enableYnnpack = prefs[Keys.ENABLE_YNNPACK] ?: true,
                useMmap = prefs[Keys.USE_MMAP] ?: true,
                halfKvCache = prefs[Keys.HALF_KV_CACHE] ?: false,
                useFp16Activations = prefs[Keys.USE_FP16_ACTIVATIONS] ?: false,
                temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
                topK = prefs[Keys.TOP_K] ?: 40,
                topP = prefs[Keys.TOP_P] ?: 0.92f,
                maxGenerateTokens = prefs[Keys.MAX_TOKENS] ?: 512,
                systemPrompt = prefs[Keys.SYSTEM_PROMPT]
                    ?: "You are a concise, helpful, offline local assistant.",
                lorebookAutoIntervalN = prefs[Keys.LOREBOOK_INTERVAL_N] ?: 50,
                lorebookTokenBudget = prefs[Keys.LOREBOOK_BUDGET] ?: 384,
                lorebookRulesPrompt = prefs[Keys.LOREBOOK_RULES] ?: DEFAULT_LOREBOOK_RULES,
                unloadOnBackground = prefs[Keys.UNLOAD_ON_BACKGROUND] ?: true,
                showTelemetryStrip = prefs[Keys.SHOW_TELEMETRY] ?: true,
                adaptiveHighRefreshRate = prefs[Keys.ADAPTIVE_HIGH_REFRESH] ?: true,
                themePreference = prefs[Keys.THEME_PREF]?.let {
                    runCatching { ThemePreference.valueOf(it) }.getOrNull()
                } ?: ThemePreference.SYSTEM,
                dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            )
            val updated = transform(current)
            prefs[Keys.CHAT_CONTEXT] = updated.chatContextLength
            prefs[Keys.LOREBOOK_CONTEXT] = updated.lorebookContextLength
            prefs[Keys.CPU_THREADS] = updated.cpuThreads
            prefs[Keys.LITERT_AUTO_CPU_THREADS] = updated.litertAutoCpuThreads
            prefs[Keys.ENABLE_YNNPACK] = updated.enableYnnpack
            prefs[Keys.USE_MMAP] = updated.useMmap
            prefs[Keys.HALF_KV_CACHE] = updated.halfKvCache
            prefs[Keys.USE_FP16_ACTIVATIONS] = updated.useFp16Activations
            prefs[Keys.TEMPERATURE] = updated.temperature
            prefs[Keys.TOP_K] = updated.topK
            prefs[Keys.TOP_P] = updated.topP
            prefs[Keys.MAX_TOKENS] = updated.maxGenerateTokens
            prefs[Keys.SYSTEM_PROMPT] = updated.systemPrompt
            prefs[Keys.LOREBOOK_INTERVAL_N] = updated.lorebookAutoIntervalN
            prefs[Keys.LOREBOOK_BUDGET] = updated.lorebookTokenBudget
            prefs[Keys.LOREBOOK_RULES] = updated.lorebookRulesPrompt
            prefs[Keys.UNLOAD_ON_BACKGROUND] = updated.unloadOnBackground
            prefs[Keys.SHOW_TELEMETRY] = updated.showTelemetryStrip
            prefs[Keys.ADAPTIVE_HIGH_REFRESH] = updated.adaptiveHighRefreshRate
            prefs[Keys.THEME_PREF] = updated.themePreference.name
            prefs[Keys.DYNAMIC_COLOR] = updated.dynamicColor
        }
    }
}
