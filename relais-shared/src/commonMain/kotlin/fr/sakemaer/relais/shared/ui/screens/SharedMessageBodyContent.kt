package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.media.domain.MediaThumbnailAspectPolicy
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.components.SharedLinkifiedMessageText
import fr.sakemaer.relais.shared.ui.components.buildHighlightedSearchAnnotatedString
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SharedMessageBodyContent(
    message: SharedMessage,
    fgColor: Color,
    isPlayingVoice: Boolean,
    imageLoader: (String) -> ImageBitmap?,
    videoThumbLoader: ((String) -> ImageBitmap?)? = null,
    cachedVideoThumbLoader: ((String) -> ImageBitmap?)? = null,
    onToggleVoicePlay: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenAttachment: () -> Unit,
    onSaveAttachment: () -> Unit,
    onOpenLocation: () -> Unit,
    onAddSharedContact: () -> Unit,
    onOpenUrl: (String) -> Unit = {},
    onLongPress: () -> Unit = {},
    searchQuery: String = "",
    onSearchResultClick: (() -> Unit)? = null,
) {
    val isSearchMode = onSearchResultClick != null
    val hlBg = MaterialTheme.colorScheme.tertiaryContainer
    val hlFg = MaterialTheme.colorScheme.onTertiaryContainer
    val tapImage = onSearchResultClick ?: onOpenImage
    val tapAttachment = onSearchResultClick ?: onOpenAttachment
    val tapVoice = onSearchResultClick ?: onToggleVoicePlay
    val tapLocation = onSearchResultClick ?: onOpenLocation
    val tapAddContact = onSearchResultClick ?: onAddSharedContact
    when (message.kind) {
        SharedMessageKind.IMAGE -> {
            val previewMeta = remember(message.metadataJson) { MediaPreviewMetadata.parse(message.metadataJson) }
            val bmp = remember(message.attachmentPath) {
                if (message.attachmentPath.isNotBlank()) imageLoader(message.attachmentPath) else null
            }
            if (bmp != null || previewMeta.hasValidDimensions) {
                val thumbBox = MediaThumbnailAspectPolicy.computeThumbnailSize(
                    intrinsicWidth = previewMeta.width.takeIf { it > 0 } ?: (bmp?.width ?: 0),
                    intrinsicHeight = previewMeta.height.takeIf { it > 0 } ?: (bmp?.height ?: 0),
                    maxWidthDp = 320f,
                    maxHeightDp = 360f,
                )
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = message.attachmentName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(width = thumbBox.widthDp.dp, height = thumbBox.heightDp.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .handCursor()
                            .clickable(onClick = tapImage),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(width = thumbBox.widthDp.dp, height = thumbBox.heightDp.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .handCursor()
                            .clickable(onClick = tapImage),
                    )
                }
            }
            if (message.body.isNotBlank()) SharedLinkifiedMessageText(
                text = message.body,
                style = MaterialTheme.typography.bodyMedium,
                color = fgColor,
                linkColor = MaterialTheme.colorScheme.primary,
                onOpenUrl = onOpenUrl,
                onLongPress = onLongPress,
                highlightQuery = searchQuery,
                linksEnabled = !isSearchMode,
            )
        }
        SharedMessageKind.AUDIO -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = tapVoice, modifier = Modifier.size(36.dp).handCursor()) {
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
        SharedMessageKind.VIDEO -> {
            val previewMeta = remember(message.metadataJson) { MediaPreviewMetadata.parse(message.metadataJson) }
            val cachedThumb = remember(message.attachmentPath) {
                if (cachedVideoThumbLoader != null && message.attachmentPath.isNotBlank()) {
                    cachedVideoThumbLoader(message.attachmentPath)
                } else null
            }
            val thumbState by produceState((cachedThumb != null) to cachedThumb, message.attachmentPath, videoThumbLoader) {
                if (value.second == null) {
                    val loadedBmp = if (videoThumbLoader != null && message.attachmentPath.isNotBlank()) {
                        withContext(Dispatchers.IO) { videoThumbLoader(message.attachmentPath) }
                    } else null
                    value = true to loadedBmp
                }
            }
            val (thumbLoaded, thumbBmp) = thumbState
            if (thumbBmp != null || previewMeta.hasValidDimensions || (!thumbLoaded && videoThumbLoader != null && message.attachmentPath.isNotBlank())) {
                val thumbBox = MediaThumbnailAspectPolicy.computeThumbnailSize(
                    intrinsicWidth = previewMeta.width.takeIf { it > 0 } ?: (thumbBmp?.width ?: 0),
                    intrinsicHeight = previewMeta.height.takeIf { it > 0 } ?: (thumbBmp?.height ?: 0),
                    maxWidthDp = 320f,
                    maxHeightDp = 360f,
                )
                Box(
                    modifier = Modifier
                        .size(width = thumbBox.widthDp.dp, height = thumbBox.heightDp.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                        .handCursor()
                        .clickable(onClick = tapAttachment),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumbBmp != null) {
                        Image(
                            bitmap = thumbBmp,
                            contentDescription = message.attachmentName.ifBlank { tr("bubble_video") },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.6f), modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.padding(10.dp))
                    }
                    if (message.mediaDurationMs > 0L) {
                        val sec = (message.mediaDurationMs / 1000L).toInt()
                        Text(
                            text = "%d:%02d".format(sec / 60, sec % 60),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .handCursor()
                        .clickable(onClick = tapAttachment)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = null)
                    Column(modifier = Modifier.weight(1f)) {
                        val videoTitle = message.attachmentName.ifBlank { tr("bubble_video") }
                        Text(
                            text = if (isSearchMode && searchQuery.isNotBlank()) buildHighlightedSearchAnnotatedString(videoTitle, searchQuery, hlBg, hlFg) else androidx.compose.ui.text.AnnotatedString(videoTitle),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sizeLabel = formatAttachmentSize(message.attachmentSizeBytes)
                        if (sizeLabel.isNotEmpty()) Text(sizeLabel, style = MaterialTheme.typography.labelSmall, color = fgColor.copy(alpha = 0.75f))
                    }
                }
            }
            if (message.body.isNotBlank()) SharedLinkifiedMessageText(
                text = message.body,
                style = MaterialTheme.typography.bodyMedium,
                color = fgColor,
                linkColor = MaterialTheme.colorScheme.primary,
                onOpenUrl = onOpenUrl,
                onLongPress = onLongPress,
                highlightQuery = searchQuery,
                linksEnabled = !isSearchMode,
            )
        }
        SharedMessageKind.FILE -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .handCursor()
                    .clickable(onClick = tapAttachment)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Default.AttachFile, contentDescription = null)
                Column(modifier = Modifier.weight(1f)) {
                    val fileTitle = message.attachmentName.ifBlank { "attachment" }
                    Text(
                        text = if (isSearchMode && searchQuery.isNotBlank()) buildHighlightedSearchAnnotatedString(fileTitle, searchQuery, hlBg, hlFg) else androidx.compose.ui.text.AnnotatedString(fileTitle),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sizeLabel = formatAttachmentSize(message.attachmentSizeBytes)
                    if (sizeLabel.isNotEmpty()) Text(sizeLabel, style = MaterialTheme.typography.labelSmall, color = fgColor.copy(alpha = 0.75f))
                }
                if (!isSearchMode) {
                    IconButton(onClick = onSaveAttachment, modifier = Modifier.size(32.dp).handCursor()) {
                        Icon(Icons.Default.Download, contentDescription = tr("action_download"), modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (message.body.isNotBlank()) SharedLinkifiedMessageText(
                text = message.body,
                style = MaterialTheme.typography.bodyMedium,
                color = fgColor,
                linkColor = MaterialTheme.colorScheme.primary,
                onOpenUrl = onOpenUrl,
                onLongPress = onLongPress,
                highlightQuery = searchQuery,
                linksEnabled = !isSearchMode,
            )
        }
        SharedMessageKind.LOCATION -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .handCursor()
                    .clickable(onClick = tapLocation)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Default.LocationOn, contentDescription = null, tint = Color(0xFF22A06B))
                Column {
                    Text(tr("bubble_location"), style = MaterialTheme.typography.titleSmall)
                    if (message.body.isNotBlank()) SharedLinkifiedMessageText(
                        text = message.body,
                        style = MaterialTheme.typography.bodySmall,
                        color = fgColor,
                        linkColor = MaterialTheme.colorScheme.primary,
                        onOpenUrl = onOpenUrl,
                        onLongPress = onLongPress,
                        highlightQuery = searchQuery,
                        linksEnabled = !isSearchMode,
                    )
                }
            }
        }
        SharedMessageKind.CONTACT_CARD -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.PersonAdd, contentDescription = null)
                Column(modifier = Modifier.weight(1f)) {
                    val cardTitle = message.body.ifBlank { tr("bubble_contact_card") }
                    Text(
                        text = if (isSearchMode && searchQuery.isNotBlank()) buildHighlightedSearchAnnotatedString(cardTitle, searchQuery, hlBg, hlFg) else androidx.compose.ui.text.AnnotatedString(cardTitle),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                if (!isSearchMode) {
                    OutlinedButton(onClick = tapAddContact, modifier = Modifier.handCursor()) { Text(tr("action_add_contact")) }
                }
            }
        }
        SharedMessageKind.TEXT -> {
            SharedLinkifiedMessageText(
                text = message.body,
                style = MaterialTheme.typography.bodyMedium,
                color = fgColor,
                linkColor = MaterialTheme.colorScheme.primary,
                onOpenUrl = onOpenUrl,
                onLongPress = onLongPress,
                highlightQuery = searchQuery,
                linksEnabled = !isSearchMode,
            )
        }
    }
}
