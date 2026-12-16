package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentDisplay
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentKind
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.theme.tr

data class SharedPendingAttachment(
    val display: PendingAttachmentDisplay,
    val previewBitmap: ImageBitmap? = null,
)

/**
 * Compact staged-attachment preview bar with a top-right remove cross and optional image preview.
 */
@Composable
fun SharedPendingAttachmentBanner(
    attachment: SharedPendingAttachment,
    onRemove: () -> Unit,
    onPreviewImage: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val display = attachment.display
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .testTag("pending_attachment_banner"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (display.kind == PendingAttachmentKind.FILE) {
                PendingFileCard(
                    display = display,
                    onRemove = onRemove,
                )
            } else {
                PendingVisualRow(
                    attachment = attachment,
                    onRemove = onRemove,
                    onPreviewImage = onPreviewImage,
                )
            }
        }
    }
}

@Composable
private fun PendingVisualRow(
    attachment: SharedPendingAttachment,
    onRemove: () -> Unit,
    onPreviewImage: (() -> Unit)?,
) {
    val display = attachment.display
    val canPreview = display.kind == PendingAttachmentKind.IMAGE &&
        onPreviewImage != null &&
        attachment.previewBitmap != null
    val durationBadge = PendingAttachmentPolicy.formatDurationBadge(display.durationMs)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(modifier = Modifier.size(88.dp)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (display.kind == PendingAttachmentKind.VIDEO) {
                            Color.Black
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    )
                    .then(
                        if (canPreview) {
                            Modifier
                                .handCursor()
                                .clickable(onClick = { onPreviewImage?.invoke() })
                                .testTag("pending_attachment_preview")
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = attachment.previewBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = display.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = if (display.kind == PendingAttachmentKind.VIDEO) Icons.Default.Videocam else Icons.Default.Image,
                        contentDescription = null,
                        tint = if (display.kind == PendingAttachmentKind.VIDEO) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (display.kind == PendingAttachmentKind.VIDEO) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.6f),
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.padding(4.dp),
                        )
                    }
                    if (durationBadge != null) {
                        Text(
                            text = durationBadge,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(4.dp)
                                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            PendingRemoveCrossBadge(
                onRemove = onRemove,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = display.fileName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sizeLabel = formatAttachmentSize(display.sizeBytes)
            if (sizeLabel.isNotEmpty()) {
                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PendingFileCard(
    display: PendingAttachmentDisplay,
    onRemove: () -> Unit,
) {
    Box(modifier = Modifier.widthIn(min = 180.dp, max = 320.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 34.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = display.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sizeLabel = formatAttachmentSize(display.sizeBytes)
                    if (sizeLabel.isNotEmpty()) {
                        Text(
                            text = sizeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        PendingRemoveCrossBadge(
            onRemove = onRemove,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp),
        )
    }
}

@Composable
private fun PendingRemoveCrossBadge(
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.72f))
            .handCursor()
            .clickable(onClick = onRemove)
            .testTag("pending_attachment_remove"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = tr("action_remove_attachment"),
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Full-screen staged image preview dialog (Option C) shown when tapping a pending photo.
 */
@Composable
fun SharedPendingImagePreviewDialog(
    bitmap: ImageBitmap,
    fileName: String,
    onDismiss: () -> Unit,
    dialogEffect: @Composable () -> Unit = {},
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        dialogEffect()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .testTag("pending_image_preview_dialog"),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap,
                contentDescription = fileName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 60.dp, bottom = 20.dp, start = 16.dp, end = 16.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = fileName,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                )
                FilledTonalIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .handCursor()
                        .testTag("pending_image_preview_close"),
                ) {
                    Icon(Icons.Default.Close, contentDescription = tr("action_close"))
                }
            }
        }
    }
}
