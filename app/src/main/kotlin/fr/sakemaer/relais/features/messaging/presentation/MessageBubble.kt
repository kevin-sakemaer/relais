package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageStatusDisplayPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageUploadPolicy
import fr.sakemaer.relais.features.messaging.domain.OutgoingStatusIndicator
import fr.sakemaer.relais.features.messaging.domain.ReplyQuoteVisualKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.shared.ui.components.SharedOutgoingStatusIcon
import fr.sakemaer.relais.shared.ui.components.SharedOutgoingTick
import fr.sakemaer.relais.shared.ui.components.SharedReplyQuoteBlock
import fr.sakemaer.relais.shared.ui.components.SharedSwipeToReplyRow
import fr.sakemaer.relais.shared.ui.components.sharedMessageBubbleShape
import fr.sakemaer.relais.shared.ui.components.sharedReplyRichDisplay
import fr.sakemaer.relais.shared.ui.theme.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MessageBubble(
    message: MessageModel,
    peerLabel: String,
    senderDisplayName: String?,
    isUnknownGroupMember: Boolean,
    myDestHash: String,
    reactions: List<MessageReactionModel>,
    isUploading: Boolean = false,
    uploadProgress: Float? = null,
    attachmentReader: AttachmentContentReader,
    isPlayingAudio: Boolean,
    isContactAlreadyAdded: (String) -> Boolean,
    onLongPress: (MessageModel) -> Unit,
    onToggleReaction: (targetHash: String, emoji: String, currentlyMine: Boolean) -> Unit,
    onOpenImage: (MessageModel) -> Unit,
    onOpenVideo: (MessageModel) -> Unit,
    onToggleVoicePlay: (MessageModel) -> Unit,
    onSaveOrOpenFile: (MessageModel) -> Unit,
    onOpenLocation: (lat: Double, lon: Double, isLive: Boolean) -> Unit,
    onAddSharedContact: (destHash: String, name: String, pk: String) -> Unit,
    onOpenUrl: (String) -> Unit = {},
    displayReplyQuote: String = message.replyQuote,
    quotedMessage: MessageModel? = null,
    isPlayingQuotedAudio: Boolean = false,
    isHighlighted: Boolean = false,
    onJumpToReply: (replyToHash: String, replyQuote: String) -> Unit = { _, _ -> },
    onSwipeReply: (MessageModel) -> Unit = {},
    onCancelUpload: (MessageModel) -> Unit = {},
    searchQuery: String = "",
    onSearchResultClick: (() -> Unit)? = null,
) {
    val isSearchMode = onSearchResultClick != null
    val isMine = message.outgoing
    val bubbleColor = if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = sharedMessageBubbleShape(outgoing = isMine)
    val highlightColor by animateColorAsState(
        targetValue = if (isHighlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else Color.Transparent,
        animationSpec = tween(durationMillis = 250),
        label = "replyHighlight",
    )
    val bubbleBody: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(highlightColor)
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
        ) {
        Surface(
            color = bubbleColor,
            contentColor = contentColor,
            shape = shape,
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(shape)
                .then(
                    if (isSearchMode) Modifier.clickable(onClick = onSearchResultClick!!)
                    else Modifier.combinedClickable(onClick = {}, onLongClick = { onLongPress(message) }),
                ),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (!isMine && senderDisplayName != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = senderDisplayName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (isUnknownGroupMember) {
                            Text(
                                text = "• ${stringResource(R.string.unknown_sender_badge)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (quotedMessage != null || displayReplyQuote.isNotBlank() || message.replyToHash.isNotBlank()) {
                    val rich = quotedMessage?.let {
                        sharedReplyRichDisplay(
                            kindCode = it.messageKind.name,
                            body = it.body,
                            attachmentName = it.attachmentName,
                            attachmentMime = it.attachmentMime,
                            attachmentSizeBytes = it.attachmentSizeBytes,
                            mediaDurationMs = it.mediaDurationMs,
                        )
                    }
                    val hasLeading = quotedMessage != null && rich != null && (
                        rich.visualKind == ReplyQuoteVisualKind.IMAGE ||
                            rich.visualKind == ReplyQuoteVisualKind.VIDEO ||
                            rich.visualKind == ReplyQuoteVisualKind.AUDIO ||
                            rich.visualKind == ReplyQuoteVisualKind.FILE
                        )
                    SharedReplyQuoteBlock(
                        quoteText = rich?.title ?: displayReplyQuote.ifBlank { tr("action_reply") },
                        supportingText = rich?.subtitle,
                        leadingContent = if (hasLeading) {
                            {
                                AndroidReplyQuoteLeading(
                                    quoted = quotedMessage!!,
                                    attachmentReader = attachmentReader,
                                    visualKind = rich!!.visualKind,
                                    isPlayingAudio = isPlayingQuotedAudio,
                                    onToggleVoicePlay = onSearchResultClick ?: { onToggleVoicePlay(quotedMessage) },
                                )
                            }
                        } else null,
                        modifier = Modifier.padding(bottom = 4.dp),
                        onClick = onSearchResultClick ?: { onJumpToReply(message.replyToHash, displayReplyQuote.ifBlank { rich?.title.orEmpty() }) },
                    )
                }

                MessageMediaContent(
                    message = message,
                    attachmentReader = attachmentReader,
                    isPlayingAudio = isPlayingAudio,
                    isContactAlreadyAdded = isContactAlreadyAdded,
                    onOpenImage = onOpenImage,
                    onOpenVideo = onOpenVideo,
                    onToggleVoicePlay = onToggleVoicePlay,
                    onSaveOrOpenFile = onSaveOrOpenFile,
                    onOpenLocation = onOpenLocation,
                    onAddSharedContact = onAddSharedContact,
                    onLongPress = onLongPress,
                    onOpenUrl = onOpenUrl,
                    searchQuery = searchQuery,
                    onSearchResultClick = onSearchResultClick,
                )

                val hasAttachment = message.attachmentPath.isNotBlank() || message.attachmentSizeBytes > 0L
                val isSendingOrQueued = message.deliveryStatus == MessageDeliveryStatus.SENDING ||
                    message.deliveryStatus == MessageDeliveryStatus.QUEUED_WAITING_ONLINE
                val uploadDisplay = MessageUploadPolicy.resolveUploadDisplay(
                    isOutgoing = isMine,
                    hasAttachment = hasAttachment,
                    isTrackedActive = isUploading,
                    trackedFraction = uploadProgress,
                )
                val showCancelCross = MessageUploadPolicy.canCancelUpload(
                    isOutgoing = isMine,
                    hasAttachment = hasAttachment,
                    isTrackedActive = isUploading,
                    isSendingOrQueued = isSendingOrQueued,
                )
                if (uploadDisplay != null) {
                    Row(
                        modifier = Modifier.padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            val barMod = Modifier
                                .width(184.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                            val fraction = uploadDisplay.fraction
                            if (fraction != null) {
                                LinearProgressIndicator(progress = { fraction }, modifier = barMod)
                                Text(
                                    text = stringResource(R.string.state_uploading_percent, uploadDisplay.percent ?: 0),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentColor.copy(alpha = 0.85f),
                                )
                            } else {
                                LinearProgressIndicator(modifier = barMod)
                                Text(
                                    text = stringResource(R.string.state_sending),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentColor.copy(alpha = 0.85f),
                                )
                            }
                        }
                        IconButton(
                            onClick = { onCancelUpload(message) },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_cancel_upload),
                                modifier = Modifier.size(16.dp),
                                tint = contentColor.copy(alpha = 0.85f),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isMine && message.deliveryStatus == MessageDeliveryStatus.QUEUED_WAITING_ONLINE) {
                        Text(
                            text = stringResource(R.string.state_queued_online, peerLabel),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (uploadDisplay == null && showCancelCross) {
                        IconButton(
                            onClick = { onCancelUpload(message) },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_cancel_upload),
                                modifier = Modifier.size(14.dp),
                                tint = contentColor.copy(alpha = 0.8f),
                            )
                        }
                    }
                    Text(
                        text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestampMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.72f),
                    )
                    if (isMine) {
                        val indicator = MessageStatusDisplayPolicy.resolveOutgoingIndicator(
                            deliveryStatus = message.deliveryStatus,
                            peerReadAtMs = message.peerReadAtMs,
                        )
                        val tick = when (indicator) {
                            OutgoingStatusIndicator.READ -> SharedOutgoingTick.READ
                            OutgoingStatusIndicator.SENDING -> SharedOutgoingTick.SENDING
                            OutgoingStatusIndicator.QUEUED_WAITING_ONLINE -> SharedOutgoingTick.QUEUED_ONLINE
                            OutgoingStatusIndicator.SENT -> SharedOutgoingTick.SENT_RELAY
                            OutgoingStatusIndicator.DELIVERED -> SharedOutgoingTick.DELIVERED
                            OutgoingStatusIndicator.FAILED -> SharedOutgoingTick.FAILED
                        }
                        SharedOutgoingStatusIcon(tick = tick, contentColor = contentColor)
                    }
                }
            }
        }

        if (reactions.isNotEmpty()) {
            val grouped = reactions.groupBy { it.emoji }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .offset(y = (-6).dp)
                    .padding(horizontal = 8.dp),
            ) {
                grouped.forEach { (emoji, list) ->
                    val mine = list.any { it.senderHash.equals(myDestHash, ignoreCase = true) }
                    val canToggle = isSearchMode || MessageReactionPolicy.canToggleReactionPill(isMine, mine)
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                        tonalElevation = 1.dp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .then(
                                if (isSearchMode) Modifier.clickable(onClick = onSearchResultClick!!)
                                else Modifier.clickable(enabled = canToggle) { onToggleReaction(message.messageHash, emoji, mine) },
                            ),
                    ) {
                        Text(
                            text = if (list.size > 1) "$emoji ${list.size}" else emoji,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        }
    }
    if (isSearchMode) {
        bubbleBody()
    } else {
        SharedSwipeToReplyRow(
            itemKey = message.messageHash,
            outgoing = isMine,
            onTriggerReply = { onSwipeReply(message) },
        ) { bubbleBody() }
    }
}
