package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatInfoDurationMs(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSec = (durationMs / 1000L).coerceAtLeast(1L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

@Composable
fun SharedMessageInfoDialog(
    message: SharedMessage,
    peerLabel: String,
    myDestHash: String,
    senderNameResolver: (String) -> String,
    peerSupportsReadReceipts: Boolean = false,
    onCopyHash: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.getDefault()) }
    fun formatTs(ms: Long): String = dateFormatter.format(Date(ms))

    val deliveryLabel = when {
        message.outgoing && message.peerReadAtMs > 0L -> tr("msg_info_read")
        !message.outgoing -> tr("msg_info_received")
        message.deliveryState == SharedDeliveryState.SENDING -> tr("state_sending")
        message.deliveryState == SharedDeliveryState.SENT -> tr("state_sent_direct")
        message.deliveryState == SharedDeliveryState.DELIVERED -> tr("state_delivered")
        else -> tr("msg_info_failed")
    }

    val typeLabel = when (message.kind) {
        SharedMessageKind.IMAGE -> tr("msg_info_type_image")
        SharedMessageKind.VIDEO -> tr("bubble_video")
        SharedMessageKind.AUDIO -> tr("bubble_voice_note")
        SharedMessageKind.FILE -> tr("bubble_file")
        SharedMessageKind.LOCATION -> tr("bubble_location")
        SharedMessageKind.CONTACT_CARD -> tr("bubble_contact_card")
        SharedMessageKind.TEXT -> tr("msg_info_type_text")
    }

    val myLabel = senderNameResolver(myDestHash).ifBlank { myDestHash.take(10) }
    val senderName = if (message.outgoing) {
        myLabel
    } else {
        senderNameResolver(message.senderDestHash).ifBlank { peerLabel }
    }
    val recipientName = if (message.outgoing) peerLabel else myLabel

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("msg_info_title")) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MessageInfoRow(tr("msg_info_status"), deliveryLabel)

                if (message.outgoing) {
                    MessageInfoRow(tr("msg_info_sent"), formatTs(message.timestampMs))
                    val deliverValue = when {
                        message.deliveredAtMs > 0L -> formatTs(message.deliveredAtMs)
                        message.deliveryState == SharedDeliveryState.DELIVERED ||
                            message.deliveryState == SharedDeliveryState.SENT -> tr("msg_info_confirmed")
                        message.deliveryState == SharedDeliveryState.SENDING -> tr("msg_info_pending")
                        else -> tr("msg_info_failed")
                    }
                    MessageInfoRow(tr("msg_info_delivered"), deliverValue)
                    when {
                        message.peerReadAtMs > 0L -> MessageInfoRow(tr("msg_info_read"), formatTs(message.peerReadAtMs))
                        peerSupportsReadReceipts -> MessageInfoRow(tr("msg_info_read"), tr("msg_info_unread"))
                    }
                } else {
                    MessageInfoRow(tr("msg_info_received"), formatTs(message.timestampMs))
                    MessageInfoRow(
                        tr("msg_info_read"),
                        if (message.readAtMs > 0L) formatTs(message.readAtMs) else tr("msg_info_unread"),
                    )
                }

                SharedSectionDivider(verticalPadding = 2.dp)
                MessageInfoRow(tr("msg_info_from"), senderName)
                MessageInfoRow(tr("msg_info_to"), recipientName)
                MessageInfoRow(tr("msg_info_type"), typeLabel)

                val attDetails = listOfNotNull(
                    message.attachmentName.takeIf { it.isNotBlank() },
                    formatAttachmentSize(message.attachmentSizeBytes).takeIf { it.isNotEmpty() },
                    formatInfoDurationMs(message.mediaDurationMs).takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                if (attDetails.isNotEmpty()) {
                    MessageInfoRow(tr("msg_info_attachment"), attDetails)
                }

                if (message.reactions.isNotEmpty()) {
                    val summary = message.reactions.groupBy { it.emoji }.entries.joinToString("  ") { "${it.key} ${it.value.size}" }
                    MessageInfoRow(tr("msg_info_reactions"), summary)
                }

                MessageInfoRow(tr("msg_info_encryption"), tr("msg_info_encryption_value"))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .handCursor()
                        .clickable { onCopyHash(message.messageHash) }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr("msg_info_hash"),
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
                        contentDescription = tr("action_copy"),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(tr("action_close"))
            }
        },
    )
}

@Composable
private fun MessageInfoRow(label: String, value: String) {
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
