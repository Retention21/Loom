package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.CHAT_FONT_SIZE_MAX_SP
import com.example.data.model.CHAT_FONT_SIZE_MIN_SP
import com.example.data.model.CHAT_LINE_SPACING_MAX
import com.example.data.model.CHAT_LINE_SPACING_MIN
import com.example.data.model.DEFAULT_LOREBOOK_RULES
import com.example.data.model.FlashAttentionMode
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.LINE_DISPLAY_DURATION_MAX_MS
import com.example.data.model.LINE_DISPLAY_DURATION_MIN_MS
import com.example.data.model.UI_FONT_SIZE_MAX_SP
import com.example.data.model.UI_FONT_SIZE_MIN_SP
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
        val PREFILL_THREADS = intPreferencesKey("prefill_threads")
        val ENABLE_KLEIDIAI = booleanPreferencesKey("enable_kleidiai_ndk")
        val VULKAN_GPU_LAYERS = intPreferencesKey("vulkan_gpu_layers")
        val HALF_KV_CACHE = booleanPreferencesKey("half_kv_cache")
        val USE_FP16_ACTIVATIONS = booleanPreferencesKey("use_fp16_activations_v2")
        val BATCH_SIZE = intPreferencesKey("batch_size")
        val UBATCH_SIZE = intPreferencesKey("ubatch_size")
        val FLASH_ATTN_MODE = stringPreferencesKey("flash_attention_mode")
        val ENABLE_PREFIX_CACHING = booleanPreferencesKey("enable_prefix_caching")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_K = intPreferencesKey("top_k")
        val TOP_P = floatPreferencesKey("top_p")
        val REPETITION_PENALTY = floatPreferencesKey("repetition_penalty")
        val MAX_TOKENS = intPreferencesKey("max_generate_tokens")
        val ENABLE_THINKING_MODE = booleanPreferencesKey("enable_thinking_mode")
        val LINE_DISPLAY_DURATION_MS = intPreferencesKey("line_display_duration_ms")
        val ENABLE_SWEEP_ANIMATION = booleanPreferencesKey("enable_sweep_animation")
        val SWEEP_INACTIVE_OPACITY = floatPreferencesKey("sweep_inactive_opacity")
        val CHAT_FONT_SIZE_SP = floatPreferencesKey("chat_font_size_sp")
        val CHAT_LINE_SPACING_MULTIPLIER = floatPreferencesKey("chat_line_spacing_multiplier")
        val UI_FONT_SIZE_SP = floatPreferencesKey("ui_font_size_sp")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val LOREBOOK_INTERVAL_N = intPreferencesKey("lorebook_interval_n")
        val LOREBOOK_BUDGET = intPreferencesKey("lorebook_token_budget")
        val LOREBOOK_RULES = stringPreferencesKey("lorebook_rules_prompt")
        val SHOW_TELEMETRY = booleanPreferencesKey("show_telemetry_strip")
        val THEME_PREF = stringPreferencesKey("theme_preference")
        val CUSTOM_THEME_HEX = stringPreferencesKey("custom_theme_seed_hex")
    }

    private fun defaultThreads(): Int = CpuTopologyHelper.detectedProfile.bigCoreCount
    private fun defaultPrefillThreads(): Int = CpuTopologyHelper.detectedProfile.prefillThreadCount
    private fun defaultVulkanLayers(): Int = SocCapabilityDetector.detectedProfile.recommendedVulkanLayers
    private fun defaultUbatch(): Int = SocCapabilityDetector.detectedProfile.recommendedUbatchSize
    private fun defaultKleidiai(): Boolean = SocCapabilityDetector.detectedProfile.supportsKleidiaiByDefault

    private fun readConfig(prefs: Preferences): InferenceTuningConfig {
        val themePref = prefs[Keys.THEME_PREF]?.let {
            runCatching { ThemePreference.valueOf(it) }.getOrNull()
        } ?: ThemePreference.SYSTEM

        val flashAttn = prefs[Keys.FLASH_ATTN_MODE]?.let {
            runCatching { FlashAttentionMode.valueOf(it) }.getOrNull()
        } ?: FlashAttentionMode.AUTO

        return InferenceTuningConfig(
            chatContextLength = prefs[Keys.CHAT_CONTEXT] ?: 2048,
            lorebookContextLength = prefs[Keys.LOREBOOK_CONTEXT] ?: 1024,
            cpuThreads = prefs[Keys.CPU_THREADS] ?: defaultThreads(),
            prefillThreads = (prefs[Keys.PREFILL_THREADS] ?: defaultPrefillThreads()).coerceIn(1, 12),
            useMmap = true,
            enableKleidiai = prefs[Keys.ENABLE_KLEIDIAI] ?: defaultKleidiai(),
            vulkanGpuLayers = (prefs[Keys.VULKAN_GPU_LAYERS] ?: defaultVulkanLayers()).coerceIn(1, 999),
            halfKvCache = prefs[Keys.HALF_KV_CACHE] ?: false,
            useFp16Activations = prefs[Keys.USE_FP16_ACTIVATIONS] ?: false,
            batchSize = (prefs[Keys.BATCH_SIZE] ?: 512).coerceIn(64, 4096),
            ubatchSize = (prefs[Keys.UBATCH_SIZE] ?: defaultUbatch()).coerceIn(32, 4096),
            flashAttentionMode = flashAttn,
            enablePrefixCaching = prefs[Keys.ENABLE_PREFIX_CACHING] ?: true,
            temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
            topK = prefs[Keys.TOP_K] ?: 40,
            topP = prefs[Keys.TOP_P] ?: 0.92f,
            repetitionPenalty = prefs[Keys.REPETITION_PENALTY] ?: 1.1f,
            maxGenerateTokens = prefs[Keys.MAX_TOKENS] ?: 512,
            enableThinkingMode = prefs[Keys.ENABLE_THINKING_MODE] ?: false,
            lineDisplayDurationMs = (prefs[Keys.LINE_DISPLAY_DURATION_MS] ?: 700)
                .coerceIn(LINE_DISPLAY_DURATION_MIN_MS, LINE_DISPLAY_DURATION_MAX_MS),
            enableSweepAnimation = prefs[Keys.ENABLE_SWEEP_ANIMATION] ?: true,
            sweepInactiveOpacity = (prefs[Keys.SWEEP_INACTIVE_OPACITY] ?: 0.0f).coerceIn(0f, 0.6f),
            chatFontSizeSp = (prefs[Keys.CHAT_FONT_SIZE_SP] ?: 16f)
                .coerceIn(CHAT_FONT_SIZE_MIN_SP, CHAT_FONT_SIZE_MAX_SP),
            chatLineSpacingMultiplier = (prefs[Keys.CHAT_LINE_SPACING_MULTIPLIER] ?: 1.5f)
                .coerceIn(CHAT_LINE_SPACING_MIN, CHAT_LINE_SPACING_MAX),
            uiFontSizeSp = (prefs[Keys.UI_FONT_SIZE_SP] ?: 14f)
                .coerceIn(UI_FONT_SIZE_MIN_SP, UI_FONT_SIZE_MAX_SP),
            systemPrompt = prefs[Keys.SYSTEM_PROMPT]
                ?: "You are a concise, helpful, offline local assistant.",
            lorebookAutoIntervalN = prefs[Keys.LOREBOOK_INTERVAL_N] ?: 50,
            lorebookTokenBudget = prefs[Keys.LOREBOOK_BUDGET] ?: 384,
            lorebookRulesPrompt = prefs[Keys.LOREBOOK_RULES] ?: DEFAULT_LOREBOOK_RULES,
            showTelemetryStrip = prefs[Keys.SHOW_TELEMETRY] ?: true,
            themePreference = themePref,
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
            prefs[Keys.PREFILL_THREADS] = updated.prefillThreads.coerceIn(1, 12)
            prefs[Keys.ENABLE_KLEIDIAI] = updated.enableKleidiai
            prefs[Keys.VULKAN_GPU_LAYERS] = updated.vulkanGpuLayers.coerceIn(1, 999)
            prefs[Keys.HALF_KV_CACHE] = updated.halfKvCache
            prefs[Keys.USE_FP16_ACTIVATIONS] = updated.useFp16Activations
            prefs[Keys.BATCH_SIZE] = updated.batchSize.coerceIn(64, 4096)
            prefs[Keys.UBATCH_SIZE] = updated.ubatchSize.coerceIn(32, 4096)
            prefs[Keys.FLASH_ATTN_MODE] = updated.flashAttentionMode.name
            prefs[Keys.ENABLE_PREFIX_CACHING] = updated.enablePrefixCaching
            prefs[Keys.TEMPERATURE] = updated.temperature
            prefs[Keys.TOP_K] = updated.topK
            prefs[Keys.TOP_P] = updated.topP
            prefs[Keys.REPETITION_PENALTY] = updated.repetitionPenalty
            prefs[Keys.MAX_TOKENS] = updated.maxGenerateTokens
            prefs[Keys.ENABLE_THINKING_MODE] = updated.enableThinkingMode
            prefs[Keys.LINE_DISPLAY_DURATION_MS] = updated.lineDisplayDurationMs
                .coerceIn(LINE_DISPLAY_DURATION_MIN_MS, LINE_DISPLAY_DURATION_MAX_MS)
            prefs[Keys.ENABLE_SWEEP_ANIMATION] = updated.enableSweepAnimation
            prefs[Keys.SWEEP_INACTIVE_OPACITY] = updated.sweepInactiveOpacity.coerceIn(0f, 0.6f)
            prefs[Keys.CHAT_FONT_SIZE_SP] = updated.chatFontSizeSp
                .coerceIn(CHAT_FONT_SIZE_MIN_SP, CHAT_FONT_SIZE_MAX_SP)
            prefs[Keys.CHAT_LINE_SPACING_MULTIPLIER] = updated.chatLineSpacingMultiplier
                .coerceIn(CHAT_LINE_SPACING_MIN, CHAT_LINE_SPACING_MAX)
            prefs[Keys.UI_FONT_SIZE_SP] = updated.uiFontSizeSp
                .coerceIn(UI_FONT_SIZE_MIN_SP, UI_FONT_SIZE_MAX_SP)
            prefs[Keys.SYSTEM_PROMPT] = updated.systemPrompt
            prefs[Keys.LOREBOOK_INTERVAL_N] = updated.lorebookAutoIntervalN
            prefs[Keys.LOREBOOK_BUDGET] = updated.lorebookTokenBudget
            prefs[Keys.LOREBOOK_RULES] = updated.lorebookRulesPrompt
            prefs[Keys.SHOW_TELEMETRY] = updated.showTelemetryStrip
            prefs[Keys.THEME_PREF] = updated.themePreference.name
            prefs[Keys.CUSTOM_THEME_HEX] = updated.customThemeSeedHex
        }
    }
}
