package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.groups.domain.model.GroupMembershipStatus
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.ConversationListStatusPolicy
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.partitionAndSortConversations
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedDestructiveConfirmDialog
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.ui.components.RelaisAvatar

fun buildPartitionedConversations(
    trustedContacts: List<ContactModel>,
    groups: List<GroupModel>,
    summaries: Map<String, ConversationPreview>,
    prefs: Map<String, ConversationSettings>,
    activeLiveConversationIds: Set<String> = emptySet(),
    selfNoteTitle: String = "",
    typingByConversation: Map<String, List<PeerTypingState>> = emptyMap(),
    callOngoing: Boolean = false,
    activeCallDestHash: String = "",
    activeCallPeerIdentityHash: String = "",
    activeCallIsVideo: Boolean = false,
): Pair<List<ConversationListItemUi>, List<ConversationListItemUi>> {
    val all = ArrayList<ConversationListItemUi>(trustedContacts.size + groups.size + 1)
    val contactNames = trustedContacts.associate { it.destHash.lowercase() to it.displayName }
    val selfId = SelfNoteConversation.CONVERSATION_ID
    if (selfNoteTitle.isNotBlank() && (summaries.containsKey(selfId) || prefs.containsKey(selfId))) {
        val s = summaries[selfId]
        val p = prefs[selfId]
        all.add(
            ConversationListItemUi(
                id = selfId,
                title = selfNoteTitle,
                isGroup = false,
                lastMessage = s?.lastMessage,
                unreadCount = 0,
                sortTimestampMs = s?.lastMessage?.timestampMs ?: 0L,
                isPinned = p?.pinned == true,
                isArchived = p?.archived == true,
                isMuted = p?.muted == true,
                isSelfNote = true,
            ),
        )
    }
    for (c in trustedContacts) {
        val cleanId = c.destHash.lowercase()
        val s = summaries[cleanId]
        val p = prefs[cleanId]
        all.add(
            ConversationListItemUi(
                id = c.destHash,
                title = c.displayName,
                isGroup = false,
                lastMessage = s?.lastMessage,
                unreadCount = s?.unreadCount ?: 0,
                sortTimestampMs = s?.lastMessage?.timestampMs ?: c.updatedAtMs,
                isPinned = p?.pinned == true,
                isArchived = p?.archived == true,
                isMuted = p?.muted == true,
                isSharingLiveLocation = activeLiveConversationIds.contains(c.destHash.lowercase()),
                typingSummary = TypingIndicatorPolicy.summarizeActiveTypers(
                    active = typingByConversation[cleanId].orEmpty(),
                    isGroup = false,
                    nameResolver = { c.displayName },
                ),
                activeCallKind = ConversationListStatusPolicy.resolveActiveCallKind(
                    conversationId = c.destHash,
                    isGroup = false,
                    isSelfNote = false,
                    contactIdentityHash = c.identityHash,
                    callOngoing = callOngoing,
                    activeCallDestHash = activeCallDestHash,
                    activeCallPeerIdentityHash = activeCallPeerIdentityHash,
                    isVideoCall = activeCallIsVideo,
                ),
            ),
        )
    }
    for (g in groups.filter { it.membershipStatus == GroupMembershipStatus.JOINED }) {
        val cleanId = g.groupId.lowercase()
        val s = summaries[cleanId]
        val p = prefs[cleanId]
        all.add(
            ConversationListItemUi(
                id = g.groupId,
                title = g.name,
                isGroup = true,
                lastMessage = s?.lastMessage,
                unreadCount = s?.unreadCount ?: 0,
                sortTimestampMs = s?.lastMessage?.timestampMs ?: g.updatedAtMs,
                isPinned = p?.pinned == true,
                isArchived = p?.archived == true,
                isMuted = p?.muted == true,
                isSharingLiveLocation = activeLiveConversationIds.contains(g.groupId.lowercase()),
                typingSummary = TypingIndicatorPolicy.summarizeActiveTypers(
                    active = typingByConversation[cleanId].orEmpty(),
                    isGroup = true,
                    nameResolver = { senderHex -> contactNames[senderHex.lowercase()] ?: senderHex.take(8) },
                ),
            ),
        )
    }
    return partitionAndSortConversations(
        items = all,
        isArchived = { it.isArchived },
        isPinned = { it.isPinned },
        sortTimestampMs = { it.sortTimestampMs },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationActionsSheet(
    item: ConversationListItemUi,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onMarkAsRead: () -> Unit,
    onToggleArchive: () -> Unit,
    onDeleteConversation: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RelaisAvatar(name = item.title, idHint = item.id, size = 40.dp)
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SharedSectionDivider()

            val rowMod = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            if (!item.isArchived) {
                SharedActionRow(
                    headlineContent = {
                        Text(stringResource(if (item.isPinned) R.string.conv_action_unpin else R.string.conv_action_pin))
                    },
                    leadingContent = { Icon(Icons.Default.PushPin, contentDescription = null) },
                    onClick = { onDismiss(); onTogglePin() },
                    modifier = rowMod,
                )
            }

            SharedActionRow(
                headlineContent = {
                    Text(stringResource(if (item.isMuted) R.string.conv_action_unmute else R.string.conv_action_mute))
                },
                leadingContent = {
                    Icon(
                        imageVector = if (item.isMuted) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                        contentDescription = null,
                    )
                },
                onClick = { onDismiss(); onToggleMute() },
                modifier = rowMod,
            )

            if (item.unreadCount > 0) {
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.conv_action_mark_read)) },
                    leadingContent = { Icon(Icons.Default.DoneAll, contentDescription = null) },
                    onClick = { onDismiss(); onMarkAsRead() },
                    modifier = rowMod,
                )
            }

            SharedActionRow(
                headlineContent = {
                    Text(stringResource(if (item.isArchived) R.string.conv_action_unarchive else R.string.conv_action_archive))
                },
                leadingContent = {
                    Icon(
                        imageVector = if (item.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                        contentDescription = null,
                    )
                },
                onClick = { onDismiss(); onToggleArchive() },
                modifier = rowMod,
            )

            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.conv_action_delete), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = { onDismiss(); onDeleteConversation() },
                modifier = rowMod,
            )
        }
    }
}

@Composable
fun DeleteConversationConfirmDialog(
    conversationTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    SharedDestructiveConfirmDialog(
        title = "${stringResource(R.string.conv_delete_confirm_title)} ($conversationTitle)",
        body = stringResource(R.string.conv_delete_confirm_body),
        confirmLabel = stringResource(R.string.action_delete),
        cancelLabel = stringResource(R.string.action_cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
fun ConversationActionsOverlay(
    actionTarget: ConversationListItemUi?,
    pendingDelete: ConversationListItemUi?,
    hasNotificationPermission: () -> Boolean,
    onTogglePin: (ConversationListItemUi) -> Unit,
    onToggleMute: (ConversationListItemUi) -> Unit,
    onMarkAsRead: (ConversationListItemUi) -> Unit,
    onToggleArchive: (ConversationListItemUi) -> Unit,
    onConfirmDelete: (ConversationListItemUi) -> Unit,
    onDismissActions: () -> Unit,
    onRequestDelete: (ConversationListItemUi) -> Unit,
    onDismissDelete: () -> Unit,
    onClearedActiveConversation: (String) -> Unit,
    onRequestNotificationPermission: () -> Unit = {},
) {
    actionTarget?.let { target ->
        ConversationActionsSheet(
            item = target,
            onTogglePin = { onTogglePin(target) },
            onToggleMute = {
                if (target.isMuted && !hasNotificationPermission()) {
                    onRequestNotificationPermission()
                }
                onToggleMute(target)
            },
            onMarkAsRead = { onMarkAsRead(target) },
            onToggleArchive = { onToggleArchive(target) },
            onDeleteConversation = { onRequestDelete(target) },
            onDismiss = onDismissActions,
        )
    }

    pendingDelete?.let { toDelete ->
        DeleteConversationConfirmDialog(
            conversationTitle = toDelete.title,
            onConfirm = {
                onDismissDelete()
                onClearedActiveConversation(toDelete.id)
                onConfirmDelete(toDelete)
            },
            onDismiss = onDismissDelete,
        )
    }
}
