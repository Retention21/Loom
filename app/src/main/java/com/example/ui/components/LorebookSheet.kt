package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.ImportedModelEntity
import com.example.data.local.LorebookEntryEntity
import com.example.data.model.InferenceTuningConfig
import com.example.ui.theme.LoomTheme
import com.example.ui.theme.MonoCodeStyle
import kotlin.math.roundToInt

@Composable
fun LorebookSheet(
    entries: List<LorebookEntryEntity>,
    activeConversationId: Long?,
    activeLoreModel: ImportedModelEntity?,
    tuning: InferenceTuningConfig,
    isUpdatingLorebook: Boolean,
    onDismiss: () -> Unit,
    onTriggerUpdateNow: () -> Unit,
    onSaveEntry: (LorebookEntryEntity) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onSaveRules: (String) -> Unit,
    onResetRules: () -> Unit,
    onUpdateIntervalN: (Int) -> Unit,
    onUpdateBudget: (Int) -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var editingEntry by remember { mutableStateOf<LorebookEntryEntity?>(null) }

    LoomModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    LoomText("Lorebook Memory", style = LoomTheme.typography.titleLarge)
                    LoomText(
                        text = if (activeLoreModel != null) {
                            "Updater: ${activeLoreModel.displayName}"
                        } else {
                            "Updater: Active Chat model (auto-fallback)"
                        },
                        style = LoomTheme.typography.bodySmall,
                        color = LoomTheme.colors.onSurfaceVariant,
                    )
                }
                LoomButton(
                    onClick = onTriggerUpdateNow,
                    enabled = !isUpdatingLorebook && activeConversationId != null,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("manual_lore_update_button"),
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    LoomText(
                        text = if (isUpdatingLorebook) "Updating..." else "Update Now",
                        style = LoomTheme.typography.labelLarge,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LoomSegmentedRow(
                items = listOf("Entries (${entries.size})", "Rules & Schedule"),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (selectedTab == 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LoomOutlinedButton(
                        onClick = {
                            editingEntry = LorebookEntryEntity(
                                conversationId = activeConversationId,
                                title = "",
                                keywords = "",
                                content = "",
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_lore_entry_button"),
                    ) {
                        LoomIcon(
                            imageVector = LoomIcons.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = LoomTheme.colors.primary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        LoomText("Add Lorebook Entry", style = LoomTheme.typography.labelLarge)
                    }

                    if (entries.isEmpty()) {
                        LoomSurface(
                            shape = RoundedCornerShape(14.dp),
                            color = LoomTheme.colors.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            LoomText(
                                text = "No lore entries yet. They populate automatically every ${tuning.lorebookAutoIntervalN} turns, when the app closes, or when you trigger an update.",
                                style = LoomTheme.typography.bodySmall,
                                color = LoomTheme.colors.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    } else {
                        entries.forEach { entry ->
                            LorebookEntryCard(
                                entry = entry,
                                onToggleEnabled = { enabled ->
                                    onSaveEntry(entry.copy(isEnabled = enabled))
                                },
                                onTogglePinned = { pinned ->
                                    onSaveEntry(entry.copy(isPinned = pinned))
                                },
                                onEdit = { editingEntry = entry },
                                onDelete = { onDeleteEntry(entry.id) },
                            )
                        }
                    }
                }
            } else {
                LorebookRulesTab(
                    tuning = tuning,
                    onSaveRules = onSaveRules,
                    onResetRules = onResetRules,
                    onUpdateIntervalN = onUpdateIntervalN,
                    onUpdateBudget = onUpdateBudget,
                )
            }
        }
    }

    editingEntry?.let { entry ->
        LorebookEntryEditorDialog(
            initial = entry,
            activeConversationId = activeConversationId,
            onDismiss = { editingEntry = null },
            onSave = { updated ->
                onSaveEntry(updated)
                editingEntry = null
            },
        )
    }
}

@Composable
private fun LorebookEntryCard(
    entry: LorebookEntryEntity,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePinned: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    LoomSurface(
        shape = RoundedCornerShape(14.dp),
        color = LoomTheme.colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    LoomText(entry.title, style = LoomTheme.typography.titleSmall)
                    if (entry.keywords.isNotBlank()) {
                        LoomText(
                            text = "Triggers: ${entry.keywords}",
                            style = LoomTheme.typography.labelSmall,
                            color = LoomTheme.colors.primary,
                        )
                    }
                }
                LoomIconButton(onClick = { onTogglePinned(!entry.isPinned) }) {
                    LoomIcon(
                        imageVector = if (entry.isPinned) LoomIcons.PushPin else LoomIcons.PushPinOutlined,
                        contentDescription = if (entry.isPinned) "Unpin entry" else "Always inject entry",
                        modifier = Modifier.size(18.dp),
                        tint = if (entry.isPinned) {
                            LoomTheme.colors.primary
                        } else {
                            LoomTheme.colors.onSurfaceVariant
                        },
                    )
                }
                LoomIconButton(onClick = onEdit) {
                    LoomIcon(
                        imageVector = LoomIcons.Edit,
                        contentDescription = "Edit entry",
                        modifier = Modifier.size(18.dp),
                        tint = LoomTheme.colors.onSurfaceVariant,
                    )
                }
                LoomIconButton(onClick = onDelete) {
                    LoomIcon(
                        imageVector = LoomIcons.Delete,
                        contentDescription = "Delete entry",
                        modifier = Modifier.size(18.dp),
                        tint = LoomTheme.colors.onSurfaceVariant,
                    )
                }
                LoomSwitch(checked = entry.isEnabled, onCheckedChange = onToggleEnabled)
            }
            Spacer(modifier = Modifier.height(4.dp))
            LoomText(
                text = entry.content,
                style = LoomTheme.typography.bodyMedium,
                color = LoomTheme.colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LorebookRulesTab(
    tuning: InferenceTuningConfig,
    onSaveRules: (String) -> Unit,
    onResetRules: () -> Unit,
    onUpdateIntervalN: (Int) -> Unit,
    onUpdateBudget: (Int) -> Unit,
) {
    var rulesDraft by remember(tuning.lorebookRulesPrompt) {
        mutableStateOf(tuning.lorebookRulesPrompt)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            LoomText(
                text = "Auto-Update Every N Turns: ${tuning.lorebookAutoIntervalN} turns",
                style = LoomTheme.typography.labelLarge,
            )
            LoomText(
                text = "Also triggers cleanly when closing/backgrounding the app or via '/lore update'.",
                style = LoomTheme.typography.bodySmall,
                color = LoomTheme.colors.onSurfaceVariant,
            )
            LoomSlider(
                value = tuning.lorebookAutoIntervalN.toFloat().coerceIn(5f, 100f),
                onValueChange = { raw ->
                    val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(5, 100)
                    onUpdateIntervalN(snapped)
                },
                valueRange = 5f..100f,
                steps = 18,
                modifier = Modifier.testTag("lorebook_interval_slider"),
            )
        }

        Column {
            LoomText(
                text = "Prompt Lore Injection Budget: ${tuning.lorebookTokenBudget} tokens",
                style = LoomTheme.typography.labelLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(128, 256, 384, 512).forEach { budget ->
                    LoomFilterChip(
                        selected = tuning.lorebookTokenBudget == budget,
                        onClick = { onUpdateBudget(budget) },
                        label = { LoomText("$budget", style = LoomTheme.typography.labelMedium) },
                    )
                }
            }
        }

        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LoomText("Editable Lorebook Model Rules", style = LoomTheme.typography.labelLarge)
                LoomTextButton(onClick = onResetRules) {
                    LoomText("Reset Default", style = LoomTheme.typography.labelLarge)
                }
            }
            LoomOutlinedTextField(
                value = rulesDraft,
                onValueChange = {
                    rulesDraft = it
                    onSaveRules(it)
                },
                textStyle = MonoCodeStyle,
                minLines = 5,
                maxLines = 10,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lorebook_rules_input"),
            )
            Spacer(modifier = Modifier.height(4.dp))
            LoomText(
                text = "Concise rules keep Lorebook extraction fast whether using a dedicated Lorebook model or active Chat-model fallback.",
                style = LoomTheme.typography.bodySmall,
                color = LoomTheme.colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LorebookEntryEditorDialog(
    initial: LorebookEntryEntity,
    activeConversationId: Long?,
    onDismiss: () -> Unit,
    onSave: (LorebookEntryEntity) -> Unit,
) {
    var title by remember { mutableStateOf(initial.title) }
    var keywords by remember { mutableStateOf(initial.keywords) }
    var content by remember { mutableStateOf(initial.content) }
    var isGlobal by remember { mutableStateOf(initial.conversationId == null) }

    LoomAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            LoomText(
                text = if (initial.id == 0L) "New Lore Entry" else "Edit Lore Entry",
                style = LoomTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LoomOutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = "Title / Entity",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LoomOutlinedTextField(
                    value = keywords,
                    onValueChange = { keywords = it },
                    label = "Trigger Keywords (comma-separated)",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LoomOutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = "Concise Fact",
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LoomText(
                        text = "Global across all chats",
                        style = LoomTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    LoomSwitch(checked = isGlobal, onCheckedChange = { isGlobal = it })
                }
            }
        },
        confirmButton = {
            LoomButton(
                onClick = {
                    onSave(
                        initial.copy(
                            title = title.trim(),
                            keywords = keywords.trim(),
                            content = content.trim(),
                            conversationId = if (isGlobal) null else activeConversationId,
                        )
                    )
                },
                enabled = title.isNotBlank() && content.isNotBlank(),
            ) {
                LoomText("Save", style = LoomTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            LoomTextButton(onClick = onDismiss) {
                LoomText("Cancel", style = LoomTheme.typography.labelLarge)
            }
        },
    )
}
