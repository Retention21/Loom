package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ImportedModelEntity
import com.example.data.model.FlashAttentionMode
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole
import com.example.data.model.STREAM_PACE_MAX_VALUE
import com.example.data.model.STREAM_PACE_MIN_TPS
import com.example.data.model.SweepRevealStyle
import com.example.llm.ActiveModelState
import com.example.llm.ContextRamPredictor
import com.example.llm.CpuTopologyHelper
import com.example.llm.LoomKleidiaiBridge
import com.example.llm.RamRiskLevel
import com.example.llm.SocCapabilityDetector
import com.example.llm.TelemetryHelper
import com.example.ui.theme.LoomTheme
import com.example.ui.theme.RamHeavyRed
import com.example.ui.theme.RamLightGreen
import com.example.ui.theme.RamMidOrange
import com.example.ui.theme.ThemePreference
import java.util.Locale
import kotlin.math.roundToInt

private data class TuningInfoDialogData(
    val title: String,
    val body: String,
)

@Composable
fun ModelAndTuningSheet(
    models: List<ImportedModelEntity>,
    modelState: ActiveModelState,
    tuning: InferenceTuningConfig,
    isImporting: Boolean,
    importProgress: Float,
    importFileName: String,
    shaderCacheSizeBytes: Long,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    onImportModel: (ModelRole) -> Unit,
    onConfigurePreLoad: (ImportedModelEntity, InferenceEngineType, HardwareBackend) -> Unit,
    onAssignRole: (ImportedModelEntity, ModelRole) -> Unit,
    onLoadChatModel: (ImportedModelEntity) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (ImportedModelEntity) -> Unit,
    onUpdateTuning: ((InferenceTuningConfig) -> InferenceTuningConfig) -> Unit,
    onReloadActiveModel: () -> Unit,
    onClearShaderCache: () -> Unit,
    onRefreshShaderCache: () -> Unit,
    onOpenBenchmark: () -> Unit = {},
    onOpenTechnicalLogs: () -> Unit = {},
) {
    var selectedTab by remember { mutableIntStateOf(initialTab) }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 1 || selectedTab == 2) {
            onRefreshShaderCache()
        }
    }

    LoomModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            LoomSegmentedRow(
                items = listOf("Models & Engine", "Tuning & Sampling", "Advanced"),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
                testTags = listOf("tab_models", "tab_tuning", "tab_advanced"),
            )

            Spacer(modifier = Modifier.height(16.dp))

            val activeChatModel = modelState.loadedModel
                ?: models.firstOrNull { it.role == ModelRole.CHAT && it.isActiveForRole }

            when (selectedTab) {
                0 -> ModelsTabContent(
                    models = models,
                    modelState = modelState,
                    tuning = tuning,
                    isImporting = isImporting,
                    importProgress = importProgress,
                    importFileName = importFileName,
                    onImportModel = onImportModel,
                    onConfigurePreLoad = onConfigurePreLoad,
                    onAssignRole = onAssignRole,
                    onLoadChatModel = onLoadChatModel,
                    onUnloadModel = onUnloadModel,
                    onDeleteModel = onDeleteModel,
                )
                1 -> TuningTabContent(
                    tuning = tuning,
                    activeChatModelBytes = activeChatModel?.fileSizeBytes,
                    onUpdateTuning = onUpdateTuning,
                )
                else -> AdvancedTabContent(
                    tuning = tuning,
                    modelState = modelState,
                    shaderCacheSizeBytes = shaderCacheSizeBytes,
                    onUpdateTuning = onUpdateTuning,
                    onReloadActiveModel = onReloadActiveModel,
                    onClearShaderCache = onClearShaderCache,
                    onOpenBenchmark = onOpenBenchmark,
                    onOpenTechnicalLogs = onOpenTechnicalLogs,
                )
            }
        }
    }
}

@Composable
private fun ModelsTabContent(
    models: List<ImportedModelEntity>,
    modelState: ActiveModelState,
    tuning: InferenceTuningConfig,
    isImporting: Boolean,
    importProgress: Float,
    importFileName: String,
    onImportModel: (ModelRole) -> Unit,
    onConfigurePreLoad: (ImportedModelEntity, InferenceEngineType, HardwareBackend) -> Unit,
    onAssignRole: (ImportedModelEntity, ModelRole) -> Unit,
    onLoadChatModel: (ImportedModelEntity) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (ImportedModelEntity) -> Unit,
) {
    val isKleidiaiEnabled = tuning.enableKleidiai

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            LoomButton(
                onClick = { onImportModel(ModelRole.CHAT) },
                enabled = !isImporting,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1.1f)
                    .testTag("import_chat_model_button"),
            ) {
                LoomIcon(LoomIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                LoomText("Chat", style = LoomTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LoomOutlinedButton(
                onClick = { onImportModel(ModelRole.LOREBOOK) },
                enabled = !isImporting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("import_lore_model_button"),
            ) {
                LoomIcon(LoomIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = LoomTheme.colors.primary)
                Spacer(modifier = Modifier.width(4.dp))
                LoomText("Lore", style = LoomTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (isImporting) {
            LoomSurface(
                shape = RoundedCornerShape(14.dp),
                color = LoomTheme.colors.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    LoomText(
                        text = "Staging $importFileName (${(importProgress * 100).roundToInt()}%)",
                        style = LoomTheme.typography.labelMedium,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LoomLinearProgressIndicator(
                        progress = importProgress,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (models.isEmpty()) {
            LoomSurface(
                shape = RoundedCornerShape(16.dp),
                color = LoomTheme.colors.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp),
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = LoomTheme.colors.primary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LoomText("No models imported yet", style = LoomTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    LoomText(
                        text = "Import a quantized .litertlm or .gguf file.",
                        style = LoomTheme.typography.bodySmall,
                        color = LoomTheme.colors.onSurfaceVariant,
                    )
                }
            }
        } else {
            models.forEach { model ->
                val isCurrentlyLoaded = modelState.loadedModel?.id == model.id
                ModelConfigCard(
                    model = model,
                    isLoaded = isCurrentlyLoaded,
                    isBusyLoading = modelState.isLoading,
                    isKleidiaiEnabled = isKleidiaiEnabled,
                    onConfigurePreLoad = { eng, backend ->
                        onConfigurePreLoad(model, eng, backend)
                    },
                    onAssignRole = { role -> onAssignRole(model, role) },
                    onLoad = { onLoadChatModel(model) },
                    onUnload = onUnloadModel,
                    onDelete = { onDeleteModel(model) },
                )
            }
        }
    }
}

@Composable
private fun ModelConfigCard(
    model: ImportedModelEntity,
    isLoaded: Boolean,
    isBusyLoading: Boolean,
    isKleidiaiEnabled: Boolean,
    onConfigurePreLoad: (InferenceEngineType, HardwareBackend) -> Unit,
    onAssignRole: (ModelRole) -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDelete: () -> Unit,
) {
    LoomSurface(
        shape = RoundedCornerShape(18.dp),
        color = if (isLoaded) {
            LoomTheme.colors.primaryContainer.copy(alpha = 0.35f)
        } else {
            LoomTheme.colors.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    LoomText(
                        text = model.displayName,
                        style = LoomTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LoomText(
                        text = "${model.format.label} · ${TelemetryHelper.formatBytes(model.fileSizeBytes)}",
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.onSurfaceVariant,
                    )
                }
                LoomIconButton(onClick = onDelete) {
                    LoomIcon(
                        imageVector = LoomIcons.Delete,
                        contentDescription = "Remove ${model.displayName}",
                        tint = LoomTheme.colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                ModelRole.entries.forEach { role ->
                    LoomFilterChip(
                        selected = model.role == role && model.isActiveForRole,
                        onClick = { onAssignRole(role) },
                        label = {
                            LoomText(
                                text = role.displayName,
                                style = LoomTheme.typography.labelMedium,
                            )
                        },
                        modifier = Modifier.testTag("role_chip_${model.id}_${role.name.lowercase()}"),
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LoomFilterChip(
                    selected = model.preferredEngine == InferenceEngineType.LITERT_LM,
                    enabled = model.format == ModelFormat.LITERT_LM,
                    onClick = {
                        onConfigurePreLoad(InferenceEngineType.LITERT_LM, HardwareBackend.GPU)
                    },
                    label = { LoomText("LiteRT-LM", style = LoomTheme.typography.labelMedium) },
                )
                LoomFilterChip(
                    selected = model.preferredEngine == InferenceEngineType.LLAMA_CPP,
                    enabled = model.format == ModelFormat.GGUF,
                    onClick = {
                        onConfigurePreLoad(InferenceEngineType.LLAMA_CPP, HardwareBackend.CPU)
                    },
                    label = {
                        LoomText(
                            text = if (isKleidiaiEnabled) "llama.cpp (KleidiAI)" else "llama.cpp",
                            style = LoomTheme.typography.labelMedium,
                        )
                    },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LoomFilterChip(
                    selected = model.preferredEngine == InferenceEngineType.LITERT_LM || model.preferredBackend == HardwareBackend.GPU,
                    enabled = model.preferredEngine == InferenceEngineType.LITERT_LM,
                    onClick = {
                        onConfigurePreLoad(InferenceEngineType.LITERT_LM, HardwareBackend.GPU)
                    },
                    leadingIcon = {
                        LoomIcon(LoomIcons.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { LoomText("GPU (OpenCL)", style = LoomTheme.typography.labelMedium) },
                )
                LoomFilterChip(
                    selected = model.preferredEngine == InferenceEngineType.LLAMA_CPP && model.preferredBackend == HardwareBackend.CPU,
                    enabled = model.preferredEngine == InferenceEngineType.LLAMA_CPP,
                    onClick = {
                        onConfigurePreLoad(InferenceEngineType.LLAMA_CPP, HardwareBackend.CPU)
                    },
                    label = {
                        val cpuLabel = when {
                            model.preferredEngine == InferenceEngineType.LITERT_LM -> "CPU (GGUF only)"
                            isKleidiaiEnabled -> "CPU (KleidiAI)"
                            else -> "CPU (NEON)"
                        }
                        LoomText(cpuLabel, style = LoomTheme.typography.labelMedium)
                    },
                )
            }

            if (model.role == ModelRole.CHAT) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isLoaded) {
                        LoomOutlinedButton(
                            onClick = onUnload,
                            modifier = Modifier.testTag("unload_model_button"),
                        ) {
                            LoomIcon(
                                imageVector = LoomIcons.PowerSettingsNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = LoomTheme.colors.primary,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            LoomText("Unload RAM", style = LoomTheme.typography.labelLarge)
                        }
                    } else {
                        LoomButton(
                            onClick = onLoad,
                            enabled = !isBusyLoading,
                            modifier = Modifier.testTag("load_model_button"),
                        ) {
                            LoomIcon(
                                imageVector = LoomIcons.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            LoomText("Load Model", style = LoomTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TuningTabContent(
    tuning: InferenceTuningConfig,
    activeChatModelBytes: Long?,
    onUpdateTuning: ((InferenceTuningConfig) -> InferenceTuningConfig) -> Unit,
) {
    val context = LocalContext.current
    var systemPromptDraft by remember(tuning.systemPrompt) { mutableStateOf(tuning.systemPrompt) }
    var infoDialog by remember { mutableStateOf<TuningInfoDialogData?>(null) }

    val (totalRamMb, availRamMb) = remember { ContextRamPredictor.queryDeviceTotalRamMb(context) }

    val selectedEstimate = remember(
        tuning.chatContextLength,
        tuning.halfKvCache,
        activeChatModelBytes,
        totalRamMb,
        availRamMb,
    ) {
        ContextRamPredictor.predict(
            requestedContext = tuning.chatContextLength,
            halfKvCache = tuning.halfKvCache,
            activeModelSizeBytes = activeChatModelBytes,
            totalDeviceRamMb = totalRamMb,
            availableDeviceRamMb = availRamMb,
        )
    }

    val riskColor = when (selectedEstimate.riskLevel) {
        RamRiskLevel.LIGHT -> RamLightGreen
        RamRiskLevel.MID -> RamMidOrange
        RamRiskLevel.HEAVY -> RamHeavyRed
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeaderWithInfo(
            title = "Context & Memory",
            infoTitle = "Context Size & RAM Prediction",
            infoBody = selectedEstimate.justification,
            onShowInfo = { title, body -> infoDialog = TuningInfoDialogData(title, body) },
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LoomText(
                    text = "Chat Context: ${tuning.chatContextLength} tokens",
                    style = LoomTheme.typography.labelLarge,
                )
                LoomSurface(
                    shape = RoundedCornerShape(10.dp),
                    color = riskColor.copy(alpha = 0.16f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(riskColor)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        LoomText(
                            text = "~${selectedEstimate.totalPredictedMb} MB",
                            style = LoomTheme.typography.labelSmall,
                            color = riskColor,
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                ContextRamPredictor.SUPPORTED_CONTEXT_LENGTHS.forEach { ctx ->
                    val est = ContextRamPredictor.predict(
                        requestedContext = ctx,
                        halfKvCache = tuning.halfKvCache,
                        activeModelSizeBytes = activeChatModelBytes,
                        totalDeviceRamMb = totalRamMb,
                        availableDeviceRamMb = availRamMb,
                    )
                    val chipRiskColor = when (est.riskLevel) {
                        RamRiskLevel.LIGHT -> RamLightGreen
                        RamRiskLevel.MID -> RamMidOrange
                        RamRiskLevel.HEAVY -> RamHeavyRed
                    }
                    val selected = tuning.chatContextLength == ctx
                    LoomFilterChip(
                        selected = selected,
                        onClick = { onUpdateTuning { it.copy(chatContextLength = ctx) } },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(chipRiskColor)
                            )
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) chipRiskColor else chipRiskColor.copy(alpha = 0.45f),
                        ),
                        selectedContainerColor = chipRiskColor.copy(alpha = 0.16f),
                        selectedContentColor = LoomTheme.colors.onSurface,
                        label = {
                            LoomText(
                                text = if (ctx >= 1024 && ctx % 1024 == 0) "${ctx / 1024}K" else "$ctx",
                                style = LoomTheme.typography.labelMedium,
                            )
                        },
                        modifier = Modifier.testTag("ctx_chip_$ctx"),
                    )
                }
            }
        }

        CompactSwitchRow(
            title = "Half KV Cache",
            valueLabel = if (tuning.halfKvCache) "Q8_0 (50%)" else "FP16",
            checked = tuning.halfKvCache,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(halfKvCache = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Half KV Cache",
                    body = "Halves KV-cache RAM per token while keeping your full chosen context window (uses Q8_0 quantized K/V cache on KleidiAI GGUF models, and 50% channel-filtered KV budget on LiteRT-LM).",
                )
            },
            modifier = Modifier.testTag("half_kv_cache_switch"),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            LoomText(
                text = "Lorebook Context: ${tuning.effectiveContextLength(tuning.lorebookContextLength)}",
                style = LoomTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(512, 1024, 2048).forEach { ctx ->
                    LoomFilterChip(
                        selected = tuning.lorebookContextLength == ctx,
                        onClick = { onUpdateTuning { it.copy(lorebookContextLength = ctx) } },
                        label = { LoomText("$ctx", style = LoomTheme.typography.labelMedium) },
                    )
                }
            }
        }

        LoomHorizontalDivider()

        SectionHeaderWithInfo(
            title = "Sampling Controls",
            infoTitle = "Sampling Parameters",
            infoBody = "Temperature controls randomness. Top-P (nucleus) and Top-K cap candidate tokens. Repetition Penalty (>1.0) discourages repeated loops.",
            onShowInfo = { title, body -> infoDialog = TuningInfoDialogData(title, body) },
        )

        LabeledSliderRow(
            label = "Temperature",
            valueText = String.format("%.2f", tuning.temperature),
            value = tuning.temperature,
            onValueChange = { v -> onUpdateTuning { it.copy(temperature = v) } },
            valueRange = 0f..1.4f,
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Temperature",
                    body = "0.0 produces deterministic greedy replies; 0.6-0.8 balances coherence and creativity; >1.0 increases surprise.",
                )
            },
        )

        LabeledSliderRow(
            label = "Top-P",
            valueText = String.format("%.2f", tuning.topP),
            value = tuning.topP,
            onValueChange = { v -> onUpdateTuning { it.copy(topP = v) } },
            valueRange = 0.1f..1.0f,
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Top-P (Nucleus)",
                    body = "Considers only the smallest set of tokens whose cumulative probability exceeds Top-P.",
                )
            },
        )

        LabeledSliderRow(
            label = "Top-K",
            valueText = "${tuning.topK}",
            value = tuning.topK.toFloat(),
            onValueChange = { v -> onUpdateTuning { it.copy(topK = v.roundToInt().coerceIn(1, 100)) } },
            valueRange = 1f..100f,
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Top-K",
                    body = "Limits sampling to the top K highest-scoring vocabulary tokens at each step.",
                )
            },
            sliderTag = "top_k_slider",
        )

        LabeledSliderRow(
            label = "Repetition Penalty",
            valueText = String.format("%.2f", tuning.repetitionPenalty),
            value = tuning.repetitionPenalty,
            onValueChange = { v -> onUpdateTuning { it.copy(repetitionPenalty = v) } },
            valueRange = 1.0f..1.5f,
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Repetition Penalty",
                    body = "Penalizes recently generated tokens across a 64-token window to prevent phrasing loops in llama.cpp models.",
                )
            },
            sliderTag = "repetition_penalty_slider",
        )

        LabeledSliderRow(
            label = "Max Output Tokens",
            valueText = "${tuning.maxGenerateTokens}",
            value = tuning.maxGenerateTokens.toFloat(),
            onValueChange = { v ->
                val snapped = ((v / 64f).roundToInt() * 64).coerceIn(128, 4096)
                onUpdateTuning { it.copy(maxGenerateTokens = snapped) }
            },
            valueRange = 128f..4096f,
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Max Output Tokens",
                    body = "Maximum tokens the model may emit in a single turn before stopping cleanly.",
                )
            },
            sliderTag = "max_tokens_slider",
        )

        LoomOutlinedTextField(
            value = systemPromptDraft,
            onValueChange = {
                systemPromptDraft = it
                onUpdateTuning { cfg -> cfg.copy(systemPrompt = it) }
            },
            label = "System Prompt",
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )

        LoomHorizontalDivider()

        CompactSwitchRow(
            title = "Thinking Mode",
            valueLabel = if (tuning.enableThinkingMode) "On" else "Direct",
            checked = tuning.enableThinkingMode,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(enableThinkingMode = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Thinking Mode",
                    body = "When Off, Loom sets Jinja enable_thinking=false (native llama.cpp) and adds /no_think so reasoning models do not waste tokens on chain-of-thought. When On, <think> chains appear inside a collapsible Thought Process card.",
                )
            },
            modifier = Modifier.testTag("thinking_mode_switch"),
        )

        CompactSwitchRow(
            title = "Buffered Stream Pace",
            valueLabel = if (!tuning.enableBufferedStreaming || tuning.streamingPaceTokensPerSec >= STREAM_PACE_MAX_VALUE) {
                "Live tok/s"
            } else {
                "${tuning.streamingPaceTokensPerSec.roundToInt()} tok/s"
            },
            checked = tuning.enableBufferedStreaming,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(enableBufferedStreaming = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Buffered Variable-Speed Streaming",
                    body = "Incoming decoded tokens are queued in a memory buffer at full hardware speed without slowing inference or telemetry, then revealed smoothly at your chosen pace (1 to Max).",
                )
            },
            modifier = Modifier.testTag("buffered_streaming_switch"),
        )

        if (tuning.enableBufferedStreaming) {
            val isMax = tuning.streamingPaceTokensPerSec >= STREAM_PACE_MAX_VALUE
            LabeledSliderRow(
                label = "Display Pace",
                valueText = if (isMax) "Max" else "${tuning.streamingPaceTokensPerSec.roundToInt()} tok/s",
                value = tuning.streamingPaceTokensPerSec.coerceIn(STREAM_PACE_MIN_TPS, STREAM_PACE_MAX_VALUE),
                onValueChange = { v ->
                    val snapped = v.roundToInt().toFloat().coerceIn(STREAM_PACE_MIN_TPS, STREAM_PACE_MAX_VALUE)
                    onUpdateTuning { it.copy(streamingPaceTokensPerSec = snapped) }
                },
                valueRange = STREAM_PACE_MIN_TPS..STREAM_PACE_MAX_VALUE,
                onShowInfo = null,
                sliderTag = "stream_pace_slider",
            )
        }

        val paceAllowsSweep = tuning.enableBufferedStreaming && !tuning.isStreamingPaceUnthrottled
        CompactSwitchRow(
            title = "Word Reveal Sweep (GPU)",
            valueLabel = if (!paceAllowsSweep) {
                "Requires Pace"
            } else if (tuning.enableSweepAnimation) {
                tuning.sweepRevealStyle.label
            } else {
                "Off"
            },
            checked = tuning.enableSweepAnimation && paceAllowsSweep,
            enabled = paceAllowsSweep,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(enableSweepAnimation = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Left-to-Right Word Reveal Sweep",
                    body = "Requires Buffered Stream Pace (1–60 tok/s). Uses GPU-composited horizontal alpha masks (Sliding Curtain), directional glyph highlights (Shimmer), or API 31+ GPU Blur so incoming words glide smoothly with zero decode overhead.",
                )
            },
            modifier = Modifier.testTag("sweep_animation_switch"),
        )

        if (!paceAllowsSweep) {
            LoomText(
                text = "Turn on Buffered Stream Pace (below Max) to activate GPU word sweep.",
                style = LoomTheme.typography.bodySmall,
                color = LoomTheme.colors.onSurfaceVariant,
            )
        } else if (tuning.enableSweepAnimation) {
            LoomSegmentedRow(
                items = SweepRevealStyle.entries.map { it.label },
                selectedIndex = SweepRevealStyle.entries.indexOf(tuning.sweepRevealStyle).coerceAtLeast(0),
                onSelect = { idx ->
                    val chosen = SweepRevealStyle.entries[idx]
                    onUpdateTuning { it.copy(sweepRevealStyle = chosen) }
                },
                testTags = SweepRevealStyle.entries.map { "sweep_style_${it.name.lowercase()}" },
            )

            SweepLivePreviewCard(tuning = tuning)

            LabeledSliderRow(
                label = "Sweep Duration",
                valueText = "${tuning.sweepDurationMs} ms",
                value = tuning.sweepDurationMs.toFloat(),
                onValueChange = { v ->
                    val snapped = ((v / 20f).roundToInt() * 20).coerceIn(80, 600)
                    onUpdateTuning { it.copy(sweepDurationMs = snapped) }
                },
                valueRange = 80f..600f,
                onShowInfo = null,
                sliderTag = "sweep_duration_slider",
            )

            if (tuning.sweepRevealStyle == SweepRevealStyle.SLIDING_CURTAIN ||
                tuning.sweepRevealStyle == SweepRevealStyle.SHIMMER_GRADIENT
            ) {
                LabeledSliderRow(
                    label = "Curtain Edge Softness",
                    valueText = "${(tuning.sweepEdgeSoftness * 100).roundToInt()}%",
                    value = tuning.sweepEdgeSoftness,
                    onValueChange = { v ->
                        onUpdateTuning { it.copy(sweepEdgeSoftness = v.coerceIn(0.05f, 0.50f)) }
                    },
                    valueRange = 0.05f..0.50f,
                    onShowInfo = null,
                    sliderTag = "sweep_softness_slider",
                )
            }

            if (tuning.sweepRevealStyle == SweepRevealStyle.SHIMMER_GRADIENT) {
                LabeledSliderRow(
                    label = "Shimmer Intensity",
                    valueText = "${(tuning.sweepShimmerIntensity * 100).roundToInt()}%",
                    value = tuning.sweepShimmerIntensity,
                    onValueChange = { v ->
                        onUpdateTuning { it.copy(sweepShimmerIntensity = v.coerceIn(0.15f, 1.0f)) }
                    },
                    valueRange = 0.15f..1.0f,
                    onShowInfo = null,
                    sliderTag = "sweep_shimmer_slider",
                )
            }

            if (tuning.sweepRevealStyle == SweepRevealStyle.GPU_BLUR) {
                LabeledSliderRow(
                    label = "GPU Blur Radius (API 31+)",
                    valueText = String.format(Locale.ROOT, "%.1f dp", tuning.sweepBlurRadiusDp),
                    value = tuning.sweepBlurRadiusDp,
                    onValueChange = { v ->
                        onUpdateTuning { it.copy(sweepBlurRadiusDp = v.coerceIn(0f, 8f)) }
                    },
                    valueRange = 0f..8f,
                    onShowInfo = null,
                    sliderTag = "sweep_blur_slider",
                )
            }

            LabeledSliderRow(
                label = "Start Opacity",
                valueText = "${(tuning.sweepInactiveOpacity * 100).roundToInt()}%",
                value = tuning.sweepInactiveOpacity,
                onValueChange = { v ->
                    onUpdateTuning { it.copy(sweepInactiveOpacity = v.coerceIn(0f, 0.60f)) }
                },
                valueRange = 0f..0.60f,
                onShowInfo = null,
                sliderTag = "sweep_opacity_slider",
            )
        }

        LoomHorizontalDivider()

        SectionHeaderWithInfo(
            title = "Theme & Custom Color",
            infoTitle = "Theme & Palette",
            infoBody = "Select your theme mode and custom seed color swatch.",
            onShowInfo = { title, body -> infoDialog = TuningInfoDialogData(title, body) },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePreference.entries.forEach { pref ->
                LoomFilterChip(
                    selected = tuning.themePreference == pref,
                    onClick = { onUpdateTuning { it.copy(themePreference = pref) } },
                    label = {
                        LoomText(
                            text = pref.name.lowercase().replaceFirstChar { it.uppercase() },
                            style = LoomTheme.typography.labelMedium,
                        )
                    },
                )
            }
        }

        ThemeColorPickerCard(
            currentHex = tuning.customThemeSeedHex,
            onSelectHex = { hex -> onUpdateTuning { it.copy(customThemeSeedHex = hex) } },
        )

        CompactSwitchRow(
            title = "Live Telemetry Strip",
            valueLabel = if (tuning.showTelemetryStrip) "Visible" else "Hidden",
            checked = tuning.showTelemetryStrip,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(showTelemetryStrip = checked) } },
            modifier = Modifier.testTag("telemetry_strip_switch"),
        )
    }

    infoDialog?.let { info ->
        LoomAlertDialog(
            onDismissRequest = { infoDialog = null },
            title = { LoomText(info.title, style = LoomTheme.typography.titleLarge) },
            text = { LoomText(info.body, style = LoomTheme.typography.bodyMedium) },
            confirmButton = {
                LoomTextButton(onClick = { infoDialog = null }) {
                    LoomText("Got it", style = LoomTheme.typography.labelLarge)
                }
            },
        )
    }
}

@Composable
private fun AdvancedTabContent(
    tuning: InferenceTuningConfig,
    modelState: ActiveModelState,
    shaderCacheSizeBytes: Long,
    onUpdateTuning: ((InferenceTuningConfig) -> InferenceTuningConfig) -> Unit,
    onReloadActiveModel: () -> Unit,
    onClearShaderCache: () -> Unit,
    onOpenBenchmark: () -> Unit,
    onOpenTechnicalLogs: () -> Unit,
) {
    var infoDialog by remember { mutableStateOf<TuningInfoDialogData?>(null) }
    val cpuProfile = remember { CpuTopologyHelper.detectedProfile }
    val socProfile = remember { SocCapabilityDetector.detectedProfile }
    val nativeKleidiaiPresent = remember { LoomKleidiaiBridge.hasKleidiaiKernels() }

    val needsKleidiaiReload = modelState.loadedModel?.preferredEngine == InferenceEngineType.LLAMA_CPP &&
        modelState.loadedWithKleidiai != null &&
        modelState.loadedWithKleidiai != tuning.enableKleidiai

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LoomSurface(
            shape = RoundedCornerShape(14.dp),
            color = LoomTheme.colors.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    LoomText("SoC Hardware & Optimizations", style = LoomTheme.typography.titleSmall)
                    LoomText(
                        text = socProfile.activeOptimizationsSummary(
                            kleidiaiEnabled = tuning.enableKleidiai,
                            adaptive120HzEnabled = false,
                        ),
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LoomIconButton(
                    onClick = {
                        infoDialog = TuningInfoDialogData(
                            title = "SoC Hardware & Optimizations",
                            body = socProfile.detailedInfoText(
                                kleidiaiEnabled = tuning.enableKleidiai,
                                nativeKleidiaiVerified = nativeKleidiaiPresent,
                                runtimeActiveKleidiai = modelState.loadedWithKleidiai,
                                lastDiagnosticError = LoomKleidiaiBridge.lastDiagnosticError,
                                adaptive120HzEnabled = false,
                            ),
                        )
                    },
                    modifier = Modifier.testTag("soc_info_button"),
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Info,
                        contentDescription = "Inspect SoC capabilities",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        CompactSwitchRow(
            title = "KleidiAI Acceleration (GGUF)",
            valueLabel = if (tuning.enableKleidiai) "NDK KleidiAI" else "NEON",
            checked = tuning.enableKleidiai,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(enableKleidiai = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "ARM KleidiAI Micro-Kernels",
                    body = "Uses Loom's custom NDK build of llama.cpp with ARM KleidiAI (DotProd, i8mm, SVE, SME/SME2 runtime HWCAP dispatch) for faster quantized matmul and weight repacking. Turning this off reverts to standard NEON. Auto-applies on your next message or via the Reload button.",
                )
            },
            modifier = Modifier.testTag("kleidiai_switch"),
        )

        if (needsKleidiaiReload) {
            LoomFilledTonalButton(
                onClick = onReloadActiveModel,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reload_kleidiai_button"),
            ) {
                LoomIcon(LoomIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                LoomText("Reload Now (Auto-Reloads on Send)", style = LoomTheme.typography.labelLarge)
            }
        }

        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LoomText(
                        text = "CPU Threads: ${tuning.cpuThreads} / ${cpuProfile.totalCores}",
                        style = LoomTheme.typography.bodyMedium,
                    )
                    LoomIconButton(
                        onClick = {
                            infoDialog = TuningInfoDialogData(
                                title = "CPU Threads",
                                body = "Controls llama.cpp thread count and matches PerformanceHintManager hints. LiteRT-LM runs strictly on GPU OpenCL. Detected ${cpuProfile.bigCoreCount} performance cores.",
                            )
                        },
                    ) {
                        LoomIcon(
                            imageVector = LoomIcons.Info,
                            contentDescription = "CPU threads info",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                LoomFilterChip(
                    selected = tuning.cpuThreads == cpuProfile.bigCoreCount,
                    onClick = { onUpdateTuning { it.copy(cpuThreads = cpuProfile.bigCoreCount) } },
                    label = { LoomText("Big (${cpuProfile.bigCoreCount})", style = LoomTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("match_big_cores_chip"),
                )
            }
            LoomSlider(
                value = tuning.cpuThreads.toFloat(),
                onValueChange = { v -> onUpdateTuning { it.copy(cpuThreads = v.roundToInt()) } },
                valueRange = 1f..8f,
                steps = 6,
                modifier = Modifier.testTag("cpu_threads_slider"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LoomText(
                    text = "Prompt Batch Size (n_batch): ${tuning.batchSize}",
                    style = LoomTheme.typography.bodyMedium,
                )
                LoomIconButton(
                    onClick = {
                        infoDialog = TuningInfoDialogData(
                            title = "Prompt Batch & Micro-Batch (n_batch / n_ubatch)",
                            body = "Controls logical and physical prompt-processing chunk size in llama.cpp. Larger n_batch improves prompt prefill tok/s at modest RAM scratchpad cost; n_ubatch (must be <= n_batch) tunes L2 cache residency.",
                        )
                    },
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Info,
                        contentDescription = "Batch size info",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                listOf(128, 256, 512, 1024).forEach { b ->
                    LoomFilterChip(
                        selected = tuning.batchSize == b,
                        onClick = {
                            onUpdateTuning {
                                it.copy(
                                    batchSize = b,
                                    ubatchSize = it.ubatchSize.coerceAtMost(b),
                                )
                            }
                        },
                        label = { LoomText("$b", style = LoomTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("batch_chip_$b"),
                    )
                }
            }
            LoomText(
                text = "Physical Micro-Batch (n_ubatch): ${tuning.effectiveUbatchSize(tuning.chatContextLength)}",
                style = LoomTheme.typography.bodyMedium,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                listOf(64, 128, 256, 512).forEach { ub ->
                    val enabled = ub <= tuning.effectiveBatchSize(tuning.chatContextLength)
                    LoomFilterChip(
                        selected = tuning.ubatchSize == ub,
                        enabled = enabled,
                        onClick = { onUpdateTuning { it.copy(ubatchSize = ub) } },
                        label = { LoomText("$ub", style = LoomTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("ubatch_chip_$ub"),
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LoomText("FlashAttention (GGUF)", style = LoomTheme.typography.bodyMedium)
                LoomIconButton(
                    onClick = {
                        infoDialog = TuningInfoDialogData(
                            title = "FlashAttention",
                            body = "Replaces standard quadratic attention scratch buffers with tiled FlashAttention in llama.cpp, reducing long-context RAM spikes.",
                        )
                    },
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Info,
                        contentDescription = "FlashAttention info",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            LoomSegmentedRow(
                items = FlashAttentionMode.entries.map { it.label },
                selectedIndex = FlashAttentionMode.entries.indexOf(tuning.flashAttentionMode).coerceAtLeast(0),
                onSelect = { idx ->
                    val mode = FlashAttentionMode.entries[idx]
                    onUpdateTuning { it.copy(flashAttentionMode = mode) }
                },
                testTags = FlashAttentionMode.entries.map { "flash_attn_${it.name.lowercase()}" },
            )
        }

        CompactSwitchRow(
            title = "Static Prefix & Prompt Caching",
            valueLabel = if (tuning.enablePrefixCaching) "Active" else "Reset",
            checked = tuning.enablePrefixCaching,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(enablePrefixCaching = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Static Prefix & Prompt Caching",
                    body = "Preserves evaluated KV-cache prefixes for invariant system prompts and unchanged conversation turns across messages so follow-up TTFT drops sharply.",
                )
            },
            modifier = Modifier.testTag("prefix_caching_switch"),
        )

        CompactSwitchRow(
            title = "Force FP16 GPU Activations",
            valueLabel = if (tuning.useFp16Activations) "FP16" else "Metadata",
            checked = tuning.useFp16Activations,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(useFp16Activations = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Force FP16 GPU Activations",
                    body = "LiteRT-LM OpenCL override. Off by default to respect model metadata; enable only if your GPU achieves higher throughput with FP16 activations.",
                )
            },
            modifier = Modifier.testTag("fp16_activations_switch"),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Column {
                    LoomText("Inference Shader Cache", style = LoomTheme.typography.bodyMedium)
                    LoomText(
                        text = if (shaderCacheSizeBytes == 0L) "0 B" else TelemetryHelper.formatBytes(shaderCacheSizeBytes),
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.onSurfaceVariant,
                    )
                }
                LoomIconButton(
                    onClick = {
                        infoDialog = TuningInfoDialogData(
                            title = "Inference-Only Caching",
                            body = "Loom caches only compiled GPU OpenCL shader/weight artifacts in litertlm_cache to speed up subsequent model loads; temporary app clutter is automatically pruned.",
                        )
                    },
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Info,
                        contentDescription = "Shader cache info",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            LoomOutlinedButton(
                onClick = onClearShaderCache,
                enabled = shaderCacheSizeBytes > 0L,
                modifier = Modifier.testTag("clear_shader_cache_button"),
            ) {
                LoomText("Clear", style = LoomTheme.typography.labelLarge)
            }
        }

        LoomFilledTonalButton(
            onClick = onOpenBenchmark,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("open_benchmark_button"),
        ) {
            LoomIcon(
                imageVector = LoomIcons.Speed,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            LoomText("Open Benchmarking Suite", style = LoomTheme.typography.labelLarge)
        }

        LoomFilledTonalButton(
            onClick = onOpenTechnicalLogs,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("open_technical_logs_button"),
        ) {
            LoomIcon(
                imageVector = LoomIcons.Terminal,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            LoomText("Inspect Technical Runtime Logs", style = LoomTheme.typography.labelLarge)
        }
    }

    infoDialog?.let { info ->
        LoomAlertDialog(
            onDismissRequest = { infoDialog = null },
            title = { LoomText(info.title, style = LoomTheme.typography.titleLarge) },
            text = { LoomText(info.body, style = LoomTheme.typography.bodyMedium) },
            confirmButton = {
                LoomTextButton(onClick = { infoDialog = null }) {
                    LoomText("Got it", style = LoomTheme.typography.labelLarge)
                }
            },
        )
    }
}

@Composable
private fun SectionHeaderWithInfo(
    title: String,
    infoTitle: String,
    infoBody: String,
    onShowInfo: (String, String) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
    ) {
        LoomText(title, style = LoomTheme.typography.titleSmall)
        LoomIconButton(
            onClick = { onShowInfo(infoTitle, infoBody) },
        ) {
            LoomIcon(
                imageVector = LoomIcons.Info,
                contentDescription = "$title details",
                modifier = Modifier.size(18.dp),
                tint = LoomTheme.colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CompactSwitchRow(
    title: String,
    valueLabel: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onShowInfo: (() -> Unit)? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        LoomText(
            text = title,
            style = LoomTheme.typography.bodyMedium,
            color = if (enabled) LoomTheme.colors.onSurface else LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.weight(1f),
        )
        LoomText(
            text = valueLabel,
            style = LoomTheme.typography.labelSmall,
            color = LoomTheme.colors.onSurfaceVariant,
        )
        if (onShowInfo != null) {
            LoomIconButton(onClick = onShowInfo) {
                LoomIcon(
                    imageVector = LoomIcons.Info,
                    contentDescription = "$title info",
                    modifier = Modifier.size(18.dp),
                    tint = LoomTheme.colors.onSurfaceVariant,
                )
            }
        } else {
            Spacer(modifier = Modifier.width(8.dp))
        }
        LoomSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun LabeledSliderRow(
    label: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    onShowInfo: (() -> Unit)?,
    sliderTag: String? = null,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LoomText(text = "$label: $valueText", style = LoomTheme.typography.labelLarge)
                if (onShowInfo != null) {
                    LoomIconButton(onClick = onShowInfo) {
                        LoomIcon(
                            imageVector = LoomIcons.Info,
                            contentDescription = "$label info",
                            modifier = Modifier.size(18.dp),
                            tint = LoomTheme.colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        LoomSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = if (sliderTag != null) Modifier.testTag(sliderTag) else Modifier,
        )
    }
}

private val PREVIEW_SAMPLE_WORDS = listOf(
    "Local ",
    "neural ",
    "kernels ",
    "glide ",
    "across ",
    "crisp ",
    "NType ",
    "prose ",
    "with ",
    "zero ",
    "overhead.",
)

@Composable
private fun SweepLivePreviewCard(
    tuning: InferenceTuningConfig,
) {
    var replayNonce by remember { mutableIntStateOf(0) }
    var visibleWordCount by remember { mutableIntStateOf(1) }

    LaunchedEffect(
        replayNonce,
        tuning.sweepRevealStyle,
        tuning.streamingPaceTokensPerSec,
        tuning.sweepDurationMs,
    ) {
        visibleWordCount = 1
        val wordDelayMs = (1000f / tuning.streamingPaceTokensPerSec.coerceIn(3f, 24f))
            .toLong()
            .coerceIn(45L, 340L)
        for (count in 2..PREVIEW_SAMPLE_WORDS.size) {
            kotlinx.coroutines.delay(wordDelayMs)
            visibleWordCount = count
        }
        kotlinx.coroutines.delay((tuning.sweepDurationMs + 950L).coerceAtLeast(1150L))
        replayNonce++
    }

    val previewText = remember(visibleWordCount) {
        AnnotatedString(PREVIEW_SAMPLE_WORDS.take(visibleWordCount).joinToString(""))
    }

    val styleDescriptor = when (tuning.sweepRevealStyle) {
        SweepRevealStyle.SLIDING_CURTAIN -> "Curtain · ${(tuning.sweepEdgeSoftness * 100).roundToInt()}% edge"
        SweepRevealStyle.SHIMMER_GRADIENT -> "Shimmer · ${(tuning.sweepShimmerIntensity * 100).roundToInt()}%"
        SweepRevealStyle.GPU_BLUR -> "Blur · ${String.format(Locale.ROOT, "%.1f", tuning.sweepBlurRadiusDp)} dp"
    }

    LoomSurface(
        shape = RoundedCornerShape(14.dp),
        color = LoomTheme.colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sweep_live_preview_card"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    LoomText(
                        text = "LIVE PREVIEW",
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.primary,
                    )
                    LoomText(
                        text = styleDescriptor,
                        style = LoomTheme.typography.labelMedium,
                        color = LoomTheme.colors.onSurfaceVariant,
                    )
                }
                LoomTextButton(
                    onClick = { replayNonce++ },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sweep_preview_replay_button"),
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Refresh,
                        contentDescription = "Replay preview",
                        modifier = Modifier.size(16.dp),
                        tint = LoomTheme.colors.primary,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    LoomText(
                        text = "Replay",
                        style = LoomTheme.typography.labelLarge,
                        color = LoomTheme.colors.primary,
                    )
                }
            }

            Box(
                contentAlignment = Alignment.TopStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                key(replayNonce, tuning.sweepRevealStyle) {
                    SweepRevealText(
                        annotated = previewText,
                        style = LoomTheme.typography.bodyMedium,
                        color = LoomTheme.colors.onSurface,
                        enableSweep = true,
                        sweepRevealStyle = tuning.sweepRevealStyle,
                        sweepDurationMs = tuning.sweepDurationMs,
                        sweepEdgeSoftness = tuning.sweepEdgeSoftness,
                        sweepShimmerIntensity = tuning.sweepShimmerIntensity,
                        sweepBlurRadiusDp = tuning.sweepBlurRadiusDp,
                        sweepInactiveOpacity = tuning.sweepInactiveOpacity,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
