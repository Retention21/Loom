package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DEFAULT_LOREBOOK_RULES
import com.example.data.model.FlashAttentionMode
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.STREAM_PACE_MAX_VALUE
import com.example.data.model.STREAM_PACE_MIN_TPS
import com.example.data.model.SweepAnimationMode
import com.example.llm.CpuTopologyHelper
import com.example.llm.SocCapabilityDetector
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tuningDataStore by preferencesDataStore(name = "pocketlm_tuning")

class TuningPreferencesStore(private val context: Context) {

    private object Keys {
        val CHAT_CONTEXT = intPreferencesKey("chat_context_length")
        val LOREBOOK_CONTEXT = intPreferencesKey("lorebook_context_length")
        val CPU_THREADS = intPreferencesKey("cpu_threads")
        val ENABLE_KLEIDIAI = booleanPreferencesKey("enable_kleidiai_ndk")
        val HALF_KV_CACHE = booleanPreferencesKey("half_kv_cache")
        val USE_FP16_ACTIVATIONS = booleanPreferencesKey("use_fp16_activations_v2")
        val BATCH_SIZE = intPreferencesKey("batch_size")
        val UBATCH_SIZE = intPreferencesKey("ubatch_size")
        val FLASH_ATTN_MODE = stringPreferencesKey("flash_attention_mode")
        val ENABLE_PREFIX_CACHING = booleanPreferencesKey("enable_prefix_caching")
        val ENABLE_SPECULATIVE = booleanPreferencesKey("enable_speculative_decoding")
        val SPECULATIVE_DRAFT_TOKENS = intPreferencesKey("speculative_draft_tokens")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_K = intPreferencesKey("top_k")
        val TOP_P = floatPreferencesKey("top_p")
        val REPETITION_PENALTY = floatPreferencesKey("repetition_penalty")
        val MAX_TOKENS = intPreferencesKey("max_generate_tokens")
        val ENABLE_THINKING_MODE = booleanPreferencesKey("enable_thinking_mode")
        val ENABLE_BUFFERED_STREAMING = booleanPreferencesKey("enable_buffered_streaming")
        val STREAMING_PACE_TPS = floatPreferencesKey("streaming_pace_tps")
        val SWEEP_ANIMATION_MODE = stringPreferencesKey("sweep_animation_mode")
        val SWEEP_DURATION_MS = intPreferencesKey("sweep_duration_ms")
        val SWEEP_GRADIENT_SOFTNESS = floatPreferencesKey("sweep_gradient_softness")
        val SWEEP_INACTIVE_OPACITY = floatPreferencesKey("sweep_inactive_opacity")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val LOREBOOK_INTERVAL_N = intPreferencesKey("lorebook_interval_n")
        val LOREBOOK_BUDGET = intPreferencesKey("lorebook_token_budget")
        val LOREBOOK_RULES = stringPreferencesKey("lorebook_rules_prompt")
        val UNLOAD_ON_BACKGROUND = booleanPreferencesKey("unload_on_background")
        val SHOW_TELEMETRY = booleanPreferencesKey("show_telemetry_strip")
        val ADAPTIVE_HIGH_REFRESH = booleanPreferencesKey("adaptive_high_refresh_rate")
        val THEME_PREF = stringPreferencesKey("theme_preference")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val CUSTOM_THEME_HEX = stringPreferencesKey("custom_theme_seed_hex")
    }

    private fun defaultThreads(): Int = CpuTopologyHelper.detectedProfile.bigCoreCount
    private fun defaultKleidiai(): Boolean = SocCapabilityDetector.detectedProfile.supportsKleidiaiByDefault

    private fun readConfig(prefs: Preferences): InferenceTuningConfig {
        val themePref = prefs[Keys.THEME_PREF]?.let {
            runCatching { ThemePreference.valueOf(it) }.getOrNull()
        } ?: ThemePreference.SYSTEM

        val flashAttn = prefs[Keys.FLASH_ATTN_MODE]?.let {
            runCatching { FlashAttentionMode.valueOf(it) }.getOrNull()
        } ?: FlashAttentionMode.AUTO

        val sweepMode = prefs[Keys.SWEEP_ANIMATION_MODE]?.let {
            runCatching { SweepAnimationMode.valueOf(it) }.getOrNull()
        } ?: SweepAnimationMode.PERFORMANCE

        return InferenceTuningConfig(
            chatContextLength = prefs[Keys.CHAT_CONTEXT] ?: 2048,
            lorebookContextLength = prefs[Keys.LOREBOOK_CONTEXT] ?: 1024,
            cpuThreads = prefs[Keys.CPU_THREADS] ?: defaultThreads(),
            litertAutoCpuThreads = true,
            enableYnnpack = true,
            useMmap = true,
            enableKleidiai = prefs[Keys.ENABLE_KLEIDIAI] ?: defaultKleidiai(),
            halfKvCache = prefs[Keys.HALF_KV_CACHE] ?: false,
            useFp16Activations = prefs[Keys.USE_FP16_ACTIVATIONS] ?: false,
            batchSize = (prefs[Keys.BATCH_SIZE] ?: 512).coerceIn(64, 4096),
            ubatchSize = (prefs[Keys.UBATCH_SIZE] ?: 512).coerceIn(32, 4096),
            flashAttentionMode = flashAttn,
            enablePrefixCaching = prefs[Keys.ENABLE_PREFIX_CACHING] ?: true,
            enableSpeculativeDecoding = prefs[Keys.ENABLE_SPECULATIVE] ?: false,
            speculativeDraftTokens = (prefs[Keys.SPECULATIVE_DRAFT_TOKENS] ?: 4).coerceIn(2, 8),
            temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
            topK = prefs[Keys.TOP_K] ?: 40,
            topP = prefs[Keys.TOP_P] ?: 0.92f,
            repetitionPenalty = prefs[Keys.REPETITION_PENALTY] ?: 1.1f,
            maxGenerateTokens = prefs[Keys.MAX_TOKENS] ?: 512,
            enableThinkingMode = prefs[Keys.ENABLE_THINKING_MODE] ?: false,
            enableBufferedStreaming = prefs[Keys.ENABLE_BUFFERED_STREAMING] ?: false,
            streamingPaceTokensPerSec = (prefs[Keys.STREAMING_PACE_TPS] ?: 18f)
                .coerceIn(STREAM_PACE_MIN_TPS, STREAM_PACE_MAX_VALUE),
            sweepAnimationMode = sweepMode,
            sweepDurationMs = (prefs[Keys.SWEEP_DURATION_MS] ?: 240).coerceIn(80, 800),
            sweepGradientSoftness = (prefs[Keys.SWEEP_GRADIENT_SOFTNESS] ?: 0.45f).coerceIn(0.1f, 0.95f),
            sweepInactiveOpacity = (prefs[Keys.SWEEP_INACTIVE_OPACITY] ?: 0.0f).coerceIn(0f, 0.6f),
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
            customThemeSeedHex = prefs[Keys.CUSTOM_THEME_HEX] ?: "",
        )
    }

    val configFlow: Flow<InferenceTuningConfig> = context.tuningDataStore.data.map(::readConfig)

    suspend fun updateConfig(transform: (InferenceTuningConfig) -> InferenceTuningConfig) {
        context.tuningDataStore.edit { prefs ->
            val current = readConfig(prefs)
            val updated = transform(current)
            prefs[Keys.CHAT_CONTEXT] = updated.chatContextLength
            prefs[Keys.LOREBOOK_CONTEXT] = updated.lorebookContextLength
            prefs[Keys.CPU_THREADS] = updated.cpuThreads
            prefs[Keys.ENABLE_KLEIDIAI] = updated.enableKleidiai
            prefs[Keys.HALF_KV_CACHE] = updated.halfKvCache
            prefs[Keys.USE_FP16_ACTIVATIONS] = updated.useFp16Activations
            prefs[Keys.BATCH_SIZE] = updated.batchSize.coerceIn(64, 4096)
            prefs[Keys.UBATCH_SIZE] = updated.ubatchSize.coerceIn(32, 4096)
            prefs[Keys.FLASH_ATTN_MODE] = updated.flashAttentionMode.name
            prefs[Keys.ENABLE_PREFIX_CACHING] = updated.enablePrefixCaching
            prefs[Keys.ENABLE_SPECULATIVE] = updated.enableSpeculativeDecoding
            prefs[Keys.SPECULATIVE_DRAFT_TOKENS] = updated.speculativeDraftTokens.coerceIn(2, 8)
            prefs[Keys.TEMPERATURE] = updated.temperature
            prefs[Keys.TOP_K] = updated.topK
            prefs[Keys.TOP_P] = updated.topP
            prefs[Keys.REPETITION_PENALTY] = updated.repetitionPenalty
            prefs[Keys.MAX_TOKENS] = updated.maxGenerateTokens
            prefs[Keys.ENABLE_THINKING_MODE] = updated.enableThinkingMode
            prefs[Keys.ENABLE_BUFFERED_STREAMING] = updated.enableBufferedStreaming
            prefs[Keys.STREAMING_PACE_TPS] = updated.streamingPaceTokensPerSec
                .coerceIn(STREAM_PACE_MIN_TPS, STREAM_PACE_MAX_VALUE)
            prefs[Keys.SWEEP_ANIMATION_MODE] = updated.sweepAnimationMode.name
            prefs[Keys.SWEEP_DURATION_MS] = updated.sweepDurationMs.coerceIn(80, 800)
            prefs[Keys.SWEEP_GRADIENT_SOFTNESS] = updated.sweepGradientSoftness.coerceIn(0.1f, 0.95f)
            prefs[Keys.SWEEP_INACTIVE_OPACITY] = updated.sweepInactiveOpacity.coerceIn(0f, 0.6f)
            prefs[Keys.SYSTEM_PROMPT] = updated.systemPrompt
            prefs[Keys.LOREBOOK_INTERVAL_N] = updated.lorebookAutoIntervalN
            prefs[Keys.LOREBOOK_BUDGET] = updated.lorebookTokenBudget
            prefs[Keys.LOREBOOK_RULES] = updated.lorebookRulesPrompt
            prefs[Keys.UNLOAD_ON_BACKGROUND] = updated.unloadOnBackground
            prefs[Keys.SHOW_TELEMETRY] = updated.showTelemetryStrip
            prefs[Keys.ADAPTIVE_HIGH_REFRESH] = updated.adaptiveHighRefreshRate
            prefs[Keys.THEME_PREF] = updated.themePreference.name
            prefs[Keys.DYNAMIC_COLOR] = updated.dynamicColor
            prefs[Keys.CUSTOM_THEME_HEX] = updated.customThemeSeedHex
        }
    }
}
