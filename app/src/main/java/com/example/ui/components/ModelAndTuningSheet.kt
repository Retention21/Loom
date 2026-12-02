package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ImportedModelEntity
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole
import com.example.llm.ActiveModelState
import com.example.llm.CpuTopologyHelper
import com.example.llm.LiteRtGpuEnvironment
import com.example.llm.TelemetryHelper
import com.example.ui.theme.ThemePreference
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelAndTuningSheet(
    models: List<ImportedModelEntity>,
    modelState: ActiveModelState,
    tuning: InferenceTuningConfig,
    isImporting: Boolean,
    importProgress: Float,
    importFileName: String,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    onImportModel: (ModelRole) -> Unit,
    onConfigurePreLoad: (ImportedModelEntity, InferenceEngineType, HardwareBackend) -> Unit,
    onAssignRole: (ImportedModelEntity, ModelRole) -> Unit,
    onLoadChatModel: (ImportedModelEntity) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (ImportedModelEntity) -> Unit,
    onUpdateTuning: ((InferenceTuningConfig) -> InferenceTuningConfig) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(initialTab) }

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
                listOf("Models & Engine", "Advanced Tuning").forEachIndexed { index, label ->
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

            if (selectedTab == 0) {
                ModelsTabContent(
                    models = models,
                    modelState = modelState,
                    isYnnpackEnabled = tuning.enableYnnpack,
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
                    onUpdateTuning = onUpdateTuning,
                )
            }
        }
    }
}

@Composable
private fun ModelsTabContent(
    models: List<ImportedModelEntity>,
    modelState: ActiveModelState,
    isYnnpackEnabled: Boolean,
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Button(
                onClick = { onImportModel(ModelRole.CHAT) },
                enabled = !isImporting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("import_chat_model_button"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Chat Model")
            }
            OutlinedButton(
                onClick = { onImportModel(ModelRole.LOREBOOK) },
                enabled = !isImporting,
                modifier = Modifier
                    .weight(1f)
                    .testTag("import_lore_model_button"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Lore Model")
            }
        }

        Text(
            text = "Supports .litertlm / .task (GPU & CPU) and .gguf (zero-copy mmap CPU). Engine & backend can be changed before loading.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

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
                        text = "Import a quantized .litertlm or .gguf file, plus an optional tiny fine-tuned Lorebook model.",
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
                    isYnnpackEnabled = isYnnpackEnabled,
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
    isYnnpackEnabled: Boolean,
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
                        text = "${model.format.label} · ${TelemetryHelper.formatBytes(model.fileSizeBytes)}" +
                            if (model.localPath == null) " · Zero-copy mmap" else "",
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

            Spacer(modifier = Modifier.height(8.dp))

            // Role selector (Chat vs Dedicated Tiny Lorebook Model)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModelRole.entries.forEach { role ->
                    FilterChip(
                        selected = model.role == role && model.isActiveForRole,
                        onClick = { onAssignRole(role) },
                        label = { Text(role.displayName) },
                    )
                }
            }

            // Pre-Load Engine selector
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
                    label = { Text("llama.cpp") },
                )
            }

            // Pre-Load Accelerator selector (GPU via LiteRT-LM or CPU)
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
                        val cpuLabel = if (model.preferredEngine == InferenceEngineType.LITERT_LM && isYnnpackEnabled) {
                            "CPU (YNNPACK)"
                        } else {
                            "CPU"
                        }
                        Text(cpuLabel)
                    },
                )
            }

            if (actualLoadedBackend != null && actualLoadedBackend != model.preferredBackend) {
                Text(
                    text = "Active runtime backend: ${actualLoadedBackend.displayName} (automatic fallback applied for model compatibility).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else if (model.preferredEngine == InferenceEngineType.LITERT_LM &&
                model.preferredBackend == HardwareBackend.GPU &&
                LiteRtGpuEnvironment.isOldMaliGpu()
            ) {
                Text(
                    text = "Legacy Mali/Exynos GPU detected — CPU (YNNPACK) is often faster on this chipset.",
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
            } else {
                Text(
                    text = if (model.isActiveForRole) {
                        "Active Lorebook Model (loads on-demand & unloads immediately)"
                    } else {
                        "Tap 'Lorebook Model' above to set as updater"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun TuningTabContent(
    tuning: InferenceTuningConfig,
    onUpdateTuning: ((InferenceTuningConfig) -> InferenceTuningConfig) -> Unit,
) {
    var systemPromptDraft by remember(tuning.systemPrompt) { mutableStateOf(tuning.systemPrompt) }
    val cpuProfile = remember { CpuTopologyHelper.detectedProfile }
    val effectiveChatCtx = tuning.effectiveContextLength(tuning.chatContextLength)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Memory & Speed Tuning", style = MaterialTheme.typography.titleSmall)

        // Chat Context Length
        Column {
            Text(
                text = if (tuning.halfKvCache) {
                    "Chat Context: ${tuning.chatContextLength} -> $effectiveChatCtx active KV tokens"
                } else {
                    "Chat Context (n_ctx): ${tuning.chatContextLength} tokens"
                },
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = "Lower values shrink KV-cache RAM and speed up prefill.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1024, 2048, 3072, 4096).forEach { ctx ->
                    FilterChip(
                        selected = tuning.chatContextLength == ctx,
                        onClick = { onUpdateTuning { it.copy(chatContextLength = ctx) } },
                        label = { Text("$ctx") },
                    )
                }
            }
        }

        SwitchRow(
            title = "Half KV Cache (50% RAM)",
            subtitle = "Halves allocated KV-cache tokens ($effectiveChatCtx active) & excludes scratchpad channel tokens on next model load",
            checked = tuning.halfKvCache,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(halfKvCache = checked) } },
            modifier = Modifier.testTag("half_kv_cache_switch"),
        )

        // Lorebook Model Context Length
        Column {
            Text(
                text = "Lorebook Model Context: ${tuning.effectiveContextLength(tuning.lorebookContextLength)} active tokens",
                style = MaterialTheme.typography.labelLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(512, 1024, 2048).forEach { ctx ->
                    FilterChip(
                        selected = tuning.lorebookContextLength == ctx,
                        onClick = { onUpdateTuning { it.copy(lorebookContextLength = ctx) } },
                        label = { Text("$ctx") },
                    )
                }
            }
        }

        // CPU Threads (Big-Core Aware)
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "CPU Threads: ${tuning.cpuThreads} / ${cpuProfile.totalCores} cores",
                    style = MaterialTheme.typography.labelLarge,
                )
                FilterChip(
                    selected = tuning.cpuThreads == cpuProfile.bigCoreCount,
                    onClick = { onUpdateTuning { it.copy(cpuThreads = cpuProfile.bigCoreCount) } },
                    label = { Text("Big Cores (${cpuProfile.bigCoreCount})") },
                    modifier = Modifier.testTag("match_big_cores_chip"),
                )
            }
            Text(
                text = if (tuning.cpuThreads > cpuProfile.bigCoreCount && cpuProfile.hasHeterogeneousClusters) {
                    "Above ${cpuProfile.bigCoreCount} big cores may spill onto slower efficiency cores."
                } else {
                    "Detected ${cpuProfile.bigCoreCount} performance cores" +
                        (cpuProfile.maxBigFreqMhz?.let { " (up to ${it} MHz)" } ?: "") +
                        if (tuning.litertAutoCpuThreads) {
                            "; active for llama.cpp (LiteRT-LM uses Auto)."
                        } else {
                            "; uses PerformanceHintManager during generation."
                        }
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (tuning.cpuThreads > cpuProfile.bigCoreCount && cpuProfile.hasHeterogeneousClusters) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Slider(
                value = tuning.cpuThreads.toFloat(),
                onValueChange = { v -> onUpdateTuning { it.copy(cpuThreads = v.roundToInt()) } },
                valueRange = 1f..8f,
                steps = 6,
                modifier = Modifier.testTag("cpu_threads_slider"),
            )
        }

        SwitchRow(
            title = "Auto CPU Threading (Edge Gallery)",
            subtitle = "Lets LiteRT-LM manage native CPU thread affinity automatically (takes effect on load)",
            checked = tuning.litertAutoCpuThreads,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(litertAutoCpuThreads = checked) } },
            modifier = Modifier.testTag("litert_auto_threads_switch"),
        )

        SwitchRow(
            title = "YNNPACK CPU Kernels (LiteRT-LM)",
            subtitle = "Enables fused ARM YNNPACK matmul kernels on LiteRT-LM CPU mode (takes effect on load)",
            checked = tuning.enableYnnpack,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(enableYnnpack = checked) } },
            modifier = Modifier.testTag("ynnpack_switch"),
        )

        SwitchRow(
            title = "Force FP16 GPU Activations (LiteRT-LM)",
            subtitle = "Off by default to match Edge Gallery model metadata; enable only if GPU supports it faster",
            checked = tuning.useFp16Activations,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(useFp16Activations = checked) } },
            modifier = Modifier.testTag("fp16_activations_switch"),
        )

        SwitchRow(
            title = "Zero-Copy mmap (GGUF)",
            subtitle = "Pages weights from storage instead of locking full RAM",
            checked = tuning.useMmap,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(useMmap = checked) } },
        )

        SwitchRow(
            title = "Auto-Unload on Background",
            subtitle = "Frees 100% model RAM when app stops (zero background drain)",
            checked = tuning.unloadOnBackground,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(unloadOnBackground = checked) } },
        )

        SwitchRow(
            title = "Show Live Telemetry Strip",
            subtitle = "Displays tok/s, TTFT, and PSS RAM during active inference",
            checked = tuning.showTelemetryStrip,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(showTelemetryStrip = checked) } },
            modifier = Modifier.testTag("telemetry_strip_switch"),
        )

        SwitchRow(
            title = "Adaptive 120 Hz Display",
            subtitle = "Animates UI up to 120 Hz when idle; steps down to 60 Hz while a model is loading or running",
            checked = tuning.adaptiveHighRefreshRate,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(adaptiveHighRefreshRate = checked) } },
            modifier = Modifier.testTag("adaptive_refresh_switch"),
        )

        HorizontalDivider()
        Text("Sampling & System Prompt", style = MaterialTheme.typography.titleSmall)

        Column {
            Text(
                text = "Temperature: ${String.format("%.2f", tuning.temperature)}",
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(
                value = tuning.temperature,
                onValueChange = { v -> onUpdateTuning { it.copy(temperature = v) } },
                valueRange = 0f..1.4f,
            )
        }

        Column {
            Text(
                text = "Top-P: ${String.format("%.2f", tuning.topP)} · Top-K: ${tuning.topK}",
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(
                value = tuning.topP,
                onValueChange = { v -> onUpdateTuning { it.copy(topP = v) } },
                valueRange = 0.1f..1.0f,
            )
        }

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
        Text("Adaptive Material You Theme", style = MaterialTheme.typography.titleSmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePreference.entries.forEach { pref ->
                FilterChip(
                    selected = tuning.themePreference == pref,
                    onClick = { onUpdateTuning { it.copy(themePreference = pref) } },
                    label = { Text(pref.name.lowercase().replaceFirstChar { it.uppercase() }) },
                )
            }
        }

        SwitchRow(
            title = "Dynamic Color (Android 12+)",
            subtitle = "Adapts palette to your device wallpaper",
            checked = tuning.dynamicColor,
            onCheckedChange = { checked -> onUpdateTuning { it.copy(dynamicColor = checked) } },
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
