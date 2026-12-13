package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.sakemaer.relais.features.messaging.domain.ReplyQuotePolicy
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import fr.sakemaer.relais.shared.ui.theme.tr
import java.util.Locale

val SHARED_QUICK_REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

enum class SharedOutgoingTick {
    SENDING,
    QUEUED_ONLINE,
    SENT_RELAY,
    DELIVERED,
    READ,
    FAILED,
}

/**
 * Resolves the canonical Desktop outgoing status badge, keeping Read dominant over any stale state.
 */
fun resolveSharedOutgoingTick(
    deliveryState: SharedDeliveryState,
    peerReadAtMs: Long,
): SharedOutgoingTick = when {
    peerReadAtMs > 0L -> SharedOutgoingTick.READ
    deliveryState == SharedDeliveryState.SENDING -> SharedOutgoingTick.SENDING
    deliveryState == SharedDeliveryState.SENT -> SharedOutgoingTick.SENT_RELAY
    deliveryState == SharedDeliveryState.DELIVERED -> SharedOutgoingTick.DELIVERED
    else -> SharedOutgoingTick.FAILED
}

/**
 * Canonical asymmetric message bubble shape shared by Android and Desktop (subtle bottom tail).
 */
fun sharedMessageBubbleShape(outgoing: Boolean): RoundedCornerShape = RoundedCornerShape(
    topStart = 18.dp,
    topEnd = 18.dp,
    bottomStart = if (outgoing) 18.dp else 4.dp,
    bottomEnd = if (outgoing) 4.dp else 18.dp,
)

/**
 * Formats a localized non-empty reply preview for text, media, voice notes, files, locations, or cards.
 */
fun formatSharedReplyPreview(
    kindCode: String,
    body: String,
    attachmentName: String,
    languageTag: String = Locale.getDefault().language,
): String = ReplyQuotePolicy.formatPreview(
    kindCode = kindCode,
    body = body,
    attachmentName = attachmentName,
    photoLabel = SharedStringsCatalog.resolve("msg_info_type_image", languageTag),
    videoLabel = SharedStringsCatalog.resolve("bubble_video", languageTag),
    voiceNoteLabel = SharedStringsCatalog.resolve("bubble_voice_note", languageTag),
    fileLabel = SharedStringsCatalog.resolve("bubble_file", languageTag),
    locationLabel = SharedStringsCatalog.resolve("bubble_location", languageTag),
    contactCardLabel = SharedStringsCatalog.resolve("bubble_contact_card", languageTag),
    fallbackLabel = SharedStringsCatalog.resolve("action_reply", languageTag),
)

@Composable
fun sharedReplyPreviewText(
    kindCode: String,
    body: String,
    attachmentName: String,
): String = ReplyQuotePolicy.formatPreview(
    kindCode = kindCode,
    body = body,
    attachmentName = attachmentName,
    photoLabel = tr("msg_info_type_image"),
    videoLabel = tr("bubble_video"),
    voiceNoteLabel = tr("bubble_voice_note"),
    fileLabel = tr("bubble_file"),
    locationLabel = tr("bubble_location"),
    contactCardLabel = tr("bubble_contact_card"),
    fallbackLabel = tr("action_reply"),
)

/**
 * Canonical conversation TopAppBar header pill shared by Android and Desktop.
 */
@Composable
fun SharedConversationHeader(
    conversationId: String,
    title: String,
    isSelfNote: Boolean,
    isSharingLiveLocation: Boolean = false,
    liveLocationContentDescription: String? = null,
    routeSummary: String? = null,
    routeSummaryColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    avatarSize: Dp = 38.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    avatarModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .handCursor()
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
    ) {
        if (isSelfNote) {
            SharedSelfNoteAvatar(size = avatarSize, modifier = avatarModifier)
        } else {
            SharedRelaisAvatar(name = title, idHint = conversationId, size = avatarSize, modifier = avatarModifier)
        }
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = titleModifier.weight(1f, fill = false),
                )
                if (isSharingLiveLocation) {
                    Icon(
                        imageVector = Icons.Default.MyLocation,
                        contentDescription = liveLocationContentDescription,
                        tint = Color(0xFF22A06B),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (!routeSummary.isNullOrBlank()) {
                Text(
                    text = routeSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = routeSummaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Canonical reply quote block embedded inside message bubbles.
 */
@Composable
fun SharedReplyQuoteBlock(
    quoteText: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val quoteShape = RoundedCornerShape(10.dp)
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
        shape = quoteShape,
        modifier = modifier
            .fillMaxWidth()
            .clip(quoteShape)
            .then(if (onClick != null) Modifier.handCursor().clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (leadingContent != null) leadingContent()
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = quoteText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (leadingContent != null) FontWeight.Medium else FontWeight.Normal,
                    maxLines = if (supportingText != null) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!supportingText.isNullOrBlank()) {
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Canonical reply preview banner displayed above the message composer.
 */
@Composable
fun SharedReplyComposerBanner(
    replyPreview: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (leadingContent != null) leadingContent()
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tr("action_reply"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = replyPreview,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!supportingText.isNullOrBlank()) {
                    Text(
                        text = supportingText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onCancel, modifier = Modifier.size(28.dp).handCursor()) {
                Icon(Icons.Default.Close, contentDescription = tr("action_close"), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Circular quick-reaction picker shared between Desktop context menus and Android action sheets.
 */
@Composable
fun SharedQuickReactionBar(
    onSelectEmoji: (String) -> Unit,
    selectedEmojis: Set<String> = emptySet(),
    buttonSize: Dp = 34.dp,
    emojiFontSize: TextUnit = 18.sp,
    showUnselectedSurface: Boolean = false,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(4.dp),
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SHARED_QUICK_REACTIONS.forEach { emoji ->
            val selected = emoji in selectedEmojis
            val bgColor = when {
                selected -> MaterialTheme.colorScheme.primaryContainer
                showUnselectedSurface -> MaterialTheme.colorScheme.surfaceVariant
                else -> Color.Transparent
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(buttonSize)
                    .clip(CircleShape)
                    .background(bgColor)
                    .handCursor()
                    .clickable { onSelectEmoji(emoji) },
            ) {
                Text(text = emoji, fontSize = emojiFontSize)
            }
        }
    }
}

/**
 * Canonical outgoing message status icon shared across Android and Desktop bubbles.
 */
@Composable
fun SharedOutgoingStatusIcon(
    tick: SharedOutgoingTick,
    contentColor: Color,
) {
    when (tick) {
        SharedOutgoingTick.READ -> Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.DoneAll,
                contentDescription = tr("msg_info_read"),
                modifier = Modifier.size(11.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        }
        SharedOutgoingTick.SENDING -> Icon(
            imageVector = Icons.Default.Schedule,
            contentDescription = tr("state_sending"),
            modifier = Modifier.size(14.dp),
            tint = contentColor.copy(alpha = 0.72f),
        )
        SharedOutgoingTick.QUEUED_ONLINE -> Icon(
            imageVector = Icons.Default.HourglassTop,
            contentDescription = tr("msg_info_pending"),
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        SharedOutgoingTick.SENT_RELAY -> Icon(
            imageVector = Icons.Default.Check,
            contentDescription = tr("state_sent_direct"),
            modifier = Modifier.size(14.dp),
            tint = contentColor.copy(alpha = 0.72f),
        )
        SharedOutgoingTick.DELIVERED -> Icon(
            imageVector = Icons.Default.DoneAll,
            contentDescription = tr("state_delivered"),
            modifier = Modifier.size(14.dp),
            tint = contentColor.copy(alpha = 0.78f),
        )
        SharedOutgoingTick.FAILED -> Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = tr("msg_info_failed"),
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.error,
        )
    }
}
