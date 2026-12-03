package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ChatMessageEntity
import com.example.data.model.InferenceTelemetry
import com.example.data.model.MessageRole
import com.example.data.model.SweepAnimationMode
import com.example.llm.ActiveModelState
import com.example.llm.ThoughtParser
import com.example.ui.theme.MonoCodeStyle
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTopBar(
    modelState: ActiveModelState,
    loreCount: Int,
    isUpdatingLore: Boolean,
    showTelemetry: Boolean,
    onOpenDrawer: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onOpenLorebook: () -> Unit,
    onToggleTelemetry: () -> Unit,
    onNewChat: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        navigationIcon = {
            IconButton(
                onClick = onOpenDrawer,
                modifier = Modifier.testTag("drawer_menu_button"),
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "Open conversations drawer",
                )
            }
        },
        title = {
            Surface(
                onClick = onOpenModelSheet,
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("model_selector_pill"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (modelState.isLoading || isUpdatingLore) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (modelState.loadedModel != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }

                    val titleText = when {
                        modelState.isLoading -> modelState.loadingStatus ?: "Loading..."
                        isUpdatingLore -> "Updating Lorebook..."
                        modelState.loadedModel != null -> modelState.loadedModel.displayName
                        else -> "Select Model"
                    }
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 136.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = "Choose model or engine",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        actions = {
            IconButton(
                onClick = onToggleTelemetry,
                modifier = Modifier.testTag("toggle_telemetry_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Speed,
                    contentDescription = if (showTelemetry) {
                        "Hide live telemetry strip"
                    } else {
                        "Show live telemetry strip"
                    },
                    tint = if (showTelemetry) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            IconButton(
                onClick = onOpenLorebook,
                modifier = Modifier.testTag("lorebook_button"),
            ) {
                Box {
                    Icon(
                        imageVector = Icons.Outlined.AutoStories,
                        contentDescription = "Open Lorebook ($loreCount entries)",
                    )
                    if (loreCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
            }
            IconButton(
                onClick = onNewChat,
                modifier = Modifier.testTag("new_chat_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.EditNote,
                    contentDescription = "Start new chat",
                )
            }
        },
    )
}

@Composable
fun TelemetryStrip(
    telemetry: InferenceTelemetry,
    modelState: ActiveModelState,
    activeLoreMatches: Int,
    onUnloadClick: () -> Unit,
    onRefreshRam: () -> Unit,
    onOpenBenchmark: () -> Unit = {},
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .clickable(onClick = onRefreshRam),
            ) {
                val tpsStr = if (telemetry.tokensPerSecond > 0.0) {
                    String.format("%.1f tok/s", telemetry.tokensPerSecond)
                } else {
                    "-- tok/s"
                }
                val ttftStr = if (telemetry.timeToFirstTokenMs > 0L) {
                    "${telemetry.timeToFirstTokenMs}ms"
                } else {
                    "-- ms"
                }
                Text(
                    text = "$tpsStr · $ttftStr · ${telemetry.appPssMb}MB PSS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (activeLoreMatches > 0) {
                    Text(
                        text = "· $activeLoreMatches lore",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                modelState.activeBackend?.let { backend ->
                    val detail = modelState.runtimeDetail?.let { " ($it)" }.orEmpty()
                    Text(
                        text = "· ${modelState.activeEngineType?.displayName ?: ""}$detail ${backend.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    onClick = onOpenBenchmark,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.testTag("telemetry_benchmark_button"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Speed,
                            contentDescription = "Open Benchmarking Suite",
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Bench",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (modelState.loadedModel != null) {
                    Surface(
                        onClick = onUnloadClick,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.testTag("quick_unload_button"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.PowerSettingsNew,
                                contentDescription = "Unload model from RAM",
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Unload",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatMessageList(
    messages: List<ChatMessageEntity>,
    streamingContent: String,
    isGenerating: Boolean,
    enableThinkingMode: Boolean,
    sweepMode: SweepAnimationMode = SweepAnimationMode.PERFORMANCE,
    sweepDurationMs: Int = 240,
    sweepGradientSoftness: Float = 0.45f,
    sweepInactiveOpacity: Float = 0.0f,
    scrollToBottomNonce: Int = 0,
    onEditAndRegenerate: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var editingMessage by remember { mutableStateOf<ChatMessageEntity?>(null) }
    var lastHandledScrollNonce by remember { mutableIntStateOf(scrollToBottomNonce) }

    val totalCount by remember(messages.size, streamingContent.isNotEmpty(), isGenerating) {
        derivedStateOf {
            messages.size + if (streamingContent.isNotEmpty() || isGenerating) 1 else 0
        }
    }

    val isAnchoredNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount <= 1 || lastVisible >= info.totalItemsCount - 2
        }
    }

    // Unconditionally scroll to the latest item every time the user sends a prompt or edits/regenerates
    LaunchedEffect(scrollToBottomNonce, messages.size, isGenerating) {
        if (totalCount <= 0) return@LaunchedEffect
        val sendTriggered = scrollToBottomNonce != lastHandledScrollNonce
        if (sendTriggered) {
            lastHandledScrollNonce = scrollToBottomNonce
            listState.animateScrollToItem(totalCount - 1)
        } else if (isAnchoredNearBottom || !isGenerating) {
            listState.scrollToItem(totalCount - 1)
        }
    }

    LaunchedEffect(streamingContent) {
        if (isGenerating && totalCount > 0 && isAnchoredNearBottom) {
            delay(48)
            listState.scrollToItem(totalCount - 1)
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxSize(),
    ) {
        items(
            items = messages,
            key = { it.id },
            contentType = { it.role },
        ) { msg ->
            MessageItemRow(
                role = msg.role,
                content = msg.content,
                tokensPerSecond = msg.tokensPerSecond,
                timeToFirstTokenMs = msg.timeToFirstTokenMs,
                engineLabel = msg.engineLabel,
                enableThinkingMode = enableThinkingMode,
                isGenerating = isGenerating,
                sweepMode = sweepMode,
                sweepDurationMs = sweepDurationMs,
                sweepGradientSoftness = sweepGradientSoftness,
                sweepInactiveOpacity = sweepInactiveOpacity,
                onRequestEdit = if (msg.role == MessageRole.USER) {
                    { editingMessage = msg }
                } else {
                    null
                },
            )
        }
        if (isGenerating || streamingContent.isNotEmpty()) {
            item(key = "streaming_active", contentType = { "streaming_tail" }) {
                StreamingAssistantRow(
                    streamingContent = streamingContent,
                    enableThinkingMode = enableThinkingMode,
                    sweepMode = sweepMode,
                    sweepDurationMs = sweepDurationMs,
                    sweepGradientSoftness = sweepGradientSoftness,
                    sweepInactiveOpacity = sweepInactiveOpacity,
                )
            }
        }
    }

    editingMessage?.let { target ->
        EditUserMessageDialog(
            initialText = target.content,
            onDismiss = { editingMessage = null },
            onConfirm = { updatedText ->
                editingMessage = null
                onEditAndRegenerate(target.id, updatedText)
            },
        )
    }
}

@Composable
private fun StreamingAssistantRow(
    streamingContent: String,
    enableThinkingMode: Boolean,
    sweepMode: SweepAnimationMode,
    sweepDurationMs: Int,
    sweepGradientSoftness: Float,
    sweepInactiveOpacity: Float,
) {
    MessageItemRow(
        role = MessageRole.ASSISTANT,
        content = streamingContent.ifEmpty { "..." },
        tokensPerSecond = null,
        timeToFirstTokenMs = null,
        engineLabel = if (streamingContent.isEmpty()) "Prefilling prompt..." else "Streaming",
        enableThinkingMode = enableThinkingMode,
        isGenerating = true,
        isStreamingRow = true,
        sweepMode = sweepMode,
        sweepDurationMs = sweepDurationMs,
        sweepGradientSoftness = sweepGradientSoftness,
        sweepInactiveOpacity = sweepInactiveOpacity,
        onRequestEdit = null,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageItemRow(
    role: MessageRole,
    content: String,
    tokensPerSecond: Double?,
    timeToFirstTokenMs: Long?,
    engineLabel: String?,
    enableThinkingMode: Boolean,
    isGenerating: Boolean,
    isStreamingRow: Boolean = false,
    sweepMode: SweepAnimationMode = SweepAnimationMode.PERFORMANCE,
    sweepDurationMs: Int = 240,
    sweepGradientSoftness: Float = 0.45f,
    sweepInactiveOpacity: Float = 0.0f,
    onRequestEdit: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var showUserMenu by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 680.dp),
    ) {
        if (role == MessageRole.USER) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .widthIn(max = 520.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showUserMenu = true
                            },
                        )
                        .testTag("user_message_bubble"),
                ) {
                    Text(
                        text = content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }

                DropdownMenu(
                    expanded = showUserMenu,
                    onDismissRequest = { showUserMenu = false },
                ) {
                    if (onRequestEdit != null) {
                        DropdownMenuItem(
                            text = { Text("Edit & Regenerate") },
                            leadingIcon = {
                                Icon(Icons.Outlined.Edit, contentDescription = null)
                            },
                            enabled = !isGenerating,
                            onClick = {
                                showUserMenu = false
                                onRequestEdit()
                            },
                            modifier = Modifier.testTag("edit_regenerate_menu_item"),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Copy") },
                        leadingIcon = {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                        },
                        onClick = {
                            showUserMenu = false
                            clipboard.setText(AnnotatedString(content))
                        },
                    )
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Assistant",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    FormattedAssistantContent(
                        content = content,
                        enableThinkingMode = enableThinkingMode,
                        isStreamingRow = isStreamingRow,
                        sweepMode = sweepMode,
                        sweepDurationMs = sweepDurationMs,
                        sweepGradientSoftness = sweepGradientSoftness,
                        sweepInactiveOpacity = sweepInactiveOpacity,
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(
                            onClick = { clipboard.setText(AnnotatedString(content)) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy response",
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (tokensPerSecond != null && tokensPerSecond > 0.0) {
                            Text(
                                text = String.format(
                                    "%.1f tok/s · %dms · %s",
                                    tokensPerSecond,
                                    timeToFirstTokenMs ?: 0L,
                                    engineLabel.orEmpty(),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (!engineLabel.isNullOrBlank()) {
                            Text(
                                text = engineLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditUserMessageDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Message & Regenerate") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_user_message_input"),
                )
                Text(
                    text = "Replies from this turn onward will be replaced cleanly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(draft) },
                enabled = draft.isNotBlank(),
                modifier = Modifier.testTag("confirm_edit_regenerate_button"),
            ) {
                Text("Regenerate")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun FormattedAssistantContent(
    content: String,
    enableThinkingMode: Boolean,
    isStreamingRow: Boolean,
    sweepMode: SweepAnimationMode,
    sweepDurationMs: Int,
    sweepGradientSoftness: Float,
    sweepInactiveOpacity: Float,
) {
    val parsed = remember(content, enableThinkingMode) {
        ThoughtParser.parse(content)
    }
    var thoughtExpanded by remember { mutableStateOf(false) }
    val showThoughtPill = enableThinkingMode &&
        (!parsed.thoughtProcess.isNullOrBlank() || parsed.isThinkingInProgress)
    val autoOpenWhileThinking = parsed.isThinkingInProgress && parsed.visibleContent.isBlank()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showThoughtPill) {
            Surface(
                onClick = { thoughtExpanded = !thoughtExpanded },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Psychology,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (parsed.isThinkingInProgress && isStreamingRow) {
                                    "Thinking..."
                                } else {
                                    "Thought Process"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Icon(
                            imageVector = if (thoughtExpanded || autoOpenWhileThinking) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.ExpandMore
                            },
                            contentDescription = "Toggle thought process",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AnimatedVisibility(visible = thoughtExpanded || autoOpenWhileThinking) {
                        Text(
                            text = parsed.thoughtProcess.orEmpty().ifEmpty { "..." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }

        val displayBody = parsed.visibleContent
        if (displayBody.isNotEmpty() || !showThoughtPill) {
            SelectionContainer {
                RichMarkdownContent(
                    markdown = displayBody.ifEmpty { "..." },
                    isStreamingRow = isStreamingRow,
                    sweepMode = sweepMode,
                    sweepDurationMs = sweepDurationMs,
                    sweepGradientSoftness = sweepGradientSoftness,
                    sweepInactiveOpacity = sweepInactiveOpacity,
                )
            }
        }
    }
}

@Composable
fun EmptyChatView(
    hasModels: Boolean,
    loadedModelName: String?,
    onOpenModels: () -> Unit,
    onStarterPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 500.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                modifier = Modifier.size(64.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = if (loadedModelName != null) "Ready on device" else "Private, offline AI",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (loadedModelName != null) {
                    "$loadedModelName is active. Prompts stay 100% local."
                } else if (hasModels) {
                    "Pick a model and engine (LiteRT-LM GPU/CPU or llama.cpp) to begin."
                } else {
                    "Import a .litertlm or .gguf model from your device to get started."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(20.dp))

            if (loadedModelName == null) {
                FilledTonalButton(
                    onClick = onOpenModels,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("empty_select_model_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (hasModels) "Choose & Load Model" else "Import Local Model")
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    listOf(
                        "Explain KV-cache quantization briefly",
                        "Draft a 3-point daily plan",
                        "Help me brainstorm a story world",
                    ).forEach { prompt ->
                        AssistChip(
                            onClick = { onStarterPrompt(prompt) },
                            label = { Text(prompt, maxLines = 1) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ComposerBar(
    inputText: String,
    onInputChange: (String) -> Unit,
    isGenerating: Boolean,
    isUpdatingLore: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onTriggerLoreUpdate: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                IconButton(
                    onClick = onTriggerLoreUpdate,
                    enabled = !isGenerating && !isUpdatingLore,
                    modifier = Modifier.testTag("composer_lore_update_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Book,
                        contentDescription = "Update Lorebook now",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                ) {
                    if (inputText.isEmpty()) {
                        Text(
                            text = "Message Loom (or /lore update)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = inputText,
                        onValueChange = onInputChange,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_input"),
                    )
                }

                AnimatedVisibility(visible = isGenerating) {
                    IconButton(
                        onClick = onStop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .testTag("stop_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Stop generating",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }

                AnimatedVisibility(visible = !isGenerating) {
                    val canSend = inputText.isNotBlank()
                    IconButton(
                        onClick = onSend,
                        enabled = canSend,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (canSend) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            )
                            .testTag("send_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send message",
                            tint = if (canSend) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}
