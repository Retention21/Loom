package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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
import com.example.data.model.SweepAnimationMode
import com.example.llm.ActiveModelState
import com.example.llm.ContextRamPredictor
import com.example.llm.CpuTopologyHelper
import com.example.llm.LiteRtGpuEnvironment
import com.example.llm.LoomKleidiaiBridge
import com.example.llm.RamRiskLevel
import com.example.llm.SocCapabilityDetector
import com.example.llm.TelemetryHelper
import com.example.ui.theme.RamHeavyRed
import com.example.ui.theme.RamLightGreen
import com.example.ui.theme.RamMidOrange
import com.example.ui.theme.ThemePreference
import kotlin.math.roundToInt

private data class TuningInfoDialogData(
    val title: String,
    val body: String,
)

@OptIn(ExperimentalMaterial3Api::class)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(initialTab) }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 1) {
            onRefreshShaderCache()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth(),
            ) {
                listOf("Models & Engine", "Tuning").forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                    ) {
                        Text(label)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            val activeDraftModel = models.firstOrNull { it.role == ModelRole.DRAFT && it.isActiveForRole }
            val activeChatModel = modelState.loadedModel
                ?: models.firstOrNull { it.role == ModelRole.CHAT && it.isActiveForRole }
            if (selectedTab == 0) {
                ModelsTabContent(
                    models = models,
                    modelState = modelState,
                    tuning = tuning,
                    activeChatModelBytes = activeChatModel?.fileSizeBytes,
                    activeDraftModel = activeDraftModel,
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
            } else {
                TuningTabContent(
                    tuning = tuning,
                    modelState = modelState,
                    activeChatModelBytes = activeChatModel?.fileSizeBytes,
                    activeDraftModelBytes = activeDraftModel?.fileSizeBytes,
                    activeDraftModelName = activeDraftModel?.displayName,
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
    activeChatModelBytes: Long?,
    activeDraftModel: ImportedModelEntity?,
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
    val context = LocalContext.current
    val isKleidiaiEnabled = tuning.enableKleidiai
    val (totalRamMb, availRamMb) = remember { ContextRamPredictor.queryDeviceTotalRamMb(context) }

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
            Button(
                onClick = { onImportModel(ModelRole.CHAT) },
                enabled = !isImporting,
                modifier = Modifier
                    .weight(1.1f)
                    .testTag("import_chat_model_button"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Chat", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = { onImportModel(ModelRole.LOREBOOK) },
                enabled = !isImporting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("import_lore_model_button"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Lore", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = { onImportModel(ModelRole.DRAFT) },
                enabled = !isImporting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("import_draft_model_button"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Draft", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (activeDraftModel != null && tuning.enableSpeculativeDecoding) {
            val combinedEst = remember(
                tuning.chatContextLength,
                tuning.halfKvCache,
                activeChatModelBytes,
                activeDraftModel.fileSizeBytes,
                totalRamMb,
                availRamMb,
            ) {
                ContextRamPredictor.predictWithDraftModel(
                    requestedContext = tuning.chatContextLength,
                    halfKvCache = tuning.halfKvCache,
                    targetModelSizeBytes = activeChatModelBytes,
                    draftModelSizeBytes = activeDraftModel.fileSizeBytes,
                    totalDeviceRamMb = totalRamMb,
                    availableDeviceRamMb = availRamMb,
                )
            }
            val bannerColor = when (combinedEst.riskLevel) {
                RamRiskLevel.LIGHT -> RamLightGreen
                RamRiskLevel.MID -> RamMidOrange
                RamRiskLevel.HEAVY -> RamHeavyRed
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = bannerColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Speculative Dual-Residency: ${activeDraftModel.displayName} (~${combinedEst.totalPredictedMb} MB)",
                        style = MaterialTheme.typography.labelMedium,
                        color = bannerColor,
                    )
                    Text(
                        text = combinedEst.justification,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (isImporting) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Staging $importFileName (${(importProgress * 100).roundToInt()}%)",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { importProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (models.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("No models imported yet", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Import a quantized .litertlm or .gguf file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            models.forEach { model ->
                val isCurrentlyLoaded = modelState.loadedModel?.id == model.id
                ModelConfigCard(
                    model = model,
                    isLoaded = isCurrentlyLoaded,
                    actualLoadedBackend = if (isCurrentlyLoaded) modelState.activeBackend else null,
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
    actualLoadedBackend: HardwareBackend?,
    isBusyLoading: Boolean,
    isKleidiaiEnabled: Boolean,
    onConfigurePreLoad: (InferenceEngineType, HardwareBackend) -> Unit,
    onAssignRole: (ModelRole) -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isLoaded) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${model.format.label} · ${TelemetryHelper.formatBytes(model.fileSizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Remove ${model.displayName}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    val roleEnabled = role != ModelRole.DRAFT || model.format == ModelFormat.GGUF
                    FilterChip(
                        selected = model.role == role && model.isActiveForRole,
                        enabled = roleEnabled,
                        onClick = { onAssignRole(role) },
                        label = {
                            Text(
                                if (role == ModelRole.DRAFT) "Draft (GGUF)" else role.displayName
                            )
                        },
                        modifier = Modifier.testTag("role_chip_${model.id}_${role.name.lowercase()}"),
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = model.preferredEngine == InferenceEngineType.LITERT_LM,
                    enabled = model.format == ModelFormat.LITERT_LM,
                    onClick = {
                        onConfigurePreLoad(InferenceEngineType.LITERT_LM, model.preferredBackend)
                    },
                    label = { Text("LiteRT-LM") },
                )
                FilterChip(
                    selected = model.preferredEngine == InferenceEngineType.LLAMA_CPP,
                    enabled = model.format == ModelFormat.GGUF,
                    onClick = {
                        onConfigurePreLoad(InferenceEngineType.LLAMA_CPP, HardwareBackend.CPU)
                    },
                    label = { Text(if (isKleidiaiEnabled) "llama.cpp (KleidiAI)" else "llama.cpp") },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = model.preferredBackend == HardwareBackend.GPU,
                    enabled = model.preferredEngine == InferenceEngineType.LITERT_LM,
                    onClick = {
                        onConfigurePreLoad(model.preferredEngine, HardwareBackend.GPU)
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("GPU (OpenCL)") },
                )
                FilterChip(
                    selected = model.preferredBackend == HardwareBackend.CPU,
                    onClick = {
                        onConfigurePreLoad(model.preferredEngine, HardwareBackend.CPU)
                    },
                    label = {
                        val cpuLabel = if (model.preferredEngine == InferenceEngineType.LITERT_LM) {
                            "CPU (YNNPACK)"
                        } else if (isKleidiaiEnabled) {
                            "CPU (KleidiAI)"
                        } else {
                            "CPU (NEON)"
                        }
                        Text(cpuLabel)
                    },
                )
            }

            if (actualLoadedBackend != null && actualLoadedBackend != model.preferredBackend) {
                Text(
                    text = "Active: ${actualLoadedBackend.displayName} (auto fallback)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else if (model.preferredEngine == InferenceEngineType.LITERT_LM &&
                model.preferredBackend == HardwareBackend.GPU &&
                LiteRtGpuEnvironment.isOldMaliGpu()
            ) {
                Text(
                    text = "Legacy Mali/Exynos — CPU (YNNPACK) is often faster.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }

            if (model.role == ModelRole.CHAT) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isLoaded) {
                        OutlinedButton(
                            onClick = onUnload,
                            modifier = Modifier.testTag("unload_model_button"),
                        ) {
                            Icon(
                                Icons.Default.PowerSettingsNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Unload RAM")
                        }
                    } else {
                        Button(
                            onClick = onLoad,
                            enabled = !isBusyLoading,
                            modifier = Modifier.testTag("load_model_button"),
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Load Model")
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
    modelState: ActiveModelState,
    activeChatModelBytes: Long?,
    activeDraftModelBytes: Long?,
    activeDraftModelName: String?,
    shaderCacheSizeBytes: Long,
    onUpdateTuning: ((InferenceTuningConfig) -> InferenceTuningConfig) -> Unit,
    onReloadActiveModel: () -> Unit,
    onClearShaderCache: () -> Unit,
    onOpenBenchmark: () -> Unit,
    onOpenTechnicalLogs: () -> Unit,
) {
    val context = LocalContext.current
    var systemPromptDraft by remember(tuning.systemPrompt) { mutableStateOf(tuning.systemPrompt) }
    var infoDialog by remember { mutableStateOf<TuningInfoDialogData?>(null) }
    var advancedExpanded by remember { mutableStateOf(false) }

    val cpuProfile = remember { CpuTopologyHelper.detectedProfile }
    val socProfile = remember { SocCapabilityDetector.detectedProfile }
    val nativeKleidiaiPresent = remember { LoomKleidiaiBridge.hasKleidiaiKernels() }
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

    val needsKleidiaiReload = modelState.loadedModel?.preferredEngine == InferenceEngineType.LLAMA_CPP &&
        modelState.loadedWithKleidiai != null &&
        modelState.loadedWithKleidiai != tuning.enableKleidiai

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Context & Memory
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
                Text(
                    text = "Chat Context: ${tuning.chatContextLength} tokens",
                    style = MaterialTheme.typography.labelLarge,
                )
                Surface(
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
                        Text(
                            text = "~${selectedEstimate.totalPredictedMb} MB",
                            style = MaterialTheme.typography.labelSmall,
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
                    FilterChip(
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
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = chipRiskColor.copy(alpha = 0.16f),
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        label = { Text(if (ctx >= 1024 && ctx % 1024 == 0) "${ctx / 1024}K" else "$ctx") },
                        modifier = Modifier.testTag("ctx_chip_$ctx"),
                    )
                }
            }
        }

        CompactSwitchRow(
            title = "Half KV Cache",
            valueLabel = if (tuning.halfKvCache) "50% RAM" else "FP16",
            checked = tuning.halfKvCache,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(halfKvCache = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Half KV Cache",
                    body = "Halves allocated KV-cache footprint on next model load (uses Q8_0 quantized K/V cache on KleidiAI GGUF models, and 50% channel-filtered KV budget on LiteRT-LM).",
                )
            },
            modifier = Modifier.testTag("half_kv_cache_switch"),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Lorebook Context: ${tuning.effectiveContextLength(tuning.lorebookContextLength)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(512, 1024, 2048).forEach { ctx ->
                    FilterChip(
                        selected = tuning.lorebookContextLength == ctx,
                        onClick = { onUpdateTuning { it.copy(lorebookContextLength = ctx) } },
                        label = { Text("$ctx") },
                    )
                }
            }
        }

        HorizontalDivider()

        // Granular Sampling Controls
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

        OutlinedTextField(
            value = systemPromptDraft,
            onValueChange = {
                systemPromptDraft = it
                onUpdateTuning { cfg -> cfg.copy(systemPrompt = it) }
            },
            label = { Text("System Prompt") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )

        HorizontalDivider()

        // Thinking Mode & Buffered Stream Pacer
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
                    body = "Incoming decoded tokens are queued in a memory buffer at full hardware speed without slowing inference or telemetry, then displayed at your chosen pace (1 to Max) until the buffer empties, after which display matches live tok/s.",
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

        SectionHeaderWithInfo(
            title = "Word Reveal Sweep Animation",
            infoTitle = "Word Reveal Sweep Modes",
            infoBody = "Off renders text immediately. Performance runs a lightweight per-word alpha step exclusively on the newest trailing text block for maximum throughput. Quality applies a smooth left-to-right gradient opacity sweep across incoming words with customizable duration, gradient softness, and inactive opacity.",
            onShowInfo = { title, body -> infoDialog = TuningInfoDialogData(title, body) },
        )

        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth(),
        ) {
            SweepAnimationMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = tuning.sweepAnimationMode == mode,
                    onClick = { onUpdateTuning { it.copy(sweepAnimationMode = mode) } },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = SweepAnimationMode.entries.size,
                    ),
                    modifier = Modifier.testTag("sweep_mode_${mode.name.lowercase()}"),
                ) {
                    Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        Text(
            text = when (tuning.sweepAnimationMode) {
                SweepAnimationMode.OFF -> "Instant rendering with zero animation work."
                SweepAnimationMode.PERFORMANCE -> "Fast word-fade on the trailing active block only; settled paragraphs are cached."
                SweepAnimationMode.QUALITY -> "Smooth left-to-right horizontal gradient sweep per incoming word."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (tuning.sweepAnimationMode == SweepAnimationMode.QUALITY) {
            LabeledSliderRow(
                label = "Sweep Duration",
                valueText = "${tuning.sweepDurationMs} ms",
                value = tuning.sweepDurationMs.toFloat(),
                onValueChange = { v ->
                    val snapped = ((v / 20f).roundToInt() * 20).coerceIn(80, 800)
                    onUpdateTuning { it.copy(sweepDurationMs = snapped) }
                },
                valueRange = 80f..800f,
                onShowInfo = null,
                sliderTag = "sweep_duration_slider",
            )
            LabeledSliderRow(
                label = "Gradient Softness",
                valueText = "${(tuning.sweepGradientSoftness * 100).roundToInt()}%",
                value = tuning.sweepGradientSoftness,
                onValueChange = { v ->
                    onUpdateTuning { it.copy(sweepGradientSoftness = v.coerceIn(0.10f, 0.95f)) }
                },
                valueRange = 0.10f..0.95f,
                onShowInfo = null,
                sliderTag = "sweep_softness_slider",
            )
            LabeledSliderRow(
                label = "Inactive Opacity",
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

        HorizontalDivider()

        // Theme & Display
        SectionHeaderWithInfo(
            title = "Theme & Display",
            infoTitle = "Adaptive Display & Custom Theme",
            infoBody = "Adaptive 120 Hz runs animations up to 120 Hz while idle and drops to 60 Hz during active generation to avoid GPU/display memory-bandwidth contention. Custom colors apply whenever Dynamic Color is disabled.",
            onShowInfo = { title, body -> infoDialog = TuningInfoDialogData(title, body) },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePreference.entries.forEach { pref ->
                FilterChip(
                    selected = tuning.themePreference == pref,
                    onClick = { onUpdateTuning { it.copy(themePreference = pref) } },
                    label = { Text(pref.name.lowercase().replaceFirstChar { it.uppercase() }) },
                )
            }
        }

        CompactSwitchRow(
            title = "Dynamic Color",
            valueLabel = if (tuning.dynamicColor) "Wallpaper" else "Custom",
            checked = tuning.dynamicColor,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(dynamicColor = checked) } },
        )

        if (!tuning.dynamicColor) {
            ThemeColorPickerCard(
                currentHex = tuning.customThemeSeedHex,
                onSelectHex = { hex -> onUpdateTuning { it.copy(customThemeSeedHex = hex) } },
            )
        }

        CompactSwitchRow(
            title = "Adaptive 120 Hz Display",
            valueLabel = if (tuning.adaptiveHighRefreshRate) "120/60 Hz" else "OS Default",
            checked = tuning.adaptiveHighRefreshRate,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(adaptiveHighRefreshRate = checked) } },
            onShowInfo = {
                infoDialog = TuningInfoDialogData(
                    title = "Adaptive 120 Hz / 60 Hz",
                    body = "Keeps UI silky smooth at up to 120 Hz while scrolling and reading, and switches down to 60 Hz during model loading and active token decoding to reduce thermal load and protect tok/s.",
                )
            },
            modifier = Modifier.testTag("adaptive_refresh_switch"),
        )

        CompactSwitchRow(
            title = "Live Telemetry Strip",
            valueLabel = if (tuning.showTelemetryStrip) "Visible" else "Hidden",
            checked = tuning.showTelemetryStrip,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(showTelemetryStrip = checked) } },
            modifier = Modifier.testTag("telemetry_strip_switch"),
        )

        CompactSwitchRow(
            title = "Auto-Unload on Background",
            valueLabel = if (tuning.unloadOnBackground) "Enabled" else "Off",
            checked = tuning.unloadOnBackground,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(unloadOnBackground = checked) } },
        )

        HorizontalDivider()

        // Advanced SoC & Native Kernels Section
        Surface(
            onClick = { advancedExpanded = !advancedExpanded },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("advanced_section_header"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Advanced · SoC & Kernels", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = socProfile.activeOptimizationsSummary(
                            kleidiaiEnabled = tuning.enableKleidiai,
                            adaptive120HzEnabled = tuning.adaptiveHighRefreshRate,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = {
                        infoDialog = TuningInfoDialogData(
                            title = "SoC Hardware & Optimizations",
                            body = socProfile.detailedInfoText(
                                kleidiaiEnabled = tuning.enableKleidiai,
                                nativeKleidiaiVerified = nativeKleidiaiPresent,
                                runtimeActiveKleidiai = modelState.loadedWithKleidiai,
                                lastDiagnosticError = LoomKleidiaiBridge.lastDiagnosticError,
                                adaptive120HzEnabled = tuning.adaptiveHighRefreshRate,
                            ),
                        )
                    },
                    modifier = Modifier.testTag("soc_info_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = "Inspect SoC capabilities",
                    )
                }
                Icon(
                    imageVector = if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Expand advanced settings",
                )
            }
        }

        if (advancedExpanded) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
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
                    FilledTonalButton(
                        onClick = onReloadActiveModel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reload_kleidiai_button"),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Reload Now (Auto-Reloads on Send)")
                    }
                }

                // CPU Threads (GGUF / non-auto)
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "CPU Threads: ${tuning.cpuThreads} / ${cpuProfile.totalCores}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            IconButton(
                                onClick = {
                                    infoDialog = TuningInfoDialogData(
                                        title = "CPU Threads",
                                        body = "Controls llama.cpp thread count and matches PerformanceHintManager hints. LiteRT-LM automatically manages CPU thread affinity. Detected ${cpuProfile.bigCoreCount} performance cores.",
                                    )
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = "CPU threads info",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        FilterChip(
                            selected = tuning.cpuThreads == cpuProfile.bigCoreCount,
                            onClick = { onUpdateTuning { it.copy(cpuThreads = cpuProfile.bigCoreCount) } },
                            label = { Text("Big (${cpuProfile.bigCoreCount})") },
                            modifier = Modifier.testTag("match_big_cores_chip"),
                        )
                    }
                    Slider(
                        value = tuning.cpuThreads.toFloat(),
                        onValueChange = { v -> onUpdateTuning { it.copy(cpuThreads = v.roundToInt()) } },
                        valueRange = 1f..8f,
                        steps = 6,
                        modifier = Modifier.testTag("cpu_threads_slider"),
                    )
                }

                // Batch & Micro-Batch (GGUF)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Prompt Batch Size (n_batch): ${tuning.batchSize}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        IconButton(
                            onClick = {
                                infoDialog = TuningInfoDialogData(
                                    title = "Prompt Batch & Micro-Batch (n_batch / n_ubatch)",
                                    body = "Controls logical and physical prompt-processing chunk size in llama.cpp. Larger n_batch improves prompt prefill tok/s at modest RAM scratchpad cost; n_ubatch (must be <= n_batch) tunes L2 cache residency.",
                                )
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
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
                            FilterChip(
                                selected = tuning.batchSize == b,
                                onClick = {
                                    onUpdateTuning {
                                        it.copy(
                                            batchSize = b,
                                            ubatchSize = it.ubatchSize.coerceAtMost(b),
                                        )
                                    }
                                },
                                label = { Text("$b") },
                                modifier = Modifier.testTag("batch_chip_$b"),
                            )
                        }
                    }
                    Text(
                        text = "Physical Micro-Batch (n_ubatch): ${tuning.effectiveUbatchSize(tuning.chatContextLength)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        listOf(64, 128, 256, 512).forEach { ub ->
                            val enabled = ub <= tuning.effectiveBatchSize(tuning.chatContextLength)
                            FilterChip(
                                selected = tuning.ubatchSize == ub,
                                enabled = enabled,
                                onClick = { onUpdateTuning { it.copy(ubatchSize = ub) } },
                                label = { Text("$ub") },
                                modifier = Modifier.testTag("ubatch_chip_$ub"),
                            )
                        }
                    }
                }

                // FlashAttention (GGUF)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("FlashAttention (GGUF)", style = MaterialTheme.typography.bodyMedium)
                        IconButton(
                            onClick = {
                                infoDialog = TuningInfoDialogData(
                                    title = "FlashAttention",
                                    body = "Replaces standard quadratic attention scratch buffers with tiled FlashAttention in llama.cpp, reducing long-context RAM spikes. Note: server-style multi-tenant Blocked PagedAttention is N/A for single-user mobile inference.",
                                )
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = "FlashAttention info",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        FlashAttentionMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = tuning.flashAttentionMode == mode,
                                onClick = { onUpdateTuning { it.copy(flashAttentionMode = mode) } },
                                shape = SegmentedButtonDefaults.itemShape(idx, FlashAttentionMode.entries.size),
                                modifier = Modifier.testTag("flash_attn_${mode.name.lowercase()}"),
                            ) {
                                Text(mode.label)
                            }
                        }
                    }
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
                    title = "Speculative Decoding (GGUF)",
                    valueLabel = if (tuning.enableSpeculativeDecoding) "On (k=${tuning.speculativeDraftTokens})" else "Off",
                    checked = tuning.enableSpeculativeDecoding,
                    onCheckedChange = { checked -> onUpdateTuning { it.copy(enableSpeculativeDecoding = checked) } },
                    onShowInfo = {
                        infoDialog = TuningInfoDialogData(
                            title = "Speculative Decoding (GGUF)",
                            body = "Pairs your main GGUF Chat Model with an opt-in small GGUF Draft Model assigned in the Models tab. Holds both models in RAM simultaneously; auto-loads on next message or reload.",
                        )
                    },
                    modifier = Modifier.testTag("speculative_decoding_switch"),
                )

                if (tuning.enableSpeculativeDecoding) {
                    LabeledSliderRow(
                        label = "Draft Tokens (k)",
                        valueText = "${tuning.speculativeDraftTokens}",
                        value = tuning.speculativeDraftTokens.toFloat(),
                        onValueChange = { v ->
                            onUpdateTuning { it.copy(speculativeDraftTokens = v.roundToInt().coerceIn(2, 8)) }
                        },
                        valueRange = 2f..8f,
                        onShowInfo = null,
                        sliderTag = "speculative_draft_tokens_slider",
                    )
                    if (activeDraftModelName != null && activeDraftModelBytes != null) {
                        val dualEst = ContextRamPredictor.predictWithDraftModel(
                            requestedContext = tuning.chatContextLength,
                            halfKvCache = tuning.halfKvCache,
                            targetModelSizeBytes = activeChatModelBytes,
                            draftModelSizeBytes = activeDraftModelBytes,
                            totalDeviceRamMb = totalRamMb,
                            availableDeviceRamMb = availRamMb,
                        )
                        Text(
                            text = "Draft: $activeDraftModelName · Combined Est: ~${dualEst.totalPredictedMb} MB (${dualEst.riskLevel.name})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = "Assign an opt-in GGUF model to the Draft slot in Models & Engine to activate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }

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
                            Text("Inference Shader Cache", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = TelemetryHelper.formatBytes(shaderCacheSizeBytes)
                                    .let { if (shaderCacheSizeBytes == 0L) "0 B" else it },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = {
                                infoDialog = TuningInfoDialogData(
                                    title = "Inference-Only Caching",
                                    body = "Loom caches only compiled GPU OpenCL shader/weight artifacts in litertlm_cache to speed up subsequent model loads; temporary app clutter is automatically pruned.",
                                )
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = "Shader cache info",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onClearShaderCache,
                        enabled = shaderCacheSizeBytes > 0L,
                        modifier = Modifier.testTag("clear_shader_cache_button"),
                    ) {
                        Text("Clear")
                    }
                }

                FilledTonalButton(
                    onClick = onOpenBenchmark,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open_benchmark_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Benchmarking Suite")
                }

                FilledTonalButton(
                    onClick = onOpenTechnicalLogs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open_technical_logs_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Terminal,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Inspect Technical Runtime Logs")
                }
            }
        }
    }

    infoDialog?.let { info ->
        AlertDialog(
            onDismissRequest = { infoDialog = null },
            title = { Text(info.title) },
            text = { Text(info.body, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = { infoDialog = null }) {
                    Text("Got it")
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
        Text(title, style = MaterialTheme.typography.titleSmall)
        IconButton(
            onClick = { onShowInfo(infoTitle, infoBody) },
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = "$title details",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = valueLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (onShowInfo != null) {
            IconButton(onClick = onShowInfo) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = "$title info",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Spacer(modifier = Modifier.width(8.dp))
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
                Text(text = "$label: $valueText", style = MaterialTheme.typography.labelLarge)
                if (onShowInfo != null) {
                    IconButton(onClick = onShowInfo) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "$label info",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = if (sliderTag != null) Modifier.testTag(sliderTag) else Modifier,
        )
    }
}
