package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageStatusDisplayPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageUploadPolicy
import fr.sakemaer.relais.features.messaging.domain.OutgoingStatusIndicator
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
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
) {
    val isMine = message.outgoing
    val bubbleColor = if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isMine) 18.dp else 4.dp,
        bottomEnd = if (isMine) 4.dp else 18.dp,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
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
                .combinedClickable(
                    onClick = {},
                    onLongClick = { onLongPress(message) },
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

                if (message.replyToHash.isNotBlank() && message.replyQuote.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = message.replyQuote,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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
                )

                val uploadDisplay = MessageUploadPolicy.resolveUploadDisplay(
                    isOutgoing = isMine,
                    hasAttachment = message.attachmentPath.isNotBlank() || message.attachmentSizeBytes > 0L,
                    isTrackedActive = isUploading,
                    trackedFraction = uploadProgress,
                )
                if (uploadDisplay != null) {
                    Column(
                        modifier = Modifier.padding(top = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val barMod = Modifier
                            .width(200.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                        if (uploadDisplay.fraction != null) {
                            LinearProgressIndicator(progress = { uploadDisplay.fraction }, modifier = barMod)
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
                    Text(
                        text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestampMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.72f),
                    )
                    if (isMine) {
                        OutgoingDeliveryIndicator(
                            indicator = MessageStatusDisplayPolicy.resolveOutgoingIndicator(
                                deliveryStatus = message.deliveryStatus,
                                peerReadAtMs = message.peerReadAtMs,
                            ),
                            contentColor = contentColor,
                        )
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
                    val canToggle = MessageReactionPolicy.canToggleReactionPill(isMine, mine)
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                        tonalElevation = 1.dp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(enabled = canToggle) { onToggleReaction(message.messageHash, emoji, mine) },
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

@Composable
private fun OutgoingDeliveryIndicator(
    indicator: OutgoingStatusIndicator,
    contentColor: Color,
) {
    when (indicator) {
        OutgoingStatusIndicator.READ -> Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.DoneAll,
                contentDescription = stringResource(R.string.msg_info_read),
                modifier = Modifier.size(11.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        }
        OutgoingStatusIndicator.SENDING -> Icon(
            imageVector = Icons.Default.Schedule,
            contentDescription = stringResource(R.string.state_sending),
            modifier = Modifier.size(14.dp),
            tint = contentColor.copy(alpha = 0.72f),
        )
        OutgoingStatusIndicator.QUEUED_WAITING_ONLINE -> Icon(
            imageVector = Icons.Default.HourglassTop,
            contentDescription = stringResource(R.string.msg_info_pending),
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        OutgoingStatusIndicator.SENT -> Icon(
            imageVector = Icons.Default.Done,
            contentDescription = stringResource(R.string.state_sent_direct),
            modifier = Modifier.size(14.dp),
            tint = contentColor.copy(alpha = 0.72f),
        )
        OutgoingStatusIndicator.DELIVERED -> Icon(
            imageVector = Icons.Default.DoneAll,
            contentDescription = stringResource(R.string.state_delivered),
            modifier = Modifier.size(14.dp),
            tint = contentColor.copy(alpha = 0.78f),
        )
        OutgoingStatusIndicator.FAILED -> Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = stringResource(R.string.msg_info_failed),
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.error,
        )
    }
}
