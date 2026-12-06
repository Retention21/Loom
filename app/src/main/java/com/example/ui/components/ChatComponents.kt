package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.WavFormatHelper
import com.example.data.local.ChatMessageEntity
import com.example.data.model.InferenceTelemetry
import com.example.data.model.MessageRole
import com.example.llm.ActiveModelState
import com.example.llm.ThoughtParser
import com.example.ui.AudioPlaybackUiState
import com.example.ui.ComposerVoiceState
import com.example.ui.theme.LoomTheme
import kotlinx.coroutines.delay
import java.util.Locale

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
    onOpenHandsFreeVoice: () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(LoomTheme.colors.surface)
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        LoomIconButton(
            onClick = onOpenDrawer,
            modifier = Modifier.testTag("drawer_menu_button"),
        ) {
            LoomIcon(
                imageVector = LoomIcons.Menu,
                contentDescription = "Open conversations drawer",
                tint = LoomTheme.colors.onSurface,
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        Box(modifier = Modifier.weight(1f)) {
            LoomSurface(
                onClick = onOpenModelSheet,
                shape = RoundedCornerShape(20.dp),
                color = LoomTheme.colors.surfaceContainerHigh,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("model_selector_pill"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (modelState.isLoading || isUpdatingLore) {
                        LoomCircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        LoomIcon(
                            imageVector = LoomIcons.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (modelState.loadedModel != null) {
                                LoomTheme.colors.primary
                            } else {
                                LoomTheme.colors.onSurfaceVariant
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
                    LoomText(
                        text = titleText,
                        style = LoomTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 120.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    LoomIcon(
                        imageVector = LoomIcons.ExpandMore,
                        contentDescription = "Choose model or engine",
                        modifier = Modifier.size(18.dp),
                        tint = LoomTheme.colors.onSurfaceVariant,
                    )
                }
            }
        }

        LoomIconButton(
            onClick = onOpenHandsFreeVoice,
            modifier = Modifier.testTag("hands_free_voice_button"),
        ) {
            LoomIcon(
                imageVector = LoomIcons.RecordVoiceOver,
                contentDescription = "Open hands-free voice mode",
                tint = LoomTheme.colors.primary,
            )
        }

        LoomIconButton(
            onClick = onToggleTelemetry,
            modifier = Modifier.testTag("toggle_telemetry_button"),
        ) {
            LoomIcon(
                imageVector = LoomIcons.Speed,
                contentDescription = if (showTelemetry) {
                    "Hide live telemetry strip"
                } else {
                    "Show live telemetry strip"
                },
                tint = if (showTelemetry) {
                    LoomTheme.colors.primary
                } else {
                    LoomTheme.colors.onSurfaceVariant
                },
            )
        }

        LoomIconButton(
            onClick = onOpenLorebook,
            modifier = Modifier.testTag("lorebook_button"),
        ) {
            Box {
                LoomIcon(
                    imageVector = LoomIcons.AutoStories,
                    contentDescription = "Open Lorebook ($loreCount entries)",
                    tint = LoomTheme.colors.onSurface,
                )
                if (loreCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(LoomTheme.colors.primary)
                    )
                }
            }
        }

        LoomIconButton(
            onClick = onNewChat,
            modifier = Modifier.testTag("new_chat_button"),
        ) {
            LoomIcon(
                imageVector = LoomIcons.EditNote,
                contentDescription = "Start new chat",
                tint = LoomTheme.colors.onSurface,
            )
        }
    }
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
    LoomSurface(
        color = LoomTheme.colors.surfaceContainerLow,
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
                LoomText(
                    text = "$tpsStr · $ttftStr · ${telemetry.appPssMb}MB RSS",
                    style = LoomTheme.typography.labelSmall,
                    color = LoomTheme.colors.onSurfaceVariant,
                )
                if (activeLoreMatches > 0) {
                    LoomText(
                        text = "· $activeLoreMatches lore",
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.primary,
                    )
                }
                modelState.activeBackend?.let { backend ->
                    val detail = modelState.runtimeDetail?.let { " ($it)" }.orEmpty()
                    LoomText(
                        text = "· ${modelState.activeEngineType?.displayName ?: ""}$detail ${backend.name}",
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.secondary,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LoomSurface(
                    onClick = onOpenBenchmark,
                    shape = RoundedCornerShape(12.dp),
                    color = LoomTheme.colors.surfaceContainerHigh,
                    modifier = Modifier.testTag("telemetry_benchmark_button"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        LoomIcon(
                            imageVector = LoomIcons.Speed,
                            contentDescription = "Open Benchmarking Suite",
                            modifier = Modifier.size(13.dp),
                            tint = LoomTheme.colors.primary,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        LoomText(
                            text = "Bench",
                            style = LoomTheme.typography.labelSmall,
                            color = LoomTheme.colors.primary,
                        )
                    }
                }
                if (modelState.loadedModel != null) {
                    LoomSurface(
                        onClick = onUnloadClick,
                        shape = RoundedCornerShape(12.dp),
                        color = LoomTheme.colors.surfaceContainerHigh,
                        modifier = Modifier.testTag("quick_unload_button"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            LoomIcon(
                                imageVector = LoomIcons.PowerSettingsNew,
                                contentDescription = "Unload model from RAM",
                                modifier = Modifier.size(13.dp),
                                tint = LoomTheme.colors.error,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            LoomText(
                                text = "Unload",
                                style = LoomTheme.typography.labelSmall,
                                color = LoomTheme.colors.error,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class ViewportAnchorSnapshot(
    val viewportHeight: Int,
    val viewportEndOffset: Int,
    val totalItemsCount: Int,
    val lastVisibleIndex: Int,
    val lastVisibleBottom: Int,
    val isScrollInProgress: Boolean,
    val canScrollForward: Boolean,
)

@Composable
fun ChatMessageList(
    messages: List<ChatMessageEntity>,
    streamingContent: String,
    isGenerating: Boolean,
    enableThinkingMode: Boolean,
    enableSweep: Boolean = false,
    sweepDurationMs: Int = 175,
    sweepInactiveOpacity: Float = 0.0f,
    chatFontSizeSp: Float = 16f,
    chatLineSpacingMultiplier: Float = 1.5f,
    scrollToBottomNonce: Int = 0,
    playbackState: AudioPlaybackUiState = AudioPlaybackUiState(),
    onTogglePlayAudio: (String, String) -> Unit = { _, _ -> },
    onEditAndRegenerate: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val nearBottomThresholdPx = with(density) { 140.dp.roundToPx() }
    var editingMessage by remember { mutableStateOf<ChatMessageEntity?>(null) }
    var lastHandledScrollNonce by remember { mutableIntStateOf(scrollToBottomNonce) }
    var wasGenerating by remember { mutableStateOf(false) }
    var trackedViewportHeight by remember { mutableIntStateOf(0) }
    var stickOnViewportShrink by remember { mutableStateOf(true) }
    var recentlyFinishedStreaming by remember { mutableStateOf(false) }
    var pendingPostStreamAnchor by remember { mutableStateOf(false) }
    val currentIsGenerating by rememberUpdatedState(isGenerating)

    val totalCount by remember(messages.size, streamingContent.isNotEmpty(), isGenerating) {
        derivedStateOf {
            messages.size + if (streamingContent.isNotEmpty() || isGenerating) 1 else 0
        }
    }

    // Always lock scroll to the very bottom edge while generating or immediately upon finishing/sending.
    LaunchedEffect(scrollToBottomNonce, totalCount, isGenerating, streamingContent, messages.lastOrNull()?.id) {
        if (totalCount <= 0) {
            wasGenerating = isGenerating
            return@LaunchedEffect
        }
        val sendTriggered = scrollToBottomNonce != lastHandledScrollNonce
        val justFinishedGenerating = wasGenerating && !isGenerating
        wasGenerating = isGenerating

        if (isGenerating) {
            recentlyFinishedStreaming = false
            pendingPostStreamAnchor = false
            stickOnViewportShrink = true
        } else if (justFinishedGenerating) {
            recentlyFinishedStreaming = true
            pendingPostStreamAnchor = true
            stickOnViewportShrink = true
        }

        if (sendTriggered) {
            lastHandledScrollNonce = scrollToBottomNonce
            stickOnViewportShrink = true
            if (isGenerating) {
                listState.scrollToItem(totalCount - 1, scrollOffset = 1_000_000)
            } else {
                listState.animateScrollToItem(totalCount - 1, scrollOffset = 1_000_000)
            }
        } else if (isGenerating || justFinishedGenerating || pendingPostStreamAnchor) {
            listState.scrollToItem(totalCount - 1, scrollOffset = 1_000_000)
            if (!isGenerating && messages.lastOrNull()?.role == MessageRole.ASSISTANT) {
                pendingPostStreamAnchor = false
            }
        }
    }

    // Keep post-stream grace window active briefly so tapping the input after completion keeps the reply in view.
    LaunchedEffect(recentlyFinishedStreaming) {
        if (recentlyFinishedStreaming) {
            delay(15_000)
            recentlyFinishedStreaming = false
            pendingPostStreamAnchor = false
        }
    }

    // Follow line-wrap height expansions during streaming AND keep bottom pinned when IME shrinks viewport or reply settles.
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            ViewportAnchorSnapshot(
                viewportHeight = info.viewportSize.height,
                viewportEndOffset = info.viewportEndOffset,
                totalItemsCount = info.totalItemsCount,
                lastVisibleIndex = last?.index ?: -1,
                lastVisibleBottom = if (last != null) last.offset + last.size else 0,
                isScrollInProgress = listState.isScrollInProgress,
                canScrollForward = listState.canScrollForward,
            )
        }.collect { snap ->
            if (snap.totalItemsCount <= 0 || snap.viewportHeight <= 0) return@collect

            val viewportShrank = trackedViewportHeight > 0 && snap.viewportHeight < trackedViewportHeight
            val viewportHeightChanged = trackedViewportHeight > 0 && snap.viewportHeight != trackedViewportHeight

            if (currentIsGenerating) {
                stickOnViewportShrink = true
                listState.scrollToItem(index = snap.totalItemsCount - 1, scrollOffset = 1_000_000)
            } else if (viewportShrank) {
                if (stickOnViewportShrink || recentlyFinishedStreaming) {
                    listState.scrollToItem(index = snap.totalItemsCount - 1, scrollOffset = 1_000_000)
                }
            } else if (!viewportHeightChanged) {
                val nearBottom = snap.lastVisibleIndex >= snap.totalItemsCount - 1 &&
                    snap.lastVisibleBottom <= (snap.viewportEndOffset + nearBottomThresholdPx)
                if (snap.isScrollInProgress) {
                    if (!nearBottom) {
                        recentlyFinishedStreaming = false
                        pendingPostStreamAnchor = false
                    }
                    stickOnViewportShrink = nearBottom
                } else if (recentlyFinishedStreaming) {
                    stickOnViewportShrink = true
                    if (snap.canScrollForward) {
                        listState.scrollToItem(index = snap.totalItemsCount - 1, scrollOffset = 1_000_000)
                    }
                } else {
                    stickOnViewportShrink = nearBottom
                }
            } else {
                if (recentlyFinishedStreaming) {
                    stickOnViewportShrink = true
                }
            }
            trackedViewportHeight = snap.viewportHeight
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
                audioPath = msg.audioPath,
                audioDurationMs = msg.audioDurationMs,
                audioWaveformCsv = msg.audioWaveformCsv,
                isAudioReply = msg.isAudioReply,
                clipKey = "msg_${msg.id}",
                playbackState = playbackState,
                onTogglePlayAudio = onTogglePlayAudio,
                enableThinkingMode = enableThinkingMode,
                isGenerating = isGenerating,
                enableSweep = enableSweep,
                sweepDurationMs = sweepDurationMs,
                sweepInactiveOpacity = sweepInactiveOpacity,
                chatFontSizeSp = chatFontSizeSp,
                chatLineSpacingMultiplier = chatLineSpacingMultiplier,
                onRequestEdit = if (msg.role == MessageRole.USER && msg.content.isNotBlank()) {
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
                    enableSweep = enableSweep,
                    sweepDurationMs = sweepDurationMs,
                    sweepInactiveOpacity = sweepInactiveOpacity,
                    chatFontSizeSp = chatFontSizeSp,
                    chatLineSpacingMultiplier = chatLineSpacingMultiplier,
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
    enableSweep: Boolean,
    sweepDurationMs: Int,
    sweepInactiveOpacity: Float,
    chatFontSizeSp: Float,
    chatLineSpacingMultiplier: Float,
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
        enableSweep = enableSweep,
        sweepDurationMs = sweepDurationMs,
        sweepInactiveOpacity = sweepInactiveOpacity,
        chatFontSizeSp = chatFontSizeSp,
        chatLineSpacingMultiplier = chatLineSpacingMultiplier,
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
    audioPath: String? = null,
    audioDurationMs: Long = 0L,
    audioWaveformCsv: String = "",
    isAudioReply: Boolean = false,
    clipKey: String = "",
    playbackState: AudioPlaybackUiState = AudioPlaybackUiState(),
    onTogglePlayAudio: (String, String) -> Unit = { _, _ -> },
    enableThinkingMode: Boolean,
    isGenerating: Boolean,
    isStreamingRow: Boolean = false,
    enableSweep: Boolean = false,
    sweepDurationMs: Int = 175,
    sweepInactiveOpacity: Float = 0.0f,
    chatFontSizeSp: Float = 16f,
    chatLineSpacingMultiplier: Float = 1.5f,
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
                LoomSurface(
                    shape = RoundedCornerShape(22.dp),
                    color = LoomTheme.colors.surfaceContainerHigh,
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
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        if (!audioPath.isNullOrBlank()) {
                            VoiceMessageBubble(
                                clipKey = clipKey,
                                filePath = audioPath,
                                durationMs = audioDurationMs,
                                waveformCsv = audioWaveformCsv,
                                isAssistant = false,
                                playbackState = playbackState,
                                onTogglePlay = onTogglePlayAudio,
                            )
                        }
                        if (content.isNotBlank()) {
                            LoomText(
                                text = content,
                                style = LoomTheme.typography.bodyLarge.copy(
                                    fontSize = chatFontSizeSp.sp,
                                    lineHeight = (chatFontSizeSp * chatLineSpacingMultiplier).sp,
                                ),
                                color = LoomTheme.colors.onSurface,
                            )
                        }
                    }
                }

                LoomDropdownMenu(
                    expanded = showUserMenu,
                    onDismissRequest = { showUserMenu = false },
                ) {
                    if (onRequestEdit != null) {
                        LoomDropdownMenuItem(
                            text = { LoomText("Edit & Regenerate") },
                            leadingIcon = {
                                LoomIcon(LoomIcons.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = !isGenerating,
                            onClick = {
                                showUserMenu = false
                                onRequestEdit()
                            },
                            modifier = Modifier.testTag("edit_regenerate_menu_item"),
                        )
                    }
                    if (content.isNotBlank()) {
                        LoomDropdownMenuItem(
                            text = { LoomText("Copy") },
                            leadingIcon = {
                                LoomIcon(LoomIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                showUserMenu = false
                                clipboard.setText(AnnotatedString(content))
                            },
                        )
                    }
                }
            }
        } else {
            var transcriptExpanded by remember(clipKey, isAudioReply) { mutableStateOf(!isAudioReply) }
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LoomSurface(
                    shape = CircleShape,
                    color = LoomTheme.colors.primaryContainer,
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        LoomIcon(
                            imageVector = LoomIcons.AutoAwesome,
                            contentDescription = "Assistant",
                            modifier = Modifier.size(16.dp),
                            tint = LoomTheme.colors.onPrimaryContainer,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (!audioPath.isNullOrBlank()) {
                        LoomSurface(
                            shape = RoundedCornerShape(18.dp),
                            color = LoomTheme.colors.surfaceContainerHigh,
                            border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 360.dp)
                                .testTag("assistant_voice_bubble"),
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp),
                            ) {
                                VoiceMessageBubble(
                                    clipKey = clipKey,
                                    filePath = audioPath,
                                    durationMs = audioDurationMs,
                                    waveformCsv = audioWaveformCsv,
                                    isAssistant = true,
                                    playbackState = playbackState,
                                    onTogglePlay = onTogglePlayAudio,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    LoomText(
                                        text = "Voice · On-Device",
                                        style = LoomTheme.typography.labelSmall,
                                        color = LoomTheme.colors.primary,
                                    )
                                    if (content.isNotBlank() && content != "(Audio reply)") {
                                        LoomSurface(
                                            onClick = { transcriptExpanded = !transcriptExpanded },
                                            shape = RoundedCornerShape(10.dp),
                                            color = LoomTheme.colors.surfaceContainerLow,
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 32.dp)
                                                .testTag("toggle_voice_transcript_${clipKey}"),
                                        ) {
                                            LoomText(
                                                text = if (transcriptExpanded) "Hide text" else "Show text",
                                                style = LoomTheme.typography.labelSmall,
                                                color = LoomTheme.colors.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (transcriptExpanded && content.isNotBlank() && content != "(Audio reply)") {
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }

                    if (transcriptExpanded) {
                        FormattedAssistantContent(
                            content = content,
                            enableThinkingMode = enableThinkingMode,
                            isStreamingRow = isStreamingRow,
                            enableSweep = enableSweep,
                            sweepDurationMs = sweepDurationMs,
                            sweepInactiveOpacity = sweepInactiveOpacity,
                            chatFontSizeSp = chatFontSizeSp,
                            chatLineSpacingMultiplier = chatLineSpacingMultiplier,
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LoomIconButton(
                            onClick = { clipboard.setText(AnnotatedString(content)) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            LoomIcon(
                                imageVector = LoomIcons.ContentCopy,
                                contentDescription = "Copy response",
                                modifier = Modifier.size(15.dp),
                                tint = LoomTheme.colors.onSurfaceVariant,
                            )
                        }
                        if (tokensPerSecond != null && tokensPerSecond > 0.0) {
                            LoomText(
                                text = String.format(
                                    "%.1f tok/s · %dms · %s",
                                    tokensPerSecond,
                                    timeToFirstTokenMs ?: 0L,
                                    engineLabel.orEmpty(),
                                ),
                                style = LoomTheme.typography.labelSmall,
                                color = LoomTheme.colors.onSurfaceVariant,
                            )
                        } else if (!engineLabel.isNullOrBlank()) {
                            LoomText(
                                text = engineLabel,
                                style = LoomTheme.typography.labelSmall,
                                color = LoomTheme.colors.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceMessageBubble(
    clipKey: String,
    filePath: String,
    durationMs: Long,
    waveformCsv: String,
    isAssistant: Boolean,
    playbackState: AudioPlaybackUiState,
    onTogglePlay: (String, String) -> Unit,
) {
    val isActiveClip = playbackState.playingKey == clipKey
    val isPlaying = isActiveClip && playbackState.isPlaying
    val progress = if (isActiveClip) playbackState.progress else 0f
    val bars = remember(waveformCsv) { WavFormatHelper.parseWaveformCsv(waveformCsv, targetBars = 28) }
    val activeBarColor = if (isAssistant) LoomTheme.colors.primary else LoomTheme.colors.primary
    val inactiveBarColor = LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.35f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.widthIn(min = 210.dp, max = 300.dp),
    ) {
        LoomIconButton(
            onClick = { onTogglePlay(clipKey, filePath) },
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(LoomTheme.colors.primaryContainer)
                .testTag("play_voice_$clipKey"),
        ) {
            LoomIcon(
                imageVector = if (isPlaying) LoomIcons.Pause else LoomIcons.PlayArrow,
                contentDescription = if (isPlaying) "Pause voice message" else "Play voice message",
                tint = LoomTheme.colors.onPrimaryContainer,
            )
        }

        WaveformBarsCanvas(
            bars = bars,
            progress = progress,
            activeColor = activeBarColor,
            inactiveColor = inactiveBarColor,
            modifier = Modifier
                .weight(1f)
                .height(28.dp),
        )

        LoomText(
            text = formatAudioDurationMs(durationMs),
            style = LoomTheme.typography.labelSmall,
            color = LoomTheme.colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun WaveformBarsCanvas(
    bars: List<Float>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val count = bars.size.coerceAtLeast(1)
        val slotWidth = size.width / count
        val barWidth = (slotWidth * 0.56f).coerceAtLeast(2.dp.toPx())
        val radius = barWidth / 2f
        val minH = 4.dp.toPx()

        for (i in 0 until count) {
            val amp = bars[i].coerceIn(0.08f, 1f)
            val barHeight = (minH + (size.height - minH) * amp).coerceAtMost(size.height)
            val x = i * slotWidth + (slotWidth - barWidth) / 2f
            val y = (size.height - barHeight) / 2f
            val ratio = (i + 0.5f) / count.toFloat()
            val color = if (progress > 0f && ratio <= progress) activeColor else inactiveColor
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
}

private fun formatAudioDurationMs(durationMs: Long): String {
    val totalSec = ((durationMs + 499L) / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

@Composable
private fun EditUserMessageDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(initialText) { mutableStateOf(initialText) }
    LoomAlertDialog(
        onDismissRequest = onDismiss,
        title = { LoomText("Edit Message & Regenerate", style = LoomTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LoomOutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_user_message_input"),
                )
                LoomText(
                    text = "Replies from this turn onward will be replaced cleanly.",
                    style = LoomTheme.typography.bodySmall,
                    color = LoomTheme.colors.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            LoomButton(
                onClick = { onConfirm(draft) },
                enabled = draft.isNotBlank(),
                modifier = Modifier.testTag("confirm_edit_regenerate_button"),
            ) {
                LoomText("Regenerate", style = LoomTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            LoomTextButton(onClick = onDismiss) {
                LoomText("Cancel", style = LoomTheme.typography.labelLarge)
            }
        },
    )
}

@Composable
private fun FormattedAssistantContent(
    content: String,
    enableThinkingMode: Boolean,
    isStreamingRow: Boolean,
    enableSweep: Boolean,
    sweepDurationMs: Int,
    sweepInactiveOpacity: Float,
    chatFontSizeSp: Float,
    chatLineSpacingMultiplier: Float,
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
            LoomSurface(
                onClick = { thoughtExpanded = !thoughtExpanded },
                shape = RoundedCornerShape(12.dp),
                color = LoomTheme.colors.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LoomIcon(
                                imageVector = LoomIcons.Psychology,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = LoomTheme.colors.primary,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            LoomText(
                                text = if (parsed.isThinkingInProgress && isStreamingRow) {
                                    "Thinking..."
                                } else {
                                    "Thought Process"
                                },
                                style = LoomTheme.typography.labelMedium,
                                color = LoomTheme.colors.primary,
                            )
                        }
                        LoomIcon(
                            imageVector = if (thoughtExpanded || autoOpenWhileThinking) {
                                LoomIcons.ExpandLess
                            } else {
                                LoomIcons.ExpandMore
                            },
                            contentDescription = "Toggle thought process",
                            modifier = Modifier.size(18.dp),
                            tint = LoomTheme.colors.onSurfaceVariant,
                        )
                    }
                    AnimatedVisibility(visible = thoughtExpanded || autoOpenWhileThinking) {
                        LoomText(
                            text = parsed.thoughtProcess.orEmpty().ifEmpty { "..." },
                            style = LoomTheme.typography.bodySmall,
                            color = LoomTheme.colors.onSurfaceVariant,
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
                    enableSweep = enableSweep,
                    sweepDurationMs = sweepDurationMs,
                    sweepInactiveOpacity = sweepInactiveOpacity,
                    chatFontSizeSp = chatFontSizeSp,
                    chatLineSpacingMultiplier = chatLineSpacingMultiplier,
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
            LoomSurface(
                shape = CircleShape,
                color = LoomTheme.colors.primaryContainer.copy(alpha = 0.6f),
                modifier = Modifier.size(64.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    LoomIcon(
                        imageVector = LoomIcons.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                        tint = LoomTheme.colors.onPrimaryContainer,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            LoomText(
                text = if (loadedModelName != null) "Ready on device" else "Private, offline AI",
                style = LoomTheme.typography.headlineMedium,
                color = LoomTheme.colors.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            LoomText(
                text = if (loadedModelName != null) {
                    "$loadedModelName is active. Prompts stay 100% local."
                } else if (hasModels) {
                    "Pick a model and engine (LiteRT-LM GPU or llama.cpp) to begin."
                } else {
                    "Import a .litertlm or .gguf model from your device to get started."
                },
                style = LoomTheme.typography.bodyMedium,
                color = LoomTheme.colors.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(20.dp))

            if (loadedModelName == null) {
                LoomFilledTonalButton(
                    onClick = onOpenModels,
                    modifier = Modifier.testTag("empty_select_model_button"),
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = LoomTheme.colors.onSecondaryContainer,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    LoomText(
                        text = if (hasModels) "Choose & Load Model" else "Import Local Model",
                        style = LoomTheme.typography.labelLarge,
                    )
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
                        LoomAssistChip(
                            onClick = { onStarterPrompt(prompt) },
                            label = { LoomText(prompt, style = LoomTheme.typography.labelLarge, maxLines = 1) },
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
    activeModelSupportsAudio: Boolean = false,
    replyInAudioEnabled: Boolean = false,
    onToggleReplyInAudio: () -> Unit = {},
    voiceState: ComposerVoiceState = ComposerVoiceState.Idle,
    playbackState: AudioPlaybackUiState = AudioPlaybackUiState(),
    onSend: () -> Unit,
    onStop: () -> Unit,
    onTriggerLoreUpdate: () -> Unit,
    onMicClick: () -> Unit = {},
    onStopRecording: () -> Unit = {},
    onDiscardVoice: () -> Unit = {},
    onTogglePreviewPlay: (String) -> Unit = {},
    onSendVoice: () -> Unit = {},
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        AnimatedVisibility(visible = activeModelSupportsAudio && voiceState is ComposerVoiceState.Idle) {
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .padding(bottom = 6.dp),
            ) {
                LoomSurface(
                    onClick = onToggleReplyInAudio,
                    shape = RoundedCornerShape(16.dp),
                    color = if (replyInAudioEnabled) {
                        LoomTheme.colors.primaryContainer
                    } else {
                        LoomTheme.colors.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (replyInAudioEnabled) {
                            LoomTheme.colors.primary.copy(alpha = 0.5f)
                        } else {
                            LoomTheme.colors.outlineVariant
                        },
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .testTag("reply_in_audio_toggle"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        LoomIcon(
                            imageVector = if (replyInAudioEnabled) LoomIcons.VolumeUp else LoomIcons.GraphicEq,
                            contentDescription = "Toggle audio replies",
                            modifier = Modifier.size(16.dp),
                            tint = if (replyInAudioEnabled) {
                                LoomTheme.colors.onPrimaryContainer
                            } else {
                                LoomTheme.colors.onSurfaceVariant
                            },
                        )
                        LoomText(
                            text = if (replyInAudioEnabled) "Reply: Audio" else "Reply: Text",
                            style = LoomTheme.typography.labelMedium,
                            color = if (replyInAudioEnabled) {
                                LoomTheme.colors.onPrimaryContainer
                            } else {
                                LoomTheme.colors.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        LoomSurface(
            shape = RoundedCornerShape(28.dp),
            color = LoomTheme.colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp),
        ) {
            val voiceMode = when (voiceState) {
                ComposerVoiceState.Idle -> 0
                is ComposerVoiceState.Recording -> 1
                is ComposerVoiceState.Review -> 2
            }
            var lastRecording by remember { mutableStateOf<ComposerVoiceState.Recording?>(null) }
            var lastReview by remember { mutableStateOf<ComposerVoiceState.Review?>(null) }
            if (voiceState is ComposerVoiceState.Recording) {
                lastRecording = voiceState
            } else if (voiceState is ComposerVoiceState.Review) {
                lastReview = voiceState
            }

            AnimatedContent(targetState = voiceMode, label = "composerVoiceTransition") { mode ->
                when (mode) {
                    0 -> {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            LoomIconButton(
                                onClick = onTriggerLoreUpdate,
                                enabled = !isGenerating && !isUpdatingLore,
                                modifier = Modifier.testTag("composer_lore_update_button"),
                            ) {
                                LoomIcon(
                                    imageVector = LoomIcons.Book,
                                    contentDescription = "Update Lorebook now",
                                    tint = LoomTheme.colors.onSurfaceVariant,
                                )
                            }

                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                            ) {
                                if (inputText.isEmpty()) {
                                    LoomText(
                                        text = if (activeModelSupportsAudio) {
                                            "Message Loom or tap mic"
                                        } else {
                                            "Message Loom (or /lore update)"
                                        },
                                        style = LoomTheme.typography.bodyLarge,
                                        color = LoomTheme.colors.onSurfaceVariant,
                                    )
                                }
                                BasicTextField(
                                    value = inputText,
                                    onValueChange = onInputChange,
                                    textStyle = LoomTheme.typography.bodyLarge.copy(
                                        color = LoomTheme.colors.onSurface,
                                    ),
                                    cursorBrush = SolidColor(LoomTheme.colors.primary),
                                    maxLines = 6,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("chat_input"),
                                )
                            }

                            if (!isGenerating) {
                                LoomIconButton(
                                    onClick = onMicClick,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .alpha(if (activeModelSupportsAudio) 1f else 0.45f)
                                        .testTag("composer_mic_button"),
                                ) {
                                    LoomIcon(
                                        imageVector = LoomIcons.Mic,
                                        contentDescription = if (activeModelSupportsAudio) {
                                            "Record voice message"
                                        } else {
                                            "Voice messages require an audio-capable model"
                                        },
                                        tint = if (activeModelSupportsAudio) {
                                            LoomTheme.colors.primary
                                        } else {
                                            LoomTheme.colors.onSurfaceVariant
                                        },
                                    )
                                }
                            }

                            AnimatedVisibility(visible = isGenerating) {
                                LoomIconButton(
                                    onClick = onStop,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(LoomTheme.colors.errorContainer)
                                        .testTag("stop_button"),
                                ) {
                                    LoomIcon(
                                        imageVector = LoomIcons.Stop,
                                        contentDescription = "Stop generating",
                                        tint = LoomTheme.colors.onErrorContainer,
                                    )
                                }
                            }

                            AnimatedVisibility(visible = !isGenerating) {
                                val canSend = inputText.isNotBlank()
                                LoomIconButton(
                                    onClick = onSend,
                                    enabled = canSend,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (canSend) {
                                                LoomTheme.colors.primary
                                            } else {
                                                LoomTheme.colors.surfaceContainerHighest
                                            }
                                        )
                                        .testTag("send_button"),
                                ) {
                                    LoomIcon(
                                        imageVector = LoomIcons.Send,
                                        contentDescription = "Send message",
                                        tint = if (canSend) {
                                            LoomTheme.colors.onPrimary
                                        } else {
                                            LoomTheme.colors.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }

                    1 -> {
                        val recState = (voiceState as? ComposerVoiceState.Recording) ?: lastRecording ?: ComposerVoiceState.Recording()
                        val pulseTransition = rememberInfiniteTransition(label = "recPulse")
                        val dotAlpha by pulseTransition.animateFloat(
                            initialValue = 0.35f,
                            targetValue = 1.0f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(550, easing = FastOutSlowInEasing),
                                repeatMode = RepeatMode.Reverse,
                            ),
                            label = "recDotAlpha",
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            LoomIconButton(
                                onClick = onDiscardVoice,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("discard_recording_button"),
                            ) {
                                LoomIcon(
                                    imageVector = LoomIcons.Close,
                                    contentDescription = "Cancel recording",
                                    tint = LoomTheme.colors.onSurfaceVariant,
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .alpha(dotAlpha)
                                    .background(LoomTheme.colors.error)
                            )

                            LoomText(
                                text = formatAudioDurationMs(recState.elapsedMs),
                                style = LoomTheme.typography.labelLarge,
                                color = LoomTheme.colors.onSurface,
                            )

                            val liveBars = remember(recState.waveformBars) {
                                val src = recState.waveformBars
                                if (src.isEmpty()) List(26) { 0.14f }
                                else if (src.size >= 26) src.takeLast(26)
                                else List(26 - src.size) { 0.12f } + src
                            }
                            WaveformBarsCanvas(
                                bars = liveBars,
                                progress = 1f,
                                activeColor = LoomTheme.colors.primary,
                                inactiveColor = LoomTheme.colors.primary.copy(alpha = 0.35f),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .testTag("recording_waveform"),
                            )

                            LoomIconButton(
                                onClick = onStopRecording,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(LoomTheme.colors.errorContainer)
                                    .testTag("stop_recording_button"),
                            ) {
                                LoomIcon(
                                    imageVector = LoomIcons.Stop,
                                    contentDescription = "Stop recording",
                                    tint = LoomTheme.colors.onErrorContainer,
                                )
                            }
                        }
                    }

                    else -> {
                        val revState = (voiceState as? ComposerVoiceState.Review) ?: lastReview
                        if (revState != null) {
                            val previewKey = "composer_preview"
                            val isPreviewPlaying = playbackState.playingKey == previewKey && playbackState.isPlaying
                            val previewProgress = if (playbackState.playingKey == previewKey) playbackState.progress else 0f
                            val reviewBars = remember(revState.clip.waveformCsv) {
                                WavFormatHelper.parseWaveformCsv(revState.clip.waveformCsv, targetBars = 24)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                LoomIconButton(
                                    onClick = { onTogglePreviewPlay(revState.clip.filePath) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(LoomTheme.colors.primaryContainer)
                                        .testTag("preview_voice_play_button"),
                                ) {
                                    LoomIcon(
                                        imageVector = if (isPreviewPlaying) LoomIcons.Pause else LoomIcons.PlayArrow,
                                        contentDescription = if (isPreviewPlaying) "Pause preview" else "Play preview",
                                        tint = LoomTheme.colors.onPrimaryContainer,
                                    )
                                }

                                WaveformBarsCanvas(
                                    bars = reviewBars,
                                    progress = previewProgress,
                                    activeColor = LoomTheme.colors.primary,
                                    inactiveColor = LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(28.dp),
                                )

                                LoomText(
                                    text = formatAudioDurationMs(revState.clip.durationMs),
                                    style = LoomTheme.typography.labelSmall,
                                    color = LoomTheme.colors.onSurfaceVariant,
                                )

                                LoomIconButton(
                                    onClick = onDiscardVoice,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("discard_voice_button"),
                                ) {
                                    LoomIcon(
                                        imageVector = LoomIcons.Delete,
                                        contentDescription = "Discard recorded voice clip",
                                        tint = LoomTheme.colors.error,
                                    )
                                }

                                LoomIconButton(
                                    onClick = onSendVoice,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(LoomTheme.colors.primary)
                                        .testTag("send_voice_button"),
                                ) {
                                    LoomIcon(
                                        imageVector = LoomIcons.Send,
                                        contentDescription = "Send voice message",
                                        tint = LoomTheme.colors.onPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
