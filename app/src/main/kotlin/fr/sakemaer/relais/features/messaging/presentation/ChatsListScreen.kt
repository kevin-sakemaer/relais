package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.ui.components.RelaisAvatar
import fr.sakemaer.relais.ui.components.SelfNoteAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedTitle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ConversationListItemUi(
    val id: String,
    val title: String,
    val isGroup: Boolean,
    val lastMessage: MessageModel?,
    val unreadCount: Int,
    val sortTimestampMs: Long,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false,
    val isSharingLiveLocation: Boolean = false,
    val isSelfNote: Boolean = false,
    val typingSummary: ConversationTypingSummary? = null,
)

@Composable
fun ChatsListScreen(
    items: List<ConversationListItemUi>,
    pendingRequestsCount: Int,
    pendingGroupInvites: List<GroupModel>,
    showOfflineBleBanner: Boolean,
    archivedCount: Int = 0,
    archivedUnreadCount: Int = 0,
    onOpenConversation: (id: String, isGroup: Boolean) -> Unit,
    onLongPressConversation: (ConversationListItemUi) -> Unit = {},
    onOpenArchived: () -> Unit = {},
    onOpenRequests: () -> Unit,
    onAcceptGroupInvite: (groupId: String) -> Unit,
    onDeclineGroupInvite: (groupId: String) -> Unit,
    onEnableBle: () -> Unit,
    modifier: Modifier = Modifier,
    selectedConversationId: String? = null,
) {
    Column(modifier = modifier.fillMaxSize()) {
        if (showOfflineBleBanner) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Bluetooth, contentDescription = null)
                    Text(
                        text = stringResource(R.string.offline_ble_banner),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onEnableBle) {
                        Text(stringResource(R.string.offline_ble_enable))
                    }
                }
            }
        }

        if (pendingRequestsCount > 0) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.message_requests_banner_title), fontWeight = FontWeight.Medium) },
                supportingContent = { Text(stringResource(R.string.message_requests_banner_count, pendingRequestsCount)) },
                leadingContent = { Icon(Icons.Default.MarkEmailUnread, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailingContent = { Badge { Text(pendingRequestsCount.toString()) } },
                modifier = Modifier.clickable(onClick = onOpenRequests),
            )
        }

        if (archivedCount > 0) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.archived_chats_title), fontWeight = FontWeight.Medium) },
                supportingContent = { Text(stringResource(R.string.archived_chats_count, archivedCount)) },
                leadingContent = { Icon(Icons.Default.Archive, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingContent = if (archivedUnreadCount > 0) {
                    { Badge { Text(archivedUnreadCount.toString()) } }
                } else null,
                modifier = Modifier.clickable(onClick = onOpenArchived),
            )
        }

        if (items.isEmpty() && pendingGroupInvites.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.empty_chats_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = stringResource(R.string.empty_chats_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                items(pendingGroupInvites, key = { "inv_${it.groupId}" }) { invite ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Default.Group, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column {
                                    Text(invite.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = stringResource(R.string.group_invite_title),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onDeclineGroupInvite(invite.groupId) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(stringResource(R.string.action_decline))
                                }
                                Button(
                                    onClick = { onAcceptGroupInvite(invite.groupId) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(stringResource(R.string.action_join))
                                }
                            }
                        }
                    }
                }

                items(items, key = { it.id }) { item ->
                    val isSelected = selectedConversationId?.equals(item.id, ignoreCase = true) == true
                    ConversationListRow(
                        item = item,
                        isSelected = isSelected,
                        onClick = { onOpenConversation(item.id, item.isGroup) },
                        onLongClick = { onLongPressConversation(item) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationListRow(
    item: ConversationListItemUi,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    isSelected: Boolean = false,
) {
    val preview = formatPreview(item.lastMessage)
    val timeStr = item.lastMessage?.timestampMs?.let { formatShortTime(it) }.orEmpty()
    ListItem(
        colors = ListItemDefaults.colors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            } else {
                Color.Transparent
            },
        ),
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (item.isGroup) {
                    Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Text(
                    text = item.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (item.unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f, fill = false).relaisSharedTitle(item.id),
                )
                if (item.isPinned) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (item.isMuted) {
                    Icon(
                        imageVector = Icons.Default.NotificationsOff,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.isSharingLiveLocation) {
                    Icon(
                        imageVector = Icons.Default.MyLocation,
                        contentDescription = stringResource(R.string.location_sharing_badge_cd),
                        modifier = Modifier.size(15.dp),
                        tint = Color(0xFF22A06B),
                    )
                }
            }
        },
        supportingContent = {
            if (item.typingSummary != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.typingSummary.allVoice) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = formatTypingIndicatorText(item.typingSummary),
                        color = MaterialTheme.colorScheme.primary,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (preview.isNotEmpty()) {
                Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        leadingContent = {
            if (item.isSelfNote) {
                SelfNoteAvatar(modifier = Modifier.relaisSharedAvatar(item.id))
            } else {
                RelaisAvatar(name = item.title, idHint = item.id, modifier = Modifier.relaisSharedAvatar(item.id))
            }
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (timeStr.isNotEmpty()) {
                    Text(timeStr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (item.unreadCount > 0) {
                    Badge { Text(item.unreadCount.toString()) }
                }
            }
        },
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

@Composable
private fun formatPreview(msg: MessageModel?): String {
    if (msg == null) return ""
    if (MessageAttachmentPolicy.isDisplayableImage(msg.messageKind, msg.attachmentName, msg.attachmentMime)) {
        return "📷 Photo"
    }
    return when (msg.messageKind) {
        MessageContentKind.VIDEO -> "🎬 ${stringResource(R.string.bubble_video)}"
        MessageContentKind.AUDIO -> "🎤 ${stringResource(R.string.bubble_voice_note)}"
        MessageContentKind.FILE -> "📎 ${msg.attachmentName.ifBlank { stringResource(R.string.bubble_file) }}"
        MessageContentKind.LOCATION -> "📍 ${stringResource(R.string.bubble_location)}"
        MessageContentKind.CONTACT_CARD -> "👤 ${stringResource(R.string.bubble_contact_card)}"
        else -> msg.body
    }
}

private fun formatShortTime(tsMs: Long): String {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(tsMs))
}
