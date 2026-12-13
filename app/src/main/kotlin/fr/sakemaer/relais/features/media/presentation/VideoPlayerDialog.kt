package fr.sakemaer.relais.features.media.presentation

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

@Composable
fun VideoPlayerDialog(
    attachmentPath: String,
    attachmentReader: AttachmentContentReader,
    fileName: String = "video.mp4",
    onSaveToDevice: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var tempFile by remember(attachmentPath) { mutableStateOf<File?>(null) }

    LaunchedEffect(attachmentPath, fileName) {
        val ext = fileName.substringAfterLast('.', "mp4")
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .ifBlank { "mp4" }
        val tmp = File(context.cacheDir, "play_${UUID.randomUUID()}.$ext")
        val ok = withContext(Dispatchers.IO) {
            attachmentReader.exportToTempFile(attachmentPath, tmp.absolutePath)
        }
        if (ok) tempFile = tmp else tmp.delete()
    }

    val player = remember(tempFile) {
        tempFile?.let { f ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
                prepare()
                playWhenReady = true
            }
        }
    }

    DisposableEffect(tempFile) {
        onDispose {
            player?.release()
            tempFile?.delete()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            if (player != null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                        }
                    },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(12.dp),
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White)
                }
                Box(modifier = Modifier.weight(1f))
                IconButton(onClick = onSaveToDevice) {
                    Icon(Icons.Default.Download, contentDescription = stringResource(R.string.action_save), tint = Color.White)
                }
            }
        }
    }
}
