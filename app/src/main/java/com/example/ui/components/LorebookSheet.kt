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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.example.ui.theme.MonoCodeStyle
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    var editingEntry by remember { mutableStateOf<LorebookEntryEntity?>(null) }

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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Lorebook Memory", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = if (activeLoreModel != null) {
                            "Updater: ${activeLoreModel.displayName}"
                        } else {
                            "No dedicated Lorebook model assigned"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = onTriggerUpdateNow,
                    enabled = !isUpdatingLorebook && activeConversationId != null,
                    modifier = Modifier.testTag("manual_lore_update_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isUpdatingLorebook) "Updating..." else "Update Now")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf("Entries (${entries.size})", "Rules & Schedule").forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = 2),
                    ) {
                        Text(label)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (selectedTab == 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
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
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Lorebook Entry")
                    }

                    if (entries.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "No lore entries yet. They populate automatically every ${tuning.lorebookAutoIntervalN} turns, when the app closes, or when you trigger an update.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(entry.title, style = MaterialTheme.typography.titleSmall)
                    if (entry.keywords.isNotBlank()) {
                        Text(
                            text = "Triggers: ${entry.keywords}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(onClick = { onTogglePinned(!entry.isPinned) }) {
                    Icon(
                        imageVector = if (entry.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (entry.isPinned) "Unpin entry" else "Always inject entry",
                        tint = if (entry.isPinned) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit entry")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete entry")
                }
                Switch(checked = entry.isEnabled, onCheckedChange = onToggleEnabled)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = entry.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            Text(
                text = "Auto-Update Every N Turns: ${tuning.lorebookAutoIntervalN} turns",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = "Also triggers cleanly when closing/backgrounding the app or via '/lore update'.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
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
            Text(
                text = "Prompt Lore Injection Budget: ${tuning.lorebookTokenBudget} tokens",
                style = MaterialTheme.typography.labelLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(128, 256, 384, 512).forEach { budget ->
                    FilterChip(
                        selected = tuning.lorebookTokenBudget == budget,
                        onClick = { onUpdateBudget(budget) },
                        label = { Text("$budget") },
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
                Text("Editable Lorebook Model Rules", style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = onResetRules) {
                    Text("Reset Default")
                }
            }
            OutlinedTextField(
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
            Text(
                text = "Concise rules keep the dedicated small Lorebook model fast and deterministic.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "New Lore Entry" else "Edit Lore Entry") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title / Entity") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = keywords,
                    onValueChange = { keywords = it },
                    label = { Text("Trigger Keywords (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Concise Fact") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Global across all chats", modifier = Modifier.weight(1f))
                    Switch(checked = isGlobal, onCheckedChange = { isGlobal = it })
                }
            }
        },
        confirmButton = {
            Button(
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
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
