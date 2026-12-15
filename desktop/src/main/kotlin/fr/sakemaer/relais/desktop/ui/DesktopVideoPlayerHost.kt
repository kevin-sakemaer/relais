package fr.sakemaer.relais.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopVideoPlayerState
import fr.sakemaer.relais.desktop.platform.DesktopVideoPlayerEngine
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.ui.screens.SharedVideoPlayerDialog
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun DesktopVideoPlayerHost(
    message: SharedMessage,
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    var tempFile by remember(message.messageHash) { mutableStateOf<File?>(null) }
    var posterFrame by remember(message.messageHash) { mutableStateOf<ImageBitmap?>(null) }
    var exportFailed by remember(message.messageHash) { mutableStateOf(false) }

    LaunchedEffect(message.messageHash, message.attachmentPath) {
        exportFailed = false
        posterFrame = withContext(Dispatchers.IO) {
            controller.media.loadVaultVideoThumbnailBitmap(message.attachmentPath)
        }
        val exported = withContext(Dispatchers.IO) {
            controller.media.exportVaultVideoToTempFile(
                vaultName = message.attachmentPath,
                fileName = message.attachmentName,
                mimeType = message.attachmentMime,
            )
        }
        if (exported != null) tempFile = exported else exportFailed = true
    }

    val activeFile = tempFile
    val engine = remember(activeFile) {
        activeFile?.let { f -> DesktopVideoPlayerEngine(f, message.mediaDurationMs).also { it.start() } }
    }

    DisposableEffect(activeFile, engine) {
        onDispose {
            engine?.close()
            activeFile?.let { runCatching { it.delete() } }
        }
    }

    val playerState by (engine?.state?.collectAsState()
        ?: remember { mutableStateOf(DesktopVideoPlayerState(durationMs = message.mediaDurationMs)) })
    val errText = if (exportFailed) tr("video_playback_error") else playerState.errorMessage

    SharedVideoPlayerDialog(
        fileName = message.attachmentName,
        frame = playerState.frame,
        posterFrame = posterFrame,
        isLoading = engine == null || playerState.isLoading,
        isPlaying = playerState.isPlaying,
        isEnded = playerState.isEnded,
        isMuted = playerState.isMuted,
        positionMs = playerState.positionMs,
        durationMs = playerState.durationMs,
        errorMessage = errText,
        onTogglePlayPause = { engine?.togglePlayPause() },
        onSeekTo = { target -> engine?.seekTo(target) },
        onToggleMute = { engine?.toggleMute() },
        onSave = {
            val target = controller.platform.pickSaveFile(message.attachmentName.ifBlank { "video.mp4" })
            if (target != null) controller.saveVaultFileTo(message, target)
        },
        onOpenExternal = { controller.openVaultFileExternally(message) },
        onDismiss = onDismiss,
    )
}
