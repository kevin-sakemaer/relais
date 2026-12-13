package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
internal fun SharedMessageBodyContent(
    message: SharedMessage,
    fgColor: Color,
    isPlayingVoice: Boolean,
    imageLoader: (String) -> ImageBitmap?,
    onToggleVoicePlay: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenAttachment: () -> Unit,
    onSaveAttachment: () -> Unit,
    onOpenLocation: () -> Unit,
    onAddSharedContact: () -> Unit,
) {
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
                    Text(
                        message.attachmentName.ifBlank { "attachment" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
}
