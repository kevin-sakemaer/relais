package fr.sakemaer.relais.features.media.presentation

import android.net.Uri
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var tempFile by remember(attachmentPath) { mutableStateOf<File?>(null) }
    var isExporting by remember(attachmentPath) { mutableStateOf(true) }
    var playbackError by remember(attachmentPath) { mutableStateOf<String?>(null) }
    var playerViewRef by remember(attachmentPath) { mutableStateOf<PlayerView?>(null) }

    LaunchedEffect(attachmentPath, fileName) {
        isExporting = true
        playbackError = null
        val ext = fileName.substringAfterLast('.', "mp4")
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .ifBlank { "mp4" }
        val tmp = File(context.cacheDir, "play_${UUID.randomUUID()}.$ext")
        var assigned = false
        try {
            val ok = withContext(Dispatchers.IO) {
                attachmentReader.exportToTempFile(attachmentPath, tmp.absolutePath)
            }
            if (ok && tmp.isFile && tmp.length() > 0L) {
                tempFile = tmp
                assigned = true
            } else {
                playbackError = context.getString(R.string.video_playback_error)
            }
        } finally {
            if (!assigned) runCatching { tmp.delete() }
            isExporting = false
        }
    }

    val activeFile = tempFile
    val player = remember(activeFile) {
        activeFile?.let { f ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
                playWhenReady = true
                prepare()
            }
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.localizedMessage ?: context.getString(R.string.video_playback_error)
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
        }
    }

    DisposableEffect(lifecycleOwner, player, playerViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                -> player?.pause()
                Lifecycle.Event.ON_RESUME -> playerViewRef?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(activeFile, player) {
        onDispose {
            playerViewRef?.player = null
            player?.release()
            activeFile?.delete()
        }
    }

    val openExternally: () -> Unit = {
        scope.launch {
            attachmentReader.openAttachment(
                attachmentPath = attachmentPath,
                fileName = fileName.ifBlank { "video.mp4" },
                mimeType = "video/*",
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ForceLightSystemBarIconsEffect(active = true)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            if (player != null && playbackError == null) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .navigationBarsPadding(),
                    factory = { ctx ->
                        val view = LayoutInflater.from(ctx)
                            .inflate(R.layout.relais_video_player_view, null, false) as PlayerView
                        view.player = player
                        playerViewRef = view
                        view
                    },
                    update = { view ->
                        if (view.player !== player) view.player = player
                    },
                    onRelease = { view ->
                        view.player = null
                        if (playerViewRef === view) playerViewRef = null
                    },
                )
            } else if (isExporting) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (playbackError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = playbackError ?: stringResource(R.string.video_playback_error),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = openExternally) {
                        Text(stringResource(R.string.action_open_external))
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(12.dp),
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close), tint = Color.White)
                }
                Box(modifier = Modifier.weight(1f))
                IconButton(onClick = openExternally) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = stringResource(R.string.action_open_external),
                        tint = Color.White,
                    )
                }
                IconButton(onClick = onSaveToDevice) {
                    Icon(Icons.Default.Download, contentDescription = stringResource(R.string.action_save), tint = Color.White)
                }
            }
        }
    }
}
