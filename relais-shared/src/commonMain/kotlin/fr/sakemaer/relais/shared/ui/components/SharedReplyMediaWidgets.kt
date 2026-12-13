package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.ReplyQuoteDisplay
import fr.sakemaer.relais.features.messaging.domain.ReplyQuotePolicy
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun sharedReplyRichDisplay(
    kindCode: String,
    body: String,
    attachmentName: String,
    attachmentMime: String,
    attachmentSizeBytes: Long,
    mediaDurationMs: Long,
): ReplyQuoteDisplay = ReplyQuotePolicy.resolveRichDisplay(
    kindCode = kindCode,
    body = body,
    attachmentName = attachmentName,
    attachmentMime = attachmentMime,
    attachmentSizeLabel = formatAttachmentSize(attachmentSizeBytes),
    mediaDurationMs = mediaDurationMs,
    photoLabel = tr("msg_info_type_image"),
    videoLabel = tr("bubble_video"),
    voiceNoteLabel = tr("bubble_voice_note"),
    fileLabel = tr("bubble_file"),
    locationLabel = tr("bubble_location"),
    contactCardLabel = tr("bubble_contact_card"),
    fallbackLabel = tr("action_reply"),
)

@Composable
fun SharedReplyMediaThumbnail(
    bitmap: ImageBitmap?,
    isVideo: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(40.dp)
            .clip(shape)
            .background(if (isVideo) Color.Black else MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = tr(if (isVideo) "bubble_video" else "msg_info_type_image"),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = if (isVideo) Icons.Default.Videocam else Icons.Default.Image,
                contentDescription = tr(if (isVideo) "bubble_video" else "msg_info_type_image"),
                tint = if (isVideo) Color.White.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        if (isVideo && bitmap != null) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SharedReplyFileIcon(modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
            contentDescription = tr("bubble_file"),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun SharedReplyVoicePlayButton(
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .handCursor()
            .clickable(onClick = onTogglePlay),
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = tr("bubble_voice_note"),
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
fun SharedReplyVoiceBadge(modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
    ) {
        Icon(
            imageVector = Icons.Default.Mic,
            contentDescription = tr("bubble_voice_note"),
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(18.dp),
        )
    }
}
