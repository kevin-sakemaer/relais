package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.ConversationActiveCallKind
import fr.sakemaer.relais.shared.ui.theme.tr

/**
 * Centered empty-state view reused across lists, galleries, and search screens.
 */
@Composable
fun SharedEmptyState(
    title: String,
    body: String? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            if (!body.isNullOrBlank()) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Canonical conversation list row shared by Android and Desktop with clipped rounded hover/ripple.
 */
@Composable
fun SharedConversationRowContent(
    id: String,
    title: String,
    isGroup: Boolean,
    isSelfNote: Boolean,
    isPinned: Boolean,
    isMuted: Boolean,
    isSharingLiveLocation: Boolean,
    isSelected: Boolean,
    previewText: String,
    typingText: String?,
    isVoiceTyping: Boolean,
    timeLabel: String,
    unreadCount: Int,
    modifier: Modifier = Modifier,
    avatarModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    lastMessageOutgoingTick: SharedOutgoingTick? = null,
    activeCallKind: ConversationActiveCallKind = ConversationActiveCallKind.NONE,
) {
    ListItem(
        colors = ListItemDefaults.colors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            } else {
                Color.Transparent
            },
        ),
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = titleModifier.weight(1f, fill = false),
                )
                if (isGroup) {
                    Icon(
                        imageVector = Icons.Default.Group,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (activeCallKind != ConversationActiveCallKind.NONE) {
                    val isVideo = activeCallKind == ConversationActiveCallKind.VIDEO
                    Icon(
                        imageVector = if (isVideo) Icons.Default.Videocam else Icons.Default.Call,
                        contentDescription = tr(if (isVideo) "calls_video_ongoing" else "calls_ongoing"),
                        modifier = Modifier.size(15.dp),
                        tint = Color(0xFF22A06B),
                    )
                }
                if (isSharingLiveLocation) {
                    Icon(
                        imageVector = Icons.Default.MyLocation,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = Color(0xFF22A06B),
                    )
                }
                if (isPinned) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (isMuted) {
                    Icon(
                        imageVector = Icons.Default.NotificationsOff,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        supportingContent = {
            if (!typingText.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isVoiceTyping) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = typingText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.primary,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else if (previewText.isNotBlank()) {
                Text(
                    text = previewText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingContent = {
            if (isSelfNote) {
                SharedSelfNoteAvatar(size = 44.dp, modifier = avatarModifier)
            } else {
                SharedRelaisAvatar(name = title, idHint = id, size = 44.dp, modifier = avatarModifier)
            }
        },
        trailingContent = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (timeLabel.isNotBlank()) {
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (unreadCount > 0) {
                    Badge(
                        containerColor = if (isMuted) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.primary,
                    ) {
                        Text(unreadCount.toString())
                    }
                } else if (lastMessageOutgoingTick != null) {
                    SharedOutgoingStatusIcon(
                        tick = lastMessageOutgoingTick,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .handCursor()
            .then(modifier),
    )
}

/**
 * Canonical destructive action confirmation dialog shared by Android and Desktop.
 */
@Composable
fun SharedDestructiveConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    cancelLabel: String = tr("action_cancel"),
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.handCursor()) {
                Text(confirmLabel, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(cancelLabel)
            }
        },
    )
}
