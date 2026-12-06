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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ImportedModelEntity
import com.example.data.model.CHAT_FONT_SIZE_MAX_SP
import com.example.data.model.CHAT_FONT_SIZE_MIN_SP
import com.example.data.model.CHAT_LINE_SPACING_MAX
import com.example.data.model.CHAT_LINE_SPACING_MIN
import com.example.data.model.FlashAttentionMode
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.LINE_DISPLAY_DURATION_MAX_MS
import com.example.data.model.LINE_DISPLAY_DURATION_MIN_MS
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole
import com.example.data.model.UI_FONT_SIZE_MAX_SP
import com.example.data.model.UI_FONT_SIZE_MIN_SP
import com.example.llm.ActiveModelState
import com.example.llm.ContextRamPredictor
import com.example.llm.CpuTopologyHelper
import com.example.llm.LoomKleidiaiBridge
import com.example.llm.RamRiskLevel
import com.example.llm.SocCapabilityDetector
import com.example.llm.TelemetryHelper
import com.example.ui.theme.LoomTheme
import com.example.ui.theme.PocketLmTypography
import com.example.ui.theme.RamHeavyRed
import com.example.ui.theme.RamLightGreen
import com.example.ui.theme.RamMidOrange
import com.example.ui.theme.ThemePreference
import com.example.ui.theme.scaledLoomTypography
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
    onAttachMmproj: (ImportedModelEntity) -> Unit = {},
    onDetachMmproj: (ImportedModelEntity) -> Unit = {},
    onToggleSupportsAudio: (ImportedModelEntity, Boolean) -> Unit = { _, _ -> },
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
                    onAttachMmproj = onAttachMmproj,
                    onDetachMmproj = onDetachMmproj,
                    onToggleSupportsAudio = onToggleSupportsAudio,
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
    onAttachMmproj: (ImportedModelEntity) -> Unit,
    onDetachMmproj: (ImportedModelEntity) -> Unit,
    onToggleSupportsAudio: (ImportedModelEntity, Boolean) -> Unit,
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
                    onAttachMmproj = { onAttachMmproj(model) },
                    onDetachMmproj = { onDetachMmproj(model) },
                    onToggleSupportsAudio = { enabled -> onToggleSupportsAudio(model, enabled) },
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
    onAttachMmproj: () -> Unit,
    onDetachMmproj: () -> Unit,
    onToggleSupportsAudio: (Boolean) -> Unit,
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
                        val targetBackend = if (model.preferredEngine == InferenceEngineType.LLAMA_CPP) {
                            model.preferredBackend
                        } else {
                            HardwareBackend.CPU
                        }
                        onConfigurePreLoad(InferenceEngineType.LLAMA_CPP, targetBackend)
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
                val gpuLabel = if (model.preferredEngine == InferenceEngineType.LLAMA_CPP) {
                    "GPU (Vulkan)"
                } else {
                    "GPU (OpenCL)"
                }
                LoomFilterChip(
                    selected = model.preferredEngine == InferenceEngineType.LITERT_LM || model.preferredBackend == HardwareBackend.GPU,
                    enabled = true,
                    onClick = {
                        onConfigurePreLoad(model.preferredEngine, HardwareBackend.GPU)
                    },
                    leadingIcon = {
                        LoomIcon(LoomIcons.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { LoomText(gpuLabel, style = LoomTheme.typography.labelMedium) },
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

            if (model.format == ModelFormat.GGUF && model.role == ModelRole.CHAT) {
                Spacer(modifier = Modifier.height(8.dp))
                LoomSurface(
                    shape = RoundedCornerShape(12.dp),
                    color = LoomTheme.colors.surfaceContainerHigh,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (model.mmprojLocalPath != null) {
                            LoomTheme.colors.primary.copy(alpha = 0.45f)
                        } else {
                            LoomTheme.colors.outlineVariant
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                LoomIcon(
                                    imageVector = LoomIcons.GraphicEq,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (model.mmprojLocalPath != null) {
                                        LoomTheme.colors.primary
                                    } else {
                                        LoomTheme.colors.onSurfaceVariant
                                    },
                                )
                                Column {
                                    LoomText(
                                        text = "Audio Projector (mmproj)",
                                        style = LoomTheme.typography.labelMedium,
                                    )
                                    LoomText(
                                        text = if (model.mmprojLocalPath != null) {
                                            "${model.mmprojDisplayName ?: "mmproj.gguf"} · ${TelemetryHelper.formatBytes(model.mmprojFileSizeBytes)}"
                                        } else {
                                            "No audio mmproj attached"
                                        },
                                        style = LoomTheme.typography.labelSmall,
                                        color = if (model.mmprojLocalPath != null) {
                                            LoomTheme.colors.primary
                                        } else {
                                            LoomTheme.colors.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            LoomOutlinedButton(
                                onClick = onAttachMmproj,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("attach_mmproj_button_${model.id}"),
                            ) {
                                LoomIcon(
                                    imageVector = LoomIcons.AttachFile,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = LoomTheme.colors.primary,
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                LoomText(
                                    text = if (model.mmprojLocalPath != null) "Change mmproj" else "Load mmproj",
                                    style = LoomTheme.typography.labelMedium,
                                )
                            }
                            if (model.mmprojLocalPath != null) {
                                LoomTextButton(
                                    onClick = onDetachMmproj,
                                    modifier = Modifier.testTag("detach_mmproj_button_${model.id}"),
                                ) {
                                    LoomText(
                                        text = "Detach",
                                        style = LoomTheme.typography.labelMedium,
                                        color = LoomTheme.colors.error,
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (model.format == ModelFormat.LITERT_LM && model.role == ModelRole.CHAT) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LoomFilterChip(
                        selected = model.supportsAudio,
                        onClick = { onToggleSupportsAudio(!model.supportsAudio) },
                        leadingIcon = {
                            LoomIcon(
                                imageVector = LoomIcons.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = {
                            LoomText(
                                text = if (model.supportsAudio) "Audio Input Capable" else "Text Only (Tap to enable Audio)",
                                style = LoomTheme.typography.labelMedium,
                            )
                        },
                        modifier = Modifier.testTag("toggle_audio_capable_${model.id}"),
                    )
                }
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

        val lineDurationLabel = when {
            tuning.lineDisplayDurationMs <= 0 -> "0 ms (Instant)"
            tuning.lineDisplayDurationMs >= 1000 -> String.format(
                Locale.ROOT,
                "%.1f s",
                tuning.lineDisplayDurationMs / 1000f,
            )
            else -> "${tuning.lineDisplayDurationMs} ms"
        }

        LabeledSliderRow(
            label = "Line Display Duration",
            valueText = lineDurationLabel,
            value = tuning.lineDisplayDurationMs.coerceIn(LINE_DISPLAY_DURATION_MIN_MS, LINE_DISPLAY_DURATION_MAX_MS).toFloat(),
            onValueChange = { v ->
                val snapped = ((v / 100f).roundToInt() * 100)
                    .coerceIn(LINE_DISPLAY_DURATION_MIN_MS, LINE_DISPLAY_DURATION_MAX_MS)
                onUpdateTuning { it.copy(lineDisplayDurationMs = snapped) }
            },
            valueRange = LINE_DISPLAY_DURATION_MIN_MS.toFloat()..LINE_DISPLAY_DURATION_MAX_MS.toFloat(),
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Line Display Duration",
                    body = "Controls how long it takes to reveal one line of text smoothly from the buffered token stream (0 ms = instant unthrottled output, up to 5.0 s per line) without slowing engine generation or telemetry.",
                )
            },
            sliderTag = "line_display_duration_slider",
        )

        val paceAllowsSweep = !tuning.isLinePacingUnthrottled
        CompactSwitchRow(
            title = "Word Reveal Sweep (GPU)",
            valueLabel = when {
                !paceAllowsSweep -> "Instant"
                tuning.enableSweepAnimation -> "Sliding Curtain"
                else -> "Off"
            },
            checked = tuning.enableSweepAnimation && paceAllowsSweep,
            enabled = paceAllowsSweep,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(enableSweepAnimation = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "GPU Sliding Curtain Reveal",
                    body = "Sweeps buffered words left-to-right with a smooth GPU alpha mask when Line Display Duration is above 0 ms.",
                )
            },
            modifier = Modifier.testTag("sweep_animation_switch"),
        )

        if (!paceAllowsSweep) {
            LoomText(
                text = "Set Line Display Duration above 0 ms to activate the GPU Sliding Curtain.",
                style = LoomTheme.typography.bodySmall,
                color = LoomTheme.colors.onSurfaceVariant,
            )
        } else if (tuning.enableSweepAnimation) {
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
            title = "Font Customization & Preview",
            infoTitle = "Split Font Customization",
            infoBody = "Customize Chat message typography and App UI typography independently. The live split preview reflects both zones simultaneously.",
            onShowInfo = { title, body -> infoDialog = TuningInfoDialogData(title, body) },
        )

        SplitFontPreviewCard(tuning = tuning)

        LoomText(
            text = "Chat Typography",
            style = LoomTheme.typography.labelLarge,
            color = LoomTheme.colors.primary,
        )

        LabeledSliderRow(
            label = "Chat Font Size",
            valueText = String.format(Locale.ROOT, "%.1f sp", tuning.chatFontSizeSp),
            value = tuning.chatFontSizeSp.coerceIn(CHAT_FONT_SIZE_MIN_SP, CHAT_FONT_SIZE_MAX_SP),
            onValueChange = { v ->
                val snapped = ((v * 2f).roundToInt() / 2f)
                    .coerceIn(CHAT_FONT_SIZE_MIN_SP, CHAT_FONT_SIZE_MAX_SP)
                onUpdateTuning { it.copy(chatFontSizeSp = snapped) }
            },
            valueRange = CHAT_FONT_SIZE_MIN_SP..CHAT_FONT_SIZE_MAX_SP,
            onShowInfo = null,
            sliderTag = "font_size_slider",
        )

        LabeledSliderRow(
            label = "Chat Line Spacing",
            valueText = String.format(Locale.ROOT, "%.2fx", tuning.chatLineSpacingMultiplier),
            value = tuning.chatLineSpacingMultiplier.coerceIn(CHAT_LINE_SPACING_MIN, CHAT_LINE_SPACING_MAX),
            onValueChange = { v ->
                val snapped = ((v * 20f).roundToInt() / 20f)
                    .coerceIn(CHAT_LINE_SPACING_MIN, CHAT_LINE_SPACING_MAX)
                onUpdateTuning { it.copy(chatLineSpacingMultiplier = snapped) }
            },
            valueRange = CHAT_LINE_SPACING_MIN..CHAT_LINE_SPACING_MAX,
            onShowInfo = null,
            sliderTag = "line_spacing_slider",
        )

        LoomHorizontalDivider()

        SectionHeaderWithInfo(
            title = "App UI Font (Outside Chat)",
            infoTitle = "App-Wide Interface Typography",
            infoBody = "Scales text size across menus, top bar, navigation drawer, sheets, buttons, and telemetry without changing chat message formatting.",
            onShowInfo = { title, body -> infoDialog = TuningInfoDialogData(title, body) },
        )

        LabeledSliderRow(
            label = "App Font Size",
            valueText = String.format(Locale.ROOT, "%.1f sp", tuning.uiFontSizeSp),
            value = tuning.uiFontSizeSp.coerceIn(UI_FONT_SIZE_MIN_SP, UI_FONT_SIZE_MAX_SP),
            onValueChange = { v ->
                val snapped = ((v * 2f).roundToInt() / 2f)
                    .coerceIn(UI_FONT_SIZE_MIN_SP, UI_FONT_SIZE_MAX_SP)
                onUpdateTuning { it.copy(uiFontSizeSp = snapped) }
            },
            valueRange = UI_FONT_SIZE_MIN_SP..UI_FONT_SIZE_MAX_SP,
            onShowInfo = null,
            sliderTag = "ui_font_size_slider",
        )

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
    val context = LocalContext.current
    var infoDialog by remember { mutableStateOf<TuningInfoDialogData?>(null) }
    val cpuProfile = remember { CpuTopologyHelper.detectedProfile }
    val socProfile = remember { SocCapabilityDetector.detectedProfile }
    val nativeKleidiaiPresent = remember { LoomKleidiaiBridge.hasKleidiaiKernels() }
    val nativeVulkanPresent = remember { LoomKleidiaiBridge.hasVulkanSupport() }
    val vulkanDeviceName = remember { LoomKleidiaiBridge.vulkanDeviceName() }
    val androidVulkanVersion = remember { SocCapabilityDetector.queryAndroidVulkanVersion(context) }

    val needsKleidiaiReload = modelState.loadedModel?.preferredEngine == InferenceEngineType.LLAMA_CPP &&
        ((modelState.loadedWithKleidiai != null && modelState.loadedWithKleidiai != tuning.enableKleidiai) ||
            (modelState.activeBackend == HardwareBackend.GPU &&
                modelState.loadedVulkanGpuLayers != null &&
                modelState.loadedVulkanGpuLayers != tuning.vulkanGpuLayers))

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
                                androidVulkanVersion = androidVulkanVersion,
                                nativeVulkanCompiled = nativeVulkanPresent,
                                vulkanDeviceName = vulkanDeviceName,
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
                    body = "Uses Loom's custom NDK build of llama.cpp with ARM KleidiAI (DotProd, i8mm, SVE, SME/SME2 runtime HWCAP dispatch) for faster quantized matmul and weight repacking. Works alongside Vulkan for any CPU-resident layers. Turning this off reverts CPU layers to standard NEON.",
                )
            },
            modifier = Modifier.testTag("kleidiai_switch"),
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LoomText(
                    text = "Vulkan GPU Layers (GGUF): ${if (tuning.vulkanGpuLayers >= 99) "All" else "${tuning.vulkanGpuLayers}"}",
                    style = LoomTheme.typography.bodyMedium,
                )
                LoomIconButton(
                    onClick = {
                        infoDialog = TuningInfoDialogData(
                            title = "Vulkan GPU Offload Layers (-ngl)",
                            body = "Controls how many transformer layers offload to GPU (Vulkan) when GPU is selected for a .gguf model in Models & Engine. On Mali GPUs with shared LPDDR5 (like Dimensity 7200 / Mali-G610), partial offload (e.g., 16 or 24 layers) can pair GPU prefill with KleidiAI CPU decode; 'All' offloads every layer. Falls back safely to KleidiAI CPU if native Vulkan shaders are unavailable.",
                        )
                    },
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Info,
                        contentDescription = "Vulkan GPU layers info",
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
                listOf(8 to "8 Layers", 16 to "16 Layers", 24 to "24 Layers", 99 to "All (99)").forEach { (layers, label) ->
                    LoomFilterChip(
                        selected = tuning.vulkanGpuLayers == layers,
                        onClick = { onUpdateTuning { it.copy(vulkanGpuLayers = layers) } },
                        label = { LoomText(label, style = LoomTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("vulkan_ngl_chip_$layers"),
                    )
                }
            }
        }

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

@Composable
private fun SplitFontPreviewCard(
    tuning: InferenceTuningConfig,
) {
    val chatSize = tuning.chatFontSizeSp.coerceIn(CHAT_FONT_SIZE_MIN_SP, CHAT_FONT_SIZE_MAX_SP)
    val chatSpacing = tuning.chatLineSpacingMultiplier.coerceIn(CHAT_LINE_SPACING_MIN, CHAT_LINE_SPACING_MAX)
    val lineStyle = remember {
        LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        )
    }
    val chatHeadingStyle = remember(chatSize, chatSpacing, lineStyle) {
        val hSize = chatSize * 1.12f
        PocketLmTypography.titleMedium.copy(
            fontWeight = FontWeight.Bold,
            fontSize = hSize.sp,
            lineHeight = (hSize * chatSpacing.coerceAtLeast(1.2f)).sp,
            lineHeightStyle = lineStyle,
        )
    }
    val chatBodyStyle = remember(chatSize, chatSpacing, lineStyle) {
        PocketLmTypography.bodyLarge.copy(
            fontSize = chatSize.sp,
            lineHeight = (chatSize * chatSpacing).sp,
            lineHeightStyle = lineStyle,
        )
    }

    val uiTypo = remember(tuning.uiFontSizeSp) {
        scaledLoomTypography(
            uiFontSizeSp = tuning.uiFontSizeSp,
        )
    }

    LoomSurface(
        shape = RoundedCornerShape(14.dp),
        color = LoomTheme.colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("font_split_preview_card"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp),
        ) {
            // Zone 1: Chat Messages Preview
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LoomText(
                        text = "CHAT PREVIEW",
                        style = PocketLmTypography.labelSmall,
                        color = LoomTheme.colors.primary,
                    )
                    LoomText(
                        text = String.format(Locale.ROOT, "%.1f sp · %.2fx", chatSize, chatSpacing),
                        style = PocketLmTypography.labelSmall,
                        color = LoomTheme.colors.onSurfaceVariant,
                    )
                }

                Box(modifier = Modifier.fillMaxWidth()) {
                    LoomSurface(
                        shape = RoundedCornerShape(14.dp),
                        color = LoomTheme.colors.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        LoomText(
                            text = "How will replies read?",
                            style = chatBodyStyle,
                            color = LoomTheme.colors.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                Column {
                    LoomText(
                        text = "Assistant Heading",
                        style = chatHeadingStyle,
                        color = LoomTheme.colors.onSurface,
                    )
                    LoomText(
                        text = "Streaming prose keeps this exact line spacing without jumping.",
                        style = chatBodyStyle,
                        color = LoomTheme.colors.onSurface,
                    )
                }
            }

            LoomHorizontalDivider()

            // Zone 2: App UI (Outside Chat) Preview
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LoomText(
                        text = "APP UI PREVIEW",
                        style = PocketLmTypography.labelSmall,
                        color = LoomTheme.colors.secondary,
                    )
                    LoomText(
                        text = String.format(
                            Locale.ROOT,
                            "%.1f sp",
                            tuning.uiFontSizeSp,
                        ),
                        style = PocketLmTypography.labelSmall,
                        color = LoomTheme.colors.onSurfaceVariant,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        LoomText(
                            text = "Runtime Controls",
                            style = uiTypo.titleSmall,
                            color = LoomTheme.colors.onSurface,
                        )
                        LoomText(
                            text = "Top bar, sheets, menus, and buttons scale independently.",
                            style = uiTypo.bodySmall,
                            color = LoomTheme.colors.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    LoomSurface(
                        shape = RoundedCornerShape(10.dp),
                        color = LoomTheme.colors.surfaceContainerHighest,
                    ) {
                        LoomText(
                            text = "GPU Active",
                            style = uiTypo.labelMedium,
                            color = LoomTheme.colors.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
