package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.onSecondaryClick
import fr.sakemaer.relais.shared.ui.theme.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val QUICK_REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SharedMessageBubble(
    message: SharedMessage,
    senderLabel: String?,
    isPlayingVoice: Boolean,
    imageLoader: (String) -> ImageBitmap?,
    onToggleVoicePlay: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenAttachment: () -> Unit,
    onSaveAttachment: () -> Unit,
    onOpenLocation: () -> Unit,
    onAddSharedContact: () -> Unit,
    onReply: () -> Unit,
    onReact: (String) -> Unit,
    onCopyText: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    val bgColor = if (message.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fgColor = if (message.outgoing) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val timeLabel = remember(message.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestampMs))
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
        horizontalAlignment = if (message.outgoing) Alignment.End else Alignment.Start,
    ) {
        val bubbleShape = RoundedCornerShape(18.dp)
        Box {
            Surface(
                color = bgColor,
                contentColor = fgColor,
                shape = bubbleShape,
                modifier = Modifier.widthIn(max = 460.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(bubbleShape)
                        .onSecondaryClick { showMenu = true }
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                            onLongClick = { showMenu = true },
                        ),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!senderLabel.isNullOrBlank() && !message.outgoing) {
                        Text(senderLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                    if (message.replyQuote.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = message.replyQuote,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    }

                    when (message.kind) {
                        SharedMessageKind.IMAGE -> {
                            val bmp = remember(message.attachmentPath) {
                                if (message.attachmentPath.isNotBlank()) imageLoader(message.attachmentPath) else null
                            }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = message.attachmentName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .handCursor()
                                        .clickable(onClick = onOpenImage),
                                )
                            }
                            if (message.body.isNotBlank()) Text(message.body, style = MaterialTheme.typography.bodyMedium)
                        }
                        SharedMessageKind.AUDIO -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                IconButton(onClick = onToggleVoicePlay, modifier = Modifier.size(36.dp).handCursor()) {
                                    Icon(if (isPlayingVoice) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                                }
                                Column {
                                    val sec = (message.mediaDurationMs / 1000L).coerceAtLeast(1L)
                                    Text("${tr("bubble_voice_note")} · ${sec / 60}:${"%02d".format(sec % 60)}", style = MaterialTheme.typography.labelLarge)
                                    if (message.attachmentSizeBytes > 0L) {
                                        Text(formatAttachmentSize(message.attachmentSizeBytes), style = MaterialTheme.typography.labelSmall, color = fgColor.copy(alpha = 0.7f))
                                    }
                                }
                            }
                        }
                        SharedMessageKind.VIDEO,
                        SharedMessageKind.FILE,
                        -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .handCursor()
                                    .clickable(onClick = onOpenAttachment)
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    if (message.kind == SharedMessageKind.VIDEO) Icons.Default.Videocam else Icons.Default.AttachFile,
                                    contentDescription = null,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(message.attachmentName.ifBlank { "attachment" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val sizeLabel = formatAttachmentSize(message.attachmentSizeBytes)
                                    if (sizeLabel.isNotEmpty()) Text(sizeLabel, style = MaterialTheme.typography.labelSmall, color = fgColor.copy(alpha = 0.75f))
                                }
                                IconButton(onClick = onSaveAttachment, modifier = Modifier.size(32.dp).handCursor()) {
                                    Icon(Icons.Default.Download, contentDescription = tr("action_download"), modifier = Modifier.size(18.dp))
                                }
                            }
                            if (message.body.isNotBlank()) Text(message.body, style = MaterialTheme.typography.bodyMedium)
                        }
                        SharedMessageKind.LOCATION -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .handCursor()
                                    .clickable(onClick = onOpenLocation)
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Default.LocationOn, contentDescription = null, tint = Color(0xFF22A06B))
                                Column {
                                    Text(tr("bubble_location"), style = MaterialTheme.typography.titleSmall)
                                    if (message.body.isNotBlank()) Text(message.body, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        SharedMessageKind.CONTACT_CARD -> {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(message.body.ifBlank { tr("bubble_contact_card") }, style = MaterialTheme.typography.titleSmall)
                                }
                                OutlinedButton(onClick = onAddSharedContact, modifier = Modifier.handCursor()) { Text(tr("action_add_contact")) }
                            }
                        }
                        SharedMessageKind.TEXT -> {
                            Text(message.body, style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(timeLabel, style = MaterialTheme.typography.labelSmall, color = fgColor.copy(alpha = 0.7f))
                        if (message.outgoing) {
                            when {
                                message.deliveryState == SharedDeliveryState.FAILED -> Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                                message.peerReadAtMs > 0L -> Icon(Icons.Default.DoneAll, contentDescription = null, tint = Color(0xFF1A73E8), modifier = Modifier.size(15.dp))
                                message.deliveryState == SharedDeliveryState.DELIVERED -> Icon(Icons.Default.DoneAll, contentDescription = null, tint = fgColor.copy(alpha = 0.7f), modifier = Modifier.size(15.dp))
                                message.deliveryState == SharedDeliveryState.SENT -> Icon(Icons.Default.Check, contentDescription = null, tint = fgColor.copy(alpha = 0.7f), modifier = Modifier.size(15.dp))
                                else -> Icon(Icons.Default.Schedule, contentDescription = null, tint = fgColor.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
                }
            }

            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QUICK_REACTIONS.forEach { emoji ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .handCursor()
                                .clickable { showMenu = false; onReact(emoji) },
                        ) {
                            Text(text = emoji, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                DropdownMenuItem(text = { Text(tr("action_reply")) }, onClick = { showMenu = false; onReply() }, modifier = Modifier.handCursor())
                if (message.body.isNotBlank()) {
                    DropdownMenuItem(text = { Text(tr("action_copy")) }, onClick = { showMenu = false; onCopyText() }, modifier = Modifier.handCursor())
                }
                if (message.attachmentPath.isNotBlank()) {
                    DropdownMenuItem(text = { Text(tr("action_download")) }, onClick = { showMenu = false; onSaveAttachment() }, modifier = Modifier.handCursor())
                }
                DropdownMenuItem(text = { Text(tr("action_delete")) }, onClick = { showMenu = false; onDelete() }, modifier = Modifier.handCursor())
            }
        }

        if (message.reactions.isNotEmpty()) {
            val grouped = message.reactions.groupBy { it.emoji }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                grouped.forEach { (emoji, list) ->
                    Surface(
                        onClick = { onReact(emoji) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.handCursor(),
                    ) {
                        Text(
                            text = if (list.size > 1) "$emoji ${list.size}" else emoji,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
