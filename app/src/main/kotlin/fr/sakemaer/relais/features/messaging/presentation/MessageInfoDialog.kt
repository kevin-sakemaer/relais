package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DeliveryTimestampDisplay {
    TIMESTAMP,
    CONFIRMED_NO_TIME,
    PENDING,
    FAILED,
}

enum class OutgoingReadDisplay {
    HIDDEN,
    UNREAD,
    TIMESTAMP,
}

internal fun resolveOutgoingReadDisplay(
    peerSupportsReadReceipts: Boolean,
    peerReadAtMs: Long,
): OutgoingReadDisplay = when {
    peerReadAtMs > 0L -> OutgoingReadDisplay.TIMESTAMP
    peerSupportsReadReceipts -> OutgoingReadDisplay.UNREAD
    else -> OutgoingReadDisplay.HIDDEN
}

internal fun resolveOutgoingDeliveryDisplay(
    state: MessageDeliveryStatus,
    deliveredAtMs: Long,
): DeliveryTimestampDisplay = when (state) {
    MessageDeliveryStatus.DELIVERED,
    MessageDeliveryStatus.SENT_RELAY,
    MessageDeliveryStatus.SENT_DIRECT,
    MessageDeliveryStatus.RECEIVED -> if (deliveredAtMs > 0L) {
        DeliveryTimestampDisplay.TIMESTAMP
    } else {
        DeliveryTimestampDisplay.CONFIRMED_NO_TIME
    }
    MessageDeliveryStatus.SENDING,
    MessageDeliveryStatus.QUEUED_WAITING_ONLINE -> DeliveryTimestampDisplay.PENDING
    MessageDeliveryStatus.FAILED -> DeliveryTimestampDisplay.FAILED
}

internal fun formatMediaSizeBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}

internal fun formatMediaDurationMs(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSec = (durationMs / 1000L).coerceAtLeast(1L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

@Composable
fun MessageInfoDialog(
    message: MessageModel,
    peerLabel: String,
    myDestHash: String,
    reactions: List<MessageReactionModel>,
    senderNames: Map<String, String>,
    peerSupportsReadReceipts: Boolean = false,
    onCopyHash: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.getDefault()) }
    fun formatTs(ms: Long): String = dateFormatter.format(Date(ms))

    val deliveryLabel = when {
        message.outgoing && message.peerReadAtMs > 0L -> stringResource(R.string.msg_info_read)
        message.deliveryStatus == MessageDeliveryStatus.SENDING -> stringResource(R.string.state_sending)
        message.deliveryStatus == MessageDeliveryStatus.QUEUED_WAITING_ONLINE -> stringResource(R.string.state_queued_online, peerLabel)
        message.deliveryStatus == MessageDeliveryStatus.SENT_RELAY -> stringResource(R.string.state_sent_relay)
        message.deliveryStatus == MessageDeliveryStatus.SENT_DIRECT -> stringResource(R.string.state_sent_direct)
        message.deliveryStatus == MessageDeliveryStatus.DELIVERED -> stringResource(R.string.state_delivered)
        message.deliveryStatus == MessageDeliveryStatus.RECEIVED -> stringResource(R.string.msg_info_received)
        else -> stringResource(R.string.msg_info_failed)
    }

    val typeLabel = when (message.messageKind) {
        MessageContentKind.IMAGE -> stringResource(R.string.msg_info_type_image)
        MessageContentKind.VIDEO -> stringResource(R.string.bubble_video)
        MessageContentKind.AUDIO -> stringResource(R.string.bubble_voice_note)
        MessageContentKind.FILE -> stringResource(R.string.bubble_file)
        MessageContentKind.LOCATION -> stringResource(R.string.bubble_location)
        MessageContentKind.CONTACT_CARD -> stringResource(R.string.bubble_contact_card)
        MessageContentKind.TEXT,
        MessageContentKind.GROUP_EVENT -> stringResource(R.string.msg_info_type_text)
    }

    val senderName = if (message.outgoing) {
        senderNames[myDestHash.lowercase()] ?: myDestHash.take(10)
    } else {
        senderNames[message.senderDestHash.lowercase()] ?: peerLabel
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.msg_info_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InfoRow(stringResource(R.string.msg_info_status), deliveryLabel)

                if (message.outgoing) {
                    InfoRow(stringResource(R.string.msg_info_sent), formatTs(message.timestampMs))
                    val deliverTitle = if (message.deliveryStatus == MessageDeliveryStatus.SENT_RELAY) {
                        stringResource(R.string.msg_info_relayed)
                    } else {
                        stringResource(R.string.msg_info_delivered)
                    }
                    val deliverValue = when (resolveOutgoingDeliveryDisplay(message.deliveryStatus, message.deliveredAtMs)) {
                        DeliveryTimestampDisplay.TIMESTAMP -> formatTs(message.deliveredAtMs)
                        DeliveryTimestampDisplay.CONFIRMED_NO_TIME -> stringResource(R.string.msg_info_confirmed)
                        DeliveryTimestampDisplay.PENDING -> stringResource(R.string.msg_info_pending)
                        DeliveryTimestampDisplay.FAILED -> stringResource(R.string.msg_info_failed)
                    }
                    InfoRow(deliverTitle, deliverValue)
                    when (resolveOutgoingReadDisplay(peerSupportsReadReceipts, message.peerReadAtMs)) {
                        OutgoingReadDisplay.TIMESTAMP -> InfoRow(stringResource(R.string.msg_info_read), formatTs(message.peerReadAtMs))
                        OutgoingReadDisplay.UNREAD -> InfoRow(stringResource(R.string.msg_info_read), stringResource(R.string.msg_info_unread))
                        OutgoingReadDisplay.HIDDEN -> Unit
                    }
                } else {
                    InfoRow(stringResource(R.string.msg_info_received), formatTs(message.timestampMs))
                    InfoRow(
                        stringResource(R.string.msg_info_read),
                        if (message.readAtMs > 0L) formatTs(message.readAtMs) else stringResource(R.string.msg_info_unread),
                    )
                }

                HorizontalDivider()
                InfoRow(stringResource(R.string.msg_info_from), senderName)
                InfoRow(stringResource(R.string.msg_info_to), if (message.outgoing) peerLabel else (senderNames[myDestHash.lowercase()] ?: myDestHash.take(10)))
                InfoRow(stringResource(R.string.msg_info_type), typeLabel)

                val attDetails = listOfNotNull(
                    message.attachmentName.takeIf { it.isNotBlank() },
                    formatMediaSizeBytes(message.attachmentSizeBytes).takeIf { it.isNotEmpty() },
                    formatMediaDurationMs(message.mediaDurationMs).takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                if (attDetails.isNotEmpty()) {
                    InfoRow(stringResource(R.string.msg_info_attachment), attDetails)
                }

                if (reactions.isNotEmpty()) {
                    val summary = reactions.groupBy { it.emoji }.entries.joinToString("  ") { "${it.key} ${it.value.size}" }
                    InfoRow(stringResource(R.string.msg_info_reactions), summary)
                }

                InfoRow(stringResource(R.string.msg_info_encryption), stringResource(R.string.msg_info_encryption_value))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onCopyHash(message.messageHash) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.msg_info_hash),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = message.messageHash.take(24) + if (message.messageHash.length > 24) "…" else "",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}
