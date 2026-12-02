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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.llm.TechnicalLogCategory
import com.example.llm.TechnicalLogEntry
import com.example.llm.TechnicalLogLevel
import com.example.llm.TechnicalLogManager
import com.example.ui.theme.MonoCodeStyle
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TechnicalLogsSheet(
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("technical_logs_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            // Header Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Technical Runtime Logs",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "${filteredLogs.size} of ${allLogs.size} events",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val text = TechnicalLogManager.exportPlainText(selectedCategory)
                            clipboard.setText(AnnotatedString(text))
                            copyNoticeVisible = true
                        },
                        modifier = Modifier.testTag("copy_logs_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy logs",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    IconButton(
                        onClick = { TechnicalLogManager.clear() },
                        modifier = Modifier.testTag("clear_logs_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Clear logs",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = copyNoticeVisible) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Logs copied to clipboard (${filteredLogs.size} entries)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_logs_input"),
                placeholder = { Text("Filter tags, kernels, errors, mmap...", style = MaterialTheme.typography.bodySmall) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear search",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Category Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedCategory == TechnicalLogCategory.ALL && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.ALL
                        errorsOnly = false
                    },
                    label = { Text("All (${allLogs.size})") },
                )

                FilterChip(
                    selected = selectedCategory == TechnicalLogCategory.NATIVE && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.NATIVE
                        errorsOnly = false
                    },
                    label = { Text("Native & Kernels ($nativeCount)") },
                )

                FilterChip(
                    selected = selectedCategory == TechnicalLogCategory.INFERENCE && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.INFERENCE
                        errorsOnly = false
                    },
                    label = { Text("Inference ($inferenceCount)") },
                )

                FilterChip(
                    selected = selectedCategory == TechnicalLogCategory.STORAGE && !errorsOnly,
                    onClick = {
                        selectedCategory = TechnicalLogCategory.STORAGE
                        errorsOnly = false
                    },
                    label = { Text("Storage & MMAP ($storageCount)") },
                )

                FilterChip(
                    selected = errorsOnly,
                    onClick = {
                        errorsOnly = !errorsOnly
                    },
                    label = { Text("Errors ($errorCount)") },
                    colors = if (errorCount > 0) {
                        FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    } else {
                        FilterChipDefaults.filterChipColors()
                    },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            // Log entries list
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
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (allLogs.isEmpty()) {
                                "No technical log entries recorded yet.\nNative kernel dispatches and inference events appear here in real-time."
                            } else {
                                "No log entries match the current filter."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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
        TechnicalLogLevel.ERROR -> MaterialTheme.colorScheme.errorContainer
        TechnicalLogLevel.WARN -> MaterialTheme.colorScheme.tertiaryContainer
        TechnicalLogLevel.INFO -> MaterialTheme.colorScheme.primaryContainer
        TechnicalLogLevel.DEBUG -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val levelContentColor = when (entry.level) {
        TechnicalLogLevel.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        TechnicalLogLevel.WARN -> MaterialTheme.colorScheme.onTertiaryContainer
        TechnicalLogLevel.INFO -> MaterialTheme.colorScheme.onPrimaryContainer
        TechnicalLogLevel.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            // Header Row: Level badge, Category, Tag, Timestamp
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    // Level badge
                    Surface(
                        color = levelContainerColor,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = entry.level.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = levelContentColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // Tag badge
                    Text(
                        text = "[${entry.tag}]",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )

                    Spacer(modifier = Modifier.width(6.dp))

                    Text(
                        text = "· ${entry.category.displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Timestamp
                Text(
                    text = entry.formatTime(),
                    style = MonoCodeStyle.copy(fontSize = androidx.compose.ui.unit.TextUnit.Unspecified),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Main Message
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            // Optional Details block
            if (!entry.details.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth(),
                ) {
                    Surface(
                        onClick = onToggleExpand,
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = if (isExpanded) "Hide Details" else "View Details",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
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
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .padding(8.dp),
                            ) {
                                Text(
                                    text = entry.details,
                                    style = MonoCodeStyle,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
