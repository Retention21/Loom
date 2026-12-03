package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ConversationEntity
import com.example.ui.theme.LoomTheme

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
    LoomSurface(
        shape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp),
        color = LoomTheme.colors.surfaceContainerLow,
        contentColor = LoomTheme.colors.onSurface,
        modifier = Modifier
            .width(300.dp)
            .fillMaxHeight(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp, vertical = 16.dp),
        ) {
            LoomText(
                text = "Loom",
                style = LoomTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )

            DrawerActionRow(
                label = "New Chat",
                icon = LoomIcons.Add,
                selected = false,
                onClick = onNewChat,
            )

            Spacer(modifier = Modifier.height(8.dp))
            LoomHorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            LoomText(
                text = "Conversations",
                style = LoomTheme.typography.labelMedium,
                color = LoomTheme.colors.onSurfaceVariant,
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
                        DrawerActionRow(
                            label = conv.title,
                            icon = LoomIcons.ChatBubbleOutline,
                            selected = conv.id == activeConversationId,
                            onClick = { onSelectConversation(conv.id) },
                            modifier = Modifier.weight(1f),
                        )
                        LoomIconButton(onClick = { onDeleteConversation(conv.id) }) {
                            LoomIcon(
                                imageVector = LoomIcons.Delete,
                                contentDescription = "Delete chat ${conv.title}",
                                tint = LoomTheme.colors.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            LoomHorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            DrawerActionRow(
                label = "Models & Engine",
                icon = LoomIcons.Memory,
                selected = false,
                onClick = onOpenModels,
            )
            DrawerActionRow(
                label = "Lorebook & Rules",
                icon = LoomIcons.AutoStories,
                selected = false,
                onClick = onOpenLorebook,
            )
            DrawerActionRow(
                label = "Tuning & Theme",
                icon = LoomIcons.Tune,
                selected = false,
                onClick = onOpenTuning,
            )
            DrawerActionRow(
                label = "Benchmarking Suite",
                icon = LoomIcons.Speed,
                selected = false,
                onClick = onOpenBenchmark,
                modifier = Modifier.testTag("drawer_benchmark_item"),
            )
            DrawerActionRow(
                label = "Technical Logs",
                icon = LoomIcons.Terminal,
                selected = false,
                onClick = onOpenTechnicalLogs,
                modifier = Modifier.testTag("drawer_technical_logs_item"),
            )
        }
    }
}

@Composable
private fun DrawerActionRow(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) LoomTheme.colors.primaryContainer else Color.Transparent
    val fg = if (selected) LoomTheme.colors.onPrimaryContainer else LoomTheme.colors.onSurface
    LoomSurface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        contentColor = fg,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(14.dp)),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            LoomIcon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            LoomText(
                text = label,
                style = LoomTheme.typography.labelLarge,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
