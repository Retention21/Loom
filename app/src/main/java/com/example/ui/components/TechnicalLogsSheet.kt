package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.llm.TechnicalLogCategory
import com.example.llm.TechnicalLogEntry
import com.example.llm.TechnicalLogLevel
import com.example.llm.TechnicalLogManager
import com.example.ui.theme.LoomTheme
import com.example.ui.theme.MonoCodeStyle
import kotlinx.coroutines.delay

@Composable
fun TechnicalLogsSheet(
    onDismiss: () -> Unit,
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val allLogs by TechnicalLogManager.logs.collectAsStateWithLifecycle()

    var selectedCategory by rememberSaveable { mutableStateOf(TechnicalLogCategory.ALL) }
    var errorsOnly by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var expandedLogIds by remember { mutableStateOf(setOf<Long>()) }
    var copyNoticeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(copyNoticeVisible) {
        if (copyNoticeVisible) {
            delay(2200)
            copyNoticeVisible = false
        }
    }

    val filteredLogs = remember(allLogs, selectedCategory, errorsOnly, searchQuery) {
        allLogs.filter { entry ->
            val matchesCategory = (selectedCategory == TechnicalLogCategory.ALL || entry.category == selectedCategory)
            val matchesLevel = !errorsOnly || entry.level == TechnicalLogLevel.ERROR
            val matchesQuery = searchQuery.isBlank() ||
                entry.message.contains(searchQuery, ignoreCase = true) ||
                entry.tag.contains(searchQuery, ignoreCase = true) ||
                (entry.details?.contains(searchQuery, ignoreCase = true) == true)
            matchesCategory && matchesLevel && matchesQuery
        }
    }

    val errorCount = remember(allLogs) { allLogs.count { it.level == TechnicalLogLevel.ERROR } }
    val nativeCount = remember(allLogs) { allLogs.count { it.category == TechnicalLogCategory.NATIVE } }
    val inferenceCount = remember(allLogs) { allLogs.count { it.category == TechnicalLogCategory.INFERENCE } }
    val storageCount = remember(allLogs) { allLogs.count { it.category == TechnicalLogCategory.STORAGE } }

    LoomModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("technical_logs_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Terminal,
                        contentDescription = null,
                        tint = LoomTheme.colors.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        LoomText(
                            text = "Technical Runtime Logs",
                            style = LoomTheme.typography.titleMedium,
                        )
                        LoomText(
                            text = "${filteredLogs.size} of ${allLogs.size} events",
                            style = LoomTheme.typography.labelSmall,
                            color = LoomTheme.colors.onSurfaceVariant,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    LoomIconButton(
                        onClick = {
                            val text = TechnicalLogManager.exportPlainText(selectedCategory)
                            clipboard.setText(AnnotatedString(text))
                            copyNoticeVisible = true
                        },
                        modifier = Modifier.testTag("copy_logs_button"),
                    ) {
                        LoomIcon(
                            imageVector = LoomIcons.ContentCopy,
                            contentDescription = "Copy logs",
                            tint = LoomTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    LoomIconButton(
                        onClick = { TechnicalLogManager.clear() },
                        modifier = Modifier.testTag("clear_logs_button"),
                    ) {
                        LoomIcon(
                            imageVector = LoomIcons.Delete,
                            contentDescription = "Clear logs",
                            tint = LoomTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(visible = copyNoticeVisible) {
                LoomSurface(
                    color = LoomTheme.colors.primaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        LoomIcon(
                            imageVector = LoomIcons.Check,
                            contentDescription = null,
                            tint = LoomTheme.colors.onPrimaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LoomText(
                            text = "Logs copied to clipboard (${filteredLogs.size} entries)",
                            style = LoomTheme.typography.labelMedium,
                            color = LoomTheme.colors.onPrimaryContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LoomOutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_logs_input"),
                placeholder = "Filter tags, kernels, errors, mmap...",
                leadingIcon = {
                    LoomIcon(
                        imageVector = LoomIcons.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = LoomTheme.colors.onSurfaceVariant,
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        LoomIconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(36.dp)) {
                            LoomIcon(
                                imageVector = LoomIcons.Close,
                                contentDescription = "Clear search",
                                modifier = Modifier.size(16.dp),
                                tint = LoomTheme.colors.onSurfaceVariant,
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LoomFilterChip(
                    selected = selectedCategory == TechnicalLogCategory.ALL && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.ALL
                        errorsOnly = false
                    },
                    label = { LoomText("All (${allLogs.size})", style = LoomTheme.typography.labelMedium) },
                )

                LoomFilterChip(
                    selected = selectedCategory == TechnicalLogCategory.NATIVE && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.NATIVE
                        errorsOnly = false
                    },
                    label = { LoomText("Native & Kernels ($nativeCount)", style = LoomTheme.typography.labelMedium) },
                )

                LoomFilterChip(
                    selected = selectedCategory == TechnicalLogCategory.INFERENCE && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.INFERENCE
                        errorsOnly = false
                    },
                    label = { LoomText("Inference ($inferenceCount)", style = LoomTheme.typography.labelMedium) },
                )

                LoomFilterChip(
                    selected = selectedCategory == TechnicalLogCategory.STORAGE && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.STORAGE
                        errorsOnly = false
                    },
                    label = { LoomText("Storage & MMAP ($storageCount)", style = LoomTheme.typography.labelMedium) },
                )

                LoomFilterChip(
                    selected = errorsOnly,
                    onClick = { errorsOnly = !errorsOnly },
                    label = { LoomText("Errors ($errorCount)", style = LoomTheme.typography.labelMedium) },
                    selectedContainerColor = if (errorCount > 0) {
                        LoomTheme.colors.errorContainer
                    } else {
                        LoomTheme.colors.primaryContainer
                    },
                    selectedContentColor = if (errorCount > 0) {
                        LoomTheme.colors.onErrorContainer
                    } else {
                        LoomTheme.colors.onPrimaryContainer
                    },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            LoomHorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            if (filteredLogs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp),
                    ) {
                        LoomIcon(
                            imageVector = LoomIcons.Info,
                            contentDescription = null,
                            tint = LoomTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LoomText(
                            text = if (allLogs.isEmpty()) {
                                "No technical log entries recorded yet.\nNative kernel dispatches and inference events appear here in real-time."
                            } else {
                                "No log entries match the current filter."
                            },
                            style = LoomTheme.typography.bodyMedium,
                            color = LoomTheme.colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filteredLogs, key = { it.id }) { entry ->
                        val isExpanded = expandedLogIds.contains(entry.id)
                        LogEntryCard(
                            entry = entry,
                            isExpanded = isExpanded,
                            onToggleExpand = {
                                expandedLogIds = if (isExpanded) {
                                    expandedLogIds - entry.id
                                } else {
                                    expandedLogIds + entry.id
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogEntryCard(
    entry: TechnicalLogEntry,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val levelContainerColor = when (entry.level) {
        TechnicalLogLevel.ERROR -> LoomTheme.colors.errorContainer
        TechnicalLogLevel.WARN -> LoomTheme.colors.tertiaryContainer
        TechnicalLogLevel.INFO -> LoomTheme.colors.primaryContainer
        TechnicalLogLevel.DEBUG -> LoomTheme.colors.surfaceContainerHigh
    }
    val levelContentColor = when (entry.level) {
        TechnicalLogLevel.ERROR -> LoomTheme.colors.onErrorContainer
        TechnicalLogLevel.WARN -> LoomTheme.colors.onTertiaryContainer
        TechnicalLogLevel.INFO -> LoomTheme.colors.onPrimaryContainer
        TechnicalLogLevel.DEBUG -> LoomTheme.colors.onSurfaceVariant
    }

    LoomSurface(
        shape = RoundedCornerShape(10.dp),
        color = LoomTheme.colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    LoomSurface(
                        color = levelContainerColor,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        LoomText(
                            text = entry.level.shortLabel,
                            style = LoomTheme.typography.labelSmall,
                            color = levelContentColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    LoomText(
                        text = "[${entry.tag}]",
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.primary,
                        fontWeight = FontWeight.SemiBold,
                    )

                    Spacer(modifier = Modifier.width(6.dp))

                    LoomText(
                        text = "· ${entry.category.displayName}",
                        style = LoomTheme.typography.labelSmall,
                        color = LoomTheme.colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                LoomText(
                    text = entry.formatTime(),
                    style = LoomTheme.typography.labelSmall,
                    color = LoomTheme.colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            LoomText(
                text = entry.message,
                style = LoomTheme.typography.bodyMedium,
                color = LoomTheme.colors.onSurface,
            )

            if (!entry.details.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                LoomSurface(
                    onClick = onToggleExpand,
                    shape = RoundedCornerShape(6.dp),
                    color = LoomTheme.colors.surfaceContainerHigh,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        LoomText(
                            text = if (isExpanded) "Hide Details" else "View Details",
                            style = LoomTheme.typography.labelSmall,
                            color = LoomTheme.colors.primary,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        LoomIcon(
                            imageVector = if (isExpanded) LoomIcons.ExpandLess else LoomIcons.ExpandMore,
                            contentDescription = null,
                            tint = LoomTheme.colors.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                AnimatedVisibility(
                    visible = isExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(modifier = Modifier.padding(top = 6.dp)) {
                        SelectionContainer {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        color = LoomTheme.colors.surfaceContainerHighest,
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .padding(8.dp),
                            ) {
                                LoomText(
                                    text = entry.details,
                                    style = MonoCodeStyle,
                                    color = LoomTheme.colors.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
