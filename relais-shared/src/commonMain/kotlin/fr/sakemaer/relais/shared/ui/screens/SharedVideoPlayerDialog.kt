package fr.sakemaer.relais.shared.ui.screens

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedVideoPlayerDialog(
    fileName: String,
    frame: ImageBitmap?,
    posterFrame: ImageBitmap?,
    isLoading: Boolean,
    isPlaying: Boolean,
    isEnded: Boolean,
    isMuted: Boolean,
    positionMs: Long,
    durationMs: Long,
    errorMessage: String?,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleMute: () -> Unit,
    onSave: () -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val activeBitmap = frame ?: posterFrame
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val totalMs = durationMs.coerceAtLeast(positionMs).coerceAtLeast(0L)
    val currentFraction = if (isDragging) {
        dragFraction
    } else if (totalMs > 0L) {
        (positionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .testTag("shared_video_player"),
            contentAlignment = Alignment.Center,
        ) {
            if (errorMessage != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .padding(24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    Text(
                        text = errorMessage,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(onClick = onOpenExternal, modifier = Modifier.handCursor()) {
                        Text(tr("action_open_external"))
                    }
                }
            } else if (activeBitmap != null) {
                Image(
                    bitmap = activeBitmap,
                    contentDescription = fileName.ifBlank { tr("bubble_video") },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 64.dp, bottom = 84.dp, start = 24.dp, end = 24.dp)
                        .handCursor()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onTogglePlayPause,
                        ),
                )
                if (isLoading && frame == null) {
                    CircularProgressIndicator(color = Color.White)
                }
            } else {
                CircularProgressIndicator(color = Color.White)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = fileName.ifBlank { tr("bubble_video") },
                    color = Color.White.copy(alpha = 0.88f),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalIconButton(onClick = onOpenExternal, modifier = Modifier.handCursor()) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = tr("action_open_external"))
                    }
                    FilledTonalIconButton(onClick = onSave, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Download, contentDescription = tr("action_download"))
                    }
                    FilledTonalIconButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Close, contentDescription = tr("action_close"))
                    }
                }
            }

            if (errorMessage == null) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        IconButton(onClick = onTogglePlayPause, modifier = Modifier.handCursor()) {
                            Icon(
                                imageVector = when {
                                    isEnded -> Icons.Default.Replay
                                    isPlaying -> Icons.Default.Pause
                                    else -> Icons.Default.PlayArrow
                                },
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                            )
                        }
                        val shownPosMs = if (isDragging && totalMs > 0L) (dragFraction * totalMs).toLong() else positionMs
                        Text(formatClockMs(shownPosMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = currentFraction,
                            onValueChange = { frac ->
                                isDragging = true
                                dragFraction = frac.coerceIn(0f, 1f)
                            },
                            onValueChangeFinished = {
                                val target = (dragFraction * totalMs).toLong().coerceIn(0L, totalMs)
                                isDragging = false
                                onSeekTo(target)
                            },
                            enabled = totalMs > 0L,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                            modifier = Modifier.weight(1f).handCursor(),
                        )
                        Text(formatClockMs(totalMs), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium)
                        IconButton(onClick = onToggleMute, modifier = Modifier.handCursor()) {
                            Icon(
                                imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatClockMs(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(sec / 60L, sec % 60L)
}
