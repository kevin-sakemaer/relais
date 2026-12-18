package fr.sakemaer.relais.features.messaging.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.media.domain.MediaThumbnailAspectPolicy
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.media.presentation.MediaThumbnailCache
import fr.sakemaer.relais.features.media.presentation.RelaisHeroImageThumbnail
import fr.sakemaer.relais.features.media.presentation.decodeScaledImageBitmap
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import androidx.compose.ui.text.AnnotatedString
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.shared.ui.components.buildHighlightedSearchAnnotatedString
import fr.sakemaer.relais.ui.components.RelaisAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageMediaContent(
    message: MessageModel,
    attachmentReader: AttachmentContentReader,
    isPlayingAudio: Boolean,
    isContactAlreadyAdded: (destHash: String) -> Boolean,
    onOpenImage: (MessageModel) -> Unit,
    onOpenVideo: (MessageModel) -> Unit,
    onToggleVoicePlay: (MessageModel) -> Unit,
    onSaveOrOpenFile: (MessageModel) -> Unit,
    onOpenLocation: (lat: Double, lon: Double, isLive: Boolean) -> Unit,
    onAddSharedContact: (destHash: String, name: String, pk: String) -> Unit,
    onLongPress: (MessageModel) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    searchQuery: String = "",
    onSearchResultClick: (() -> Unit)? = null,
) {
    val isSearchMode = onSearchResultClick != null
    val hlBg = MaterialTheme.colorScheme.tertiaryContainer
    val hlFg = MaterialTheme.colorScheme.onTertiaryContainer
    val longPressHandler: (MessageModel) -> Unit = if (isSearchMode) { {} } else onLongPress
    if (MessageAttachmentPolicy.isDisplayableImage(
            kind = message.messageKind,
            fileName = message.attachmentName,
            mimeType = message.attachmentMime,
        )
    ) {
        ImageThumbnailContent(
            message = message, attachmentReader = attachmentReader,
            onOpenImage = { if (isSearchMode) onSearchResultClick() else onOpenImage(it) },
            onLongPress = longPressHandler, enableLongClick = !isSearchMode,
        )
    } else when (message.messageKind) {
        MessageContentKind.VIDEO -> {
            val cachedThumb = remember(message.attachmentPath) { MediaThumbnailCache.getVideo(message.attachmentPath) }
            val previewMeta = remember(message.metadataJson) { MediaPreviewMetadata.parse(message.metadataJson) }
            val thumb by produceState(cachedThumb, message.attachmentPath, message.attachmentName) {
                if (value == null && message.attachmentPath.isNotBlank()) {
                    val decoded = withContext(Dispatchers.IO) {
                        val tb = attachmentReader.extractVideoThumbnailBytes(message.attachmentPath) ?: return@withContext null
                        BitmapFactory.decodeByteArray(tb, 0, tb.size)
                    }
                    if (decoded != null) MediaThumbnailCache.putVideo(message.attachmentPath, decoded)
                    value = decoded
                }
            }
            val thumbBox = MediaThumbnailAspectPolicy.computeThumbnailSize(
                intrinsicWidth = previewMeta.width.takeIf { it > 0 } ?: (thumb?.width ?: 0),
                intrinsicHeight = previewMeta.height.takeIf { it > 0 } ?: (thumb?.height ?: 0),
            )
            Box(
                modifier = Modifier
                    .size(width = thumbBox.widthDp.dp, height = thumbBox.heightDp.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black)
                    .combinedClickable(onClick = { onSearchResultClick?.invoke() ?: onOpenVideo(message) }, onLongClick = if (isSearchMode) null else { { onLongPress(message) } }),
                contentAlignment = Alignment.Center,
            ) {
                thumb?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = stringResource(R.string.bubble_video),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.6f), modifier = Modifier.size(48.dp)) {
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
        }

        MessageContentKind.AUDIO -> {
            val durSec = (message.mediaDurationMs / 1000L).toInt().coerceAtLeast(1)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.widthIn(min = 160.dp, max = 240.dp),
            ) {
                IconButton(onClick = { onSearchResultClick?.invoke() ?: onToggleVoicePlay(message) }, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = if (isPlayingAudio) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.bubble_voice_note),
                    )
                }
                Column {
                    Text(stringResource(R.string.bubble_voice_note), style = MaterialTheme.typography.labelMedium)
                    Text("%d:%02d".format(durSec / 60, durSec % 60), style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        MessageContentKind.FILE -> {
            val sizeKb = (message.attachmentSizeBytes / 1024L).coerceAtLeast(1L)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .then(
                        if (isSearchMode) Modifier.clickable(onClick = onSearchResultClick!!)
                        else Modifier.combinedClickable(onClick = { onSaveOrOpenFile(message) }, onLongClick = { onLongPress(message) }),
                    )
                    .padding(4.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, modifier = Modifier.size(28.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val fName = message.attachmentName.ifBlank { stringResource(R.string.bubble_file) }
                    Text(
                        text = if (isSearchMode && searchQuery.isNotBlank()) buildHighlightedSearchAnnotatedString(fName, searchQuery, hlBg, hlFg) else AnnotatedString(fName),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("$sizeKb KB", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        MessageContentKind.LOCATION -> {
            val parsed = remember(message.metadataJson) {
                runCatching {
                    val o = JSONObject(message.metadataJson)
                    Triple(o.getDouble("lat"), o.getDouble("lon"), o.optBoolean("live", false))
                }.getOrNull()
            }
            if (parsed != null) {
                val (lat, lon, isLive) = parsed
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier
                        .widthIn(min = 190.dp, max = 250.dp)
                        .combinedClickable(onClick = { onSearchResultClick?.invoke() ?: onOpenLocation(lat, lon, isLive) }, onLongClick = if (isSearchMode) null else { { onLongPress(message) } }),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = if (isLive) Color(0xFF22A06B) else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp),
                        )
                        Column {
                            Text(
                                text = stringResource(if (isLive) R.string.bubble_live_location else R.string.bubble_location),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "%.4f, %.4f".format(lat, lon),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        MessageContentKind.CONTACT_CARD -> {
            val card = remember(message.metadataJson) {
                runCatching {
                    val o = JSONObject(message.metadataJson)
                    Triple(
                        o.getString("dest"),
                        o.optString("name", "Contact"),
                        o.optString("pk", ""),
                    )
                }.getOrNull()
            }
            if (card != null) {
                val (dest, name, pk) = card
                val already = isContactAlreadyAdded(dest)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    modifier = Modifier.widthIn(min = 200.dp, max = 250.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RelaisAvatar(name = name, idHint = dest, size = 36.dp)
                            Column {
                                Text(
                                    text = if (isSearchMode && searchQuery.isNotBlank()) buildHighlightedSearchAnnotatedString(name, searchQuery, hlBg, hlFg) else AnnotatedString(name),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    stringResource(R.string.bubble_contact_card),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (!already) {
                            if (!isSearchMode) {
                                Button(onClick = { onAddSharedContact(dest, name, pk) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.action_add_contact))
                                }
                            }
                        } else {
                            Text(
                                text = stringResource(R.string.action_added),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }

        else -> Unit
    }
    if (message.body.isNotBlank() && message.messageKind != MessageContentKind.CONTACT_CARD) {
        if (message.messageKind != MessageContentKind.TEXT) Spacer(Modifier.height(6.dp))
        LinkifiedMessageText(
            text = message.body, style = MaterialTheme.typography.bodyLarge, color = LocalContentColor.current,
            linkColor = MaterialTheme.colorScheme.primary, onOpenUrl = onOpenUrl,
            onLongPress = { longPressHandler(message) }, highlightQuery = searchQuery, linksEnabled = !isSearchMode,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImageThumbnailContent(
    message: MessageModel,
    attachmentReader: AttachmentContentReader,
    onOpenImage: (MessageModel) -> Unit,
    onLongPress: (MessageModel) -> Unit,
    enableLongClick: Boolean = true,
) {
    val cachedBmp = remember(message.attachmentPath) { MediaThumbnailCache.getImage(message.attachmentPath) }
    val previewMeta = remember(message.metadataJson) { MediaPreviewMetadata.parse(message.metadataJson) }
    val imageState by produceState((cachedBmp != null) to cachedBmp, message.attachmentPath) {
        if (value.second == null) {
            val decoded = withContext(Dispatchers.IO) {
                val bytes = attachmentReader.readBytes(message.attachmentPath)
                bytes?.let { decodeScaledImageBitmap(it, maxDimPx = 720) }
            }
            if (decoded != null) MediaThumbnailCache.putImage(message.attachmentPath, decoded)
            value = true to decoded
        }
    }
    val (loaded, bmp) = imageState
    if (bmp != null || !loaded) {
        val thumbBox = MediaThumbnailAspectPolicy.computeThumbnailSize(
            intrinsicWidth = previewMeta.width.takeIf { it > 0 } ?: (bmp?.width ?: 0),
            intrinsicHeight = previewMeta.height.takeIf { it > 0 } ?: (bmp?.height ?: 0),
        )
        Box(
            modifier = Modifier
                .size(width = thumbBox.widthDp.dp, height = thumbBox.heightDp.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .combinedClickable(onClick = { onOpenImage(message) }, onLongClick = if (enableLongClick) { { onLongPress(message) } } else null),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                RelaisHeroImageThumbnail(
                    messageHash = message.messageHash,
                    clipShape = RoundedCornerShape(12.dp),
                    modifier = Modifier.matchParentSize(),
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = message.attachmentName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.size(32.dp),
                )
            }
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .widthIn(max = 220.dp)
                .clip(RoundedCornerShape(10.dp))
                .combinedClickable(onClick = { onOpenImage(message) }, onLongClick = if (enableLongClick) { { onLongPress(message) } } else null)
                .padding(6.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, modifier = Modifier.size(26.dp))
            Text(
                text = message.attachmentName.ifBlank { stringResource(R.string.msg_info_type_image) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
