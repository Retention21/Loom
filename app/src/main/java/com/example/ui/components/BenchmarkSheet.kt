package com.example.ui.components

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ImportedModelEntity
import com.example.data.model.BenchmarkResult
import com.example.data.model.BenchmarkRunConfig
import com.example.data.model.FlashAttentionMode
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.ModelFormat
import com.example.llm.BenchmarkProgressState
import com.example.ui.theme.MonoCodeStyle
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BenchmarkSheet(
    models: List<ImportedModelEntity>,
    draftModel: ImportedModelEntity?,
    tuning: InferenceTuningConfig,
    progress: BenchmarkProgressState,
    results: List<BenchmarkResult>,
    isBusyWithChat: Boolean,
    onStartBenchmark: (BenchmarkRunConfig) -> Unit,
    onCancelBenchmark: () -> Unit,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val defaultModel = remember(models) {
        models.firstOrNull { it.isActiveForRole } ?: models.firstOrNull()
    }
    var selectedModelId by remember(defaultModel?.id) {
        mutableLongStateOf(defaultModel?.id ?: -1L)
    }
    val selectedModel = models.firstOrNull { it.id == selectedModelId } ?: defaultModel

    var durationSeconds by remember { mutableIntStateOf(10) }
    var useFixedTokens by remember { mutableStateOf(false) }
    var selectedEngine by remember(selectedModel?.id) {
        mutableStateOf(selectedModel?.preferredEngine ?: InferenceEngineType.LLAMA_CPP)
    }
    var selectedBackend by remember(selectedModel?.id) {
        mutableStateOf(selectedModel?.preferredBackend ?: HardwareBackend.CPU)
    }
    var enableKleidiai by remember { mutableStateOf(tuning.enableKleidiai) }
    var contextLength by remember { mutableIntStateOf(tuning.chatContextLength.coerceIn(1024, 8192)) }
    var halfKvCache by remember { mutableStateOf(tuning.halfKvCache) }
    var cpuThreads by remember { mutableIntStateOf(tuning.cpuThreads.coerceIn(1, 8)) }
    var useFp16Activations by remember { mutableStateOf(tuning.useFp16Activations) }
    var batchSize by remember { mutableIntStateOf(tuning.batchSize) }
    var ubatchSize by remember { mutableIntStateOf(tuning.ubatchSize.coerceAtMost(tuning.batchSize)) }
    var flashAttention by remember { mutableStateOf(tuning.flashAttentionMode) }
    var useSpeculativeDraft by remember { mutableStateOf(tuning.enableSpeculativeDecoding && draftModel != null) }

    LaunchedEffect(selectedModel?.id) {
        if (selectedModel != null) {
            selectedEngine = selectedModel.preferredEngine
            selectedBackend = if (selectedModel.format == ModelFormat.GGUF) {
                HardwareBackend.CPU
            } else {
                selectedModel.preferredBackend
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!progress.isRunning) onDismiss() else Unit },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Benchmarking Suite", style = MaterialTheme.typography.titleLarge)
                }
                IconButton(
                    onClick = onDismiss,
                    enabled = !progress.isRunning,
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close benchmarking suite")
                }
            }

            if (selectedModel == null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Import at least one .gguf or .litertlm model in Models & Engine before running a benchmark.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                Text("Target Model", style = MaterialTheme.typography.labelLarge)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    models.forEach { m ->
                        FilterChip(
                            selected = m.id == selectedModel.id,
                            enabled = !progress.isRunning,
                            onClick = { selectedModelId = m.id },
                            label = {
                                Text(
                                    text = m.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }

                Text("Benchmark Duration / Workload", style = MaterialTheme.typography.labelLarge)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    listOf(5, 10, 20, 30).forEach { sec ->
                        FilterChip(
                            selected = !useFixedTokens && durationSeconds == sec,
                            enabled = !progress.isRunning,
                            onClick = {
                                useFixedTokens = false
                                durationSeconds = sec
                            },
                            label = { Text("${sec}s") },
                            modifier = Modifier.testTag("bench_duration_${sec}s"),
                        )
                    }
                    FilterChip(
                        selected = useFixedTokens,
                        enabled = !progress.isRunning,
                        onClick = { useFixedTokens = true },
                        label = { Text("128 Tokens") },
                        modifier = Modifier.testTag("bench_duration_128tok"),
                    )
                }

                HorizontalDivider()

                Text("Runtime & Hardware Variables", style = MaterialTheme.typography.titleSmall)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedEngine == InferenceEngineType.LITERT_LM,
                        enabled = !progress.isRunning && selectedModel.format == ModelFormat.LITERT_LM,
                        onClick = { selectedEngine = InferenceEngineType.LITERT_LM },
                        label = { Text("LiteRT-LM") },
                    )
                    FilterChip(
                        selected = selectedEngine == InferenceEngineType.LLAMA_CPP,
                        enabled = !progress.isRunning && selectedModel.format == ModelFormat.GGUF,
                        onClick = {
                            selectedEngine = InferenceEngineType.LLAMA_CPP
                            selectedBackend = HardwareBackend.CPU
                        },
                        label = { Text("llama.cpp") },
                    )
                    FilterChip(
                        selected = selectedBackend == HardwareBackend.GPU,
                        enabled = !progress.isRunning && selectedEngine == InferenceEngineType.LITERT_LM,
                        onClick = { selectedBackend = HardwareBackend.GPU },
                        label = { Text("GPU") },
                    )
                    FilterChip(
                        selected = selectedBackend == HardwareBackend.CPU,
                        enabled = !progress.isRunning,
                        onClick = { selectedBackend = HardwareBackend.CPU },
                        label = { Text("CPU") },
                    )
                }

                if (selectedEngine == InferenceEngineType.LLAMA_CPP) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("KleidiAI Micro-Kernels", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (enableKleidiai) "KleidiAI NDK active" else "Standard NEON path",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = enableKleidiai,
                            enabled = !progress.isRunning,
                            onCheckedChange = { enableKleidiai = it },
                        )
                    }

                    Text("Prefill Batch Size (batch = $batchSize)", style = MaterialTheme.typography.labelLarge)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        listOf(128, 256, 512, 1024).forEach { b ->
                            FilterChip(
                                selected = batchSize == b,
                                enabled = !progress.isRunning && b <= contextLength,
                                onClick = {
                                    batchSize = b
                                    if (ubatchSize > b) ubatchSize = b
                                },
                                label = { Text("$b") },
                                modifier = Modifier.testTag("bench_batch_$b"),
                            )
                        }
                    }

                    Text("Compute Micro-Batch (ubatch = $ubatchSize)", style = MaterialTheme.typography.labelLarge)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        listOf(64, 128, 256, 512).forEach { ub ->
                            FilterChip(
                                selected = ubatchSize == ub,
                                enabled = !progress.isRunning && ub <= batchSize,
                                onClick = { ubatchSize = ub },
                                label = { Text("$ub") },
                                modifier = Modifier.testTag("bench_ubatch_$ub"),
                            )
                        }
                    }

                    Text("FlashAttention", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlashAttentionMode.entries.forEach { mode ->
                            FilterChip(
                                selected = flashAttention == mode,
                                enabled = !progress.isRunning,
                                onClick = { flashAttention = mode },
                                label = { Text(mode.label) },
                            )
                        }
                    }

                    val canSpeculate = draftModel != null && draftModel.id != selectedModel.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Speculative Draft Decode", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (canSpeculate) {
                                    "Pair with ${draftModel!!.displayName}"
                                } else {
                                    "Assign a GGUF Draft Model in Models tab to test"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = useSpeculativeDraft && canSpeculate,
                            enabled = !progress.isRunning && canSpeculate,
                            onCheckedChange = { useSpeculativeDraft = it },
                        )
                    }
                } else if (selectedBackend == HardwareBackend.GPU) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Force FP16 GPU Activations", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = useFp16Activations,
                            enabled = !progress.isRunning,
                            onCheckedChange = { useFp16Activations = it },
                        )
                    }
                }

                Text("Context Size ($contextLength tokens)", style = MaterialTheme.typography.labelLarge)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    listOf(1024, 2048, 4096, 8192).forEach { ctx ->
                        FilterChip(
                            selected = contextLength == ctx,
                            enabled = !progress.isRunning,
                            onClick = {
                                contextLength = ctx
                                if (batchSize > ctx) batchSize = ctx
                                if (ubatchSize > batchSize) ubatchSize = batchSize
                            },
                            label = { Text("${ctx / 1024}K") },
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Half KV Cache (Q8_0 / 50% KV)", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = halfKvCache,
                        enabled = !progress.isRunning,
                        onCheckedChange = { halfKvCache = it },
                    )
                }

                Column {
                    Text("CPU Threads: $cpuThreads", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = cpuThreads.toFloat(),
                        enabled = !progress.isRunning,
                        onValueChange = { cpuThreads = it.roundToInt().coerceIn(1, 8) },
                        valueRange = 1f..8f,
                        steps = 6,
                    )
                }

                if (progress.isRunning) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth(),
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
                                Text(
                                    text = progress.phase,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = "${progress.liveTokensGenerated} tok · ${progress.elapsedMs / 1000}s",
                                    style = MonoCodeStyle,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { progress.progressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = onCancelBenchmark,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cancel_benchmark_button"),
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Stop Benchmark")
                            }
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            onStartBenchmark(
                                BenchmarkRunConfig(
                                    modelId = selectedModel.id,
                                    durationSeconds = durationSeconds,
                                    useFixedTokenCount = useFixedTokens,
                                    targetTokens = 128,
                                    engineType = selectedEngine,
                                    backend = selectedBackend,
                                    enableKleidiai = enableKleidiai,
                                    contextLength = contextLength,
                                    halfKvCache = halfKvCache,
                                    cpuThreads = cpuThreads,
                                    useFp16Activations = useFp16Activations,
                                    batchSize = batchSize,
                                    ubatchSize = ubatchSize,
                                    flashAttentionMode = flashAttention,
                                    useSpeculativeDraft = useSpeculativeDraft && draftModel != null,
                                )
                            )
                        },
                        enabled = !isBusyWithChat,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("start_benchmark_button"),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (useFixedTokens) {
                                "Run Benchmark (128 Tokens)"
                            } else {
                                "Run Benchmark (${durationSeconds}s)"
                            }
                        )
                    }
                }
            }

            if (results.isNotEmpty()) {
                HorizontalDivider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Comparison History (${results.size})",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    TextButton(onClick = onClearHistory) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }

                results.forEachIndexed { index, res ->
                    BenchmarkResultCard(
                        result = res,
                        isLatest = index == 0,
                    )
                }
            }
        }
    }
}

@Composable
private fun BenchmarkResultCard(
    result: BenchmarkResult,
    isLatest: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isLatest) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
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
                    Text(
                        text = result.modelName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = result.engineLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "${result.durationMs / 1000.0}s · ${result.totalTokensGenerated} tok",
                    style = MonoCodeStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                BenchmarkMetricTile(
                    label = "Decode",
                    value = String.format(Locale.ROOT, "%.1f tok/s", result.decodeTokensPerSecond),
                    modifier = Modifier.weight(1f),
                )
                BenchmarkMetricTile(
                    label = "Prefill",
                    value = String.format(Locale.ROOT, "%.1f tok/s", result.prefillTokensPerSecond),
                    modifier = Modifier.weight(1f),
                )
                BenchmarkMetricTile(
                    label = "TTFT",
                    value = "${result.timeToFirstTokenMs} ms",
                    modifier = Modifier.weight(1f),
                )
                BenchmarkMetricTile(
                    label = "Peak / ΔRAM",
                    value = "${result.peakPssMb} / +${result.deltaRamMb}MB",
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = "nCtx=${result.contextLength} · batch=${result.batchSize} · ubatch=${result.ubatchSize} · Flash=${result.flashAttentionMode.label} · ${result.cpuThreads}T · halfKV=${result.halfKvCache} · spec=${result.speculativeUsed}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BenchmarkMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MonoCodeStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
