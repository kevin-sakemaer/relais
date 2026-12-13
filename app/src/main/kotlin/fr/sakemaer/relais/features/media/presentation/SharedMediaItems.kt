package fr.sakemaer.relais.features.media.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilter
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.presentation.formatMediaDurationMs
import fr.sakemaer.relais.features.messaging.presentation.formatMediaSizeBytes
import fr.sakemaer.relais.shared.ui.components.handCursor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val sharedMediaThumbCache = LruCache<String, Bitmap>(48)

@Composable
internal fun MediaGridTile(msg: MessageModel, attachmentReader: AttachmentContentReader, onClick: () -> Unit) {
    val cacheKey = "${msg.messageKind.name}:${msg.attachmentPath}"
    val cachedThumb = sharedMediaThumbCache.get(cacheKey)
    val thumb by produceState<Bitmap?>(initialValue = cachedThumb, msg.attachmentPath, msg.messageKind) {
        if (value == null) {
            value = withContext(Dispatchers.IO) { loadThumbnail(msg, attachmentReader, cacheKey) }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        thumb?.let {
            if (MessageAttachmentPolicy.isDisplayableImage(msg.messageKind, msg.attachmentName, msg.attachmentMime)) {
                RelaisHeroImageThumbnail(
                    messageHash = msg.messageHash,
                    clipShape = RoundedCornerShape(8.dp),
                    modifier = Modifier.matchParentSize(),
                ) {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = msg.attachmentName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = msg.attachmentName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        if (msg.messageKind == MessageContentKind.VIDEO) {
            Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.55f), modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.padding(6.dp))
            }
            val dur = formatMediaDurationMs(msg.mediaDurationMs)
            if (dur.isNotEmpty()) {
                Text(
                    text = dur,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaListRow(
    msg: MessageModel,
    attachmentReader: AttachmentContentReader,
    dateLabel: String,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onSave: (() -> Unit)?,
) {
    val isImage = MessageAttachmentPolicy.isDisplayableImage(msg.messageKind, msg.attachmentName, msg.attachmentMime)
    val isVisual = isImage || msg.messageKind == MessageContentKind.VIDEO
    val cacheKey = "${msg.messageKind.name}:${msg.attachmentPath}"
    val cachedThumb = if (isVisual) sharedMediaThumbCache.get(cacheKey) else null
    val thumb by produceState<Bitmap?>(initialValue = cachedThumb, msg.attachmentPath, msg.messageKind, isImage) {
        if (isVisual && value == null) {
            value = withContext(Dispatchers.IO) { loadThumbnail(msg, attachmentReader, cacheKey) }
        }
    }
    val headline = when {
        isImage -> msg.attachmentName.ifBlank { stringResource(R.string.msg_info_type_image) }
        msg.messageKind == MessageContentKind.VIDEO -> msg.attachmentName.ifBlank { stringResource(R.string.bubble_video) }
        msg.messageKind == MessageContentKind.AUDIO -> stringResource(R.string.bubble_voice_note)
        msg.messageKind == MessageContentKind.FILE -> msg.attachmentName.ifBlank { stringResource(R.string.bubble_file) }
        msg.messageKind == MessageContentKind.LOCATION -> stringResource(if (msg.metadataJson.contains("\"live\":true")) R.string.bubble_live_location else R.string.bubble_location)
        else -> msg.body
    }
    val sub = listOfNotNull(
        formatMediaSizeBytes(msg.attachmentSizeBytes).takeIf { it.isNotEmpty() },
        formatMediaDurationMs(msg.mediaDurationMs).takeIf { it.isNotEmpty() },
        dateLabel,
    ).joinToString(" · ")

    ListItem(
        headlineContent = { Text(headline, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    if (isImage) {
                        RelaisHeroImageThumbnail(
                            messageHash = msg.messageHash,
                            clipShape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Image(
                                bitmap = thumb!!.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else {
                        Image(
                            bitmap = thumb!!.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    val icon = when {
                        isImage -> Icons.Default.Image
                        msg.messageKind == MessageContentKind.VIDEO -> Icons.Default.PlayArrow
                        msg.messageKind == MessageContentKind.AUDIO -> if (isPlaying) Icons.Default.Pause else Icons.Default.Mic
                        msg.messageKind == MessageContentKind.LOCATION -> Icons.Default.LocationOn
                        else -> Icons.AutoMirrored.Filled.InsertDriveFile
                    }
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
        trailingContent = if (onSave != null) {
            {
                IconButton(onClick = onSave) {
                    Icon(Icons.Default.Download, contentDescription = stringResource(R.string.action_save))
                }
            }
        } else null,
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(14.dp))
            .handCursor()
            .combinedClickable(onClick = onOpen, onLongClick = { onSave?.invoke() }),
    )
}

private fun loadThumbnail(
    msg: MessageModel,
    attachmentReader: AttachmentContentReader,
    cacheKey: String,
): Bitmap? {
    val isImg = MessageAttachmentPolicy.isDisplayableImage(msg.messageKind, msg.attachmentName, msg.attachmentMime)
    val decoded = if (isImg) {
        attachmentReader.readBytes(msg.attachmentPath)?.let { decodeScaledImageBitmap(it, maxDimPx = 360) }
    } else if (msg.messageKind == MessageContentKind.VIDEO) {
        attachmentReader.extractVideoThumbnailBytes(msg.attachmentPath)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    } else {
        null
    }
    if (decoded != null && cacheKey.isNotEmpty()) {
        sharedMediaThumbCache.put(cacheKey, decoded)
        if (isImg) MediaThumbnailCache.putImage(msg.attachmentPath, decoded)
    }
    return decoded
}

internal fun filterLabelRes(filter: SharedMediaFilter): Int = when (filter) {
    SharedMediaFilter.ALL -> R.string.shared_media_filter_all
    SharedMediaFilter.PHOTOS -> R.string.shared_media_filter_photos
    SharedMediaFilter.VIDEOS -> R.string.shared_media_filter_videos
    SharedMediaFilter.VOICE -> R.string.shared_media_filter_voice
    SharedMediaFilter.FILES -> R.string.shared_media_filter_files
    SharedMediaFilter.LOCATIONS -> R.string.shared_media_filter_locations
}
