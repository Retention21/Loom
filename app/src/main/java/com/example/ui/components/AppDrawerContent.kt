package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ConversationEntity

@Composable
fun AppDrawerContent(
    conversations: List<ConversationEntity>,
    activeConversationId: Long?,
    onNewChat: () -> Unit,
    onSelectConversation: (Long) -> Unit,
    onDeleteConversation: (Long) -> Unit,
    onOpenModels: () -> Unit,
    onOpenTuning: () -> Unit,
    onOpenLorebook: () -> Unit,
    onOpenBenchmark: () -> Unit = {},
    onOpenTechnicalLogs: () -> Unit,
) {
    ModalDrawerSheet(
        modifier = Modifier.width(300.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp, vertical = 16.dp),
        ) {
            Text(
                text = "Loom",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )

            NavigationDrawerItem(
                label = { Text("New Chat") },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                selected = false,
                onClick = onNewChat,
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
            )

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Conversations",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(conversations, key = { it.id }) { conv ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NavigationDrawerItem(
                            label = {
                                Text(
                                    text = conv.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            icon = {
                                Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null)
                            },
                            selected = conv.id == activeConversationId,
                            onClick = { onSelectConversation(conv.id) },
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { onDeleteConversation(conv.id) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete chat ${conv.title}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            NavigationDrawerItem(
                label = { Text("Models & Engine") },
                icon = { Icon(Icons.Default.Memory, contentDescription = null) },
                selected = false,
                onClick = onOpenModels,
            )
            NavigationDrawerItem(
                label = { Text("Lorebook & Rules") },
                icon = { Icon(Icons.Outlined.AutoStories, contentDescription = null) },
                selected = false,
                onClick = onOpenLorebook,
            )
            NavigationDrawerItem(
                label = { Text("Tuning & Theme") },
                icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                selected = false,
                onClick = onOpenTuning,
            )
            NavigationDrawerItem(
                label = { Text("Benchmarking Suite") },
                icon = { Icon(Icons.Outlined.Speed, contentDescription = null) },
                selected = false,
                onClick = onOpenBenchmark,
                modifier = Modifier.testTag("drawer_benchmark_item"),
            )
            NavigationDrawerItem(
                label = { Text("Technical Logs") },
                icon = { Icon(Icons.Outlined.Terminal, contentDescription = null) },
                selected = false,
                onClick = onOpenTechnicalLogs,
                modifier = Modifier.testTag("drawer_technical_logs_item"),
            )
        }
    }
}
