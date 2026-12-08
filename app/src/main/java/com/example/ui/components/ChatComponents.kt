package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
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
import com.example.data.local.ChatMessageEntity
import com.example.data.model.FallbackCategory
import com.example.data.model.FallbackNoticeEvent
import com.example.data.model.InferenceTelemetry
import com.example.data.model.MessageRole
import com.example.llm.ActiveModelState
import com.example.llm.ThoughtParser
import com.example.ui.theme.LoomTheme
import kotlinx.coroutines.delay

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
                modelState.contextOccupancy?.let { (curPos, cap) ->
                    LoomText(
                        text = "· $curPos/$cap ctx",
                        style = LoomTheme.typography.labelSmall,
                        color = if (cap > 0 && curPos.toFloat() / cap >= 0.78f) {
                            LoomTheme.colors.error
                        } else {
                            LoomTheme.colors.onSurfaceVariant
                        },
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

@Composable
fun FallbackNoticeBanner(
    notices: List<FallbackNoticeEvent>,
    modifier: Modifier = Modifier,
) {
    if (notices.isEmpty()) return
    var showDetailsDialog by remember { mutableStateOf(false) }

    val primary = notices.first()
    val hasHardwareOrKernelFallback = notices.any {
        it.category == FallbackCategory.BACKEND ||
            it.category == FallbackCategory.KERNEL ||
            it.category == FallbackCategory.ATTENTION
    }
    val containerColor = if (hasHardwareOrKernelFallback) {
        LoomTheme.colors.errorContainer.copy(alpha = 0.78f)
    } else {
        LoomTheme.colors.tertiaryContainer.copy(alpha = 0.78f)
    }
    val contentColor = if (hasHardwareOrKernelFallback) {
        LoomTheme.colors.onErrorContainer
    } else {
        LoomTheme.colors.onTertiaryContainer
    }

    LoomSurface(
        onClick = { showDetailsDialog = true },
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 40.dp)
            .testTag("fallback_status_pill"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                LoomIcon(
                    imageVector = LoomIcons.Info,
                    contentDescription = "Active runtime fallback notice",
                    modifier = Modifier.size(16.dp),
                    tint = contentColor,
                )
                Spacer(modifier = Modifier.width(8.dp))
                val summaryText = if (notices.size == 1) {
                    "Fallback: ${primary.title}"
                } else {
                    "Fallback (${notices.size}): ${notices.joinToString(" · ") { it.category.shortLabel }}"
                }
                LoomText(
                    text = summaryText,
                    style = LoomTheme.typography.labelMedium,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            LoomText(
                text = "Details",
                style = LoomTheme.typography.labelSmall,
                color = contentColor,
            )
        }
    }

    if (showDetailsDialog) {
        LoomAlertDialog(
            onDismissRequest = { showDetailsDialog = false },
            title = { LoomText("Active Fallbacks (${notices.size})", style = LoomTheme.typography.titleLarge) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    notices.forEach { notice ->
                        LoomSurface(
                            shape = RoundedCornerShape(12.dp),
                            color = LoomTheme.colors.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(10.dp),
                            ) {
                                LoomText(
                                    text = "${notice.category.shortLabel} · ${notice.title}",
                                    style = LoomTheme.typography.labelLarge,
                                    color = LoomTheme.colors.primary,
                                )
                                LoomText(
                                    text = notice.detail,
                                    style = LoomTheme.typography.bodySmall,
                                    color = LoomTheme.colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                LoomTextButton(onClick = { showDetailsDialog = false }) {
                    LoomText("Close", style = LoomTheme.typography.labelLarge)
                }
            },
        )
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
    @Suppress("DEPRECATION")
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
                    LoomText(
                        text = content,
                        style = LoomTheme.typography.bodyLarge.copy(
                            fontSize = chatFontSizeSp.sp,
                            lineHeight = (chatFontSizeSp * chatLineSpacingMultiplier).sp,
                        ),
                        color = LoomTheme.colors.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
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
    onSend: () -> Unit,
    onStop: () -> Unit,
    onTriggerLoreUpdate: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        LoomSurface(
            shape = RoundedCornerShape(28.dp),
            color = LoomTheme.colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp),
        ) {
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
                            text = "Message Loom (or /lore update)",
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
    }
}
