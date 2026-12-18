package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.ConversationActiveCallKind
import fr.sakemaer.relais.features.messaging.domain.ConversationListStatusPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageStatusDisplayPolicy
import fr.sakemaer.relais.features.messaging.domain.OutgoingStatusIndicator
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedConversationRowContent
import fr.sakemaer.relais.shared.ui.components.SharedEmptyState
import fr.sakemaer.relais.shared.ui.components.SharedOutgoingTick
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
    val activeCallKind: ConversationActiveCallKind = ConversationActiveCallKind.NONE,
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
            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.message_requests_banner_title), fontWeight = FontWeight.Medium) },
                supportingContent = { Text(stringResource(R.string.message_requests_banner_count, pendingRequestsCount)) },
                leadingContent = { Icon(Icons.Default.MarkEmailUnread, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailingContent = { Badge { Text(pendingRequestsCount.toString()) } },
                onClick = onOpenRequests,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
            )
        }

        if (archivedCount > 0) {
            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.archived_chats_title), fontWeight = FontWeight.Medium) },
                supportingContent = { Text(stringResource(R.string.archived_chats_count, archivedCount)) },
                leadingContent = { Icon(Icons.Default.Archive, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingContent = if (archivedUnreadCount > 0) {
                    { Badge { Text(archivedUnreadCount.toString()) } }
                } else null,
                onClick = onOpenArchived,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
            )
        }

        if (items.isEmpty() && pendingGroupInvites.isEmpty()) {
            SharedEmptyState(
                title = stringResource(R.string.empty_chats_title),
                body = stringResource(R.string.empty_chats_body),
            )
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
    val typingText = item.typingSummary?.let { formatTypingIndicatorText(it) }
    val preview = if (typingText != null) "" else formatPreview(item.lastMessage)
    val timeStr = item.lastMessage?.timestampMs?.let { formatShortTime(it) }.orEmpty()
    val outgoingTick = item.lastMessage?.takeIf { msg ->
        ConversationListStatusPolicy.shouldShowOutgoingStatusInList(
            hasLastMessage = true,
            isOutgoing = msg.outgoing,
            isSelfNote = item.isSelfNote,
            unreadCount = item.unreadCount,
        )
    }?.let { msg ->
        when (MessageStatusDisplayPolicy.resolveOutgoingIndicator(msg.deliveryStatus, msg.peerReadAtMs)) {
            OutgoingStatusIndicator.READ -> SharedOutgoingTick.READ
            OutgoingStatusIndicator.SENDING -> SharedOutgoingTick.SENDING
            OutgoingStatusIndicator.QUEUED_WAITING_ONLINE -> SharedOutgoingTick.QUEUED_ONLINE
            OutgoingStatusIndicator.SENT -> SharedOutgoingTick.SENT_RELAY
            OutgoingStatusIndicator.DELIVERED -> SharedOutgoingTick.DELIVERED
            OutgoingStatusIndicator.FAILED -> SharedOutgoingTick.FAILED
        }
    }
    SharedConversationRowContent(
        id = item.id,
        title = item.title,
        isGroup = item.isGroup,
        isSelfNote = item.isSelfNote,
        isPinned = item.isPinned,
        isMuted = item.isMuted,
        isSharingLiveLocation = item.isSharingLiveLocation,
        isSelected = isSelected,
        previewText = preview,
        typingText = typingText,
        isVoiceTyping = item.typingSummary?.allVoice == true,
        timeLabel = timeStr,
        unreadCount = item.unreadCount,
        lastMessageOutgoingTick = outgoingTick,
        activeCallKind = item.activeCallKind,
        avatarModifier = Modifier.relaisSharedAvatar(item.id),
        titleModifier = Modifier.relaisSharedTitle(item.id),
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
