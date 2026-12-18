package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.shared.ui.components.SharedMenuActionItem
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

/**
 * Cross-platform Compose Multiplatform video stage for Desktop (and reusable layouts),
 * rendering remote Skia [ImageBitmap] frames, local PiP webcam preview, webcam switcher,
 * codec/resolution badge, and audio-fallback notices.
 */
@Composable
fun SharedVideoCallStage(
    callerLabel: String,
    videoSnapshot: VideoCallSnapshot,
    remoteFrame: ImageBitmap?,
    localFrame: ImageBitmap?,
    availableWebcams: List<Pair<String, String>>,
    selectedWebcamId: String?,
    onSelectWebcam: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var showCamMenu by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF101317)),
    ) {
        if (videoSnapshot.remoteVideoEnabled && remoteFrame != null) {
            Image(
                bitmap = remoteFrame,
                contentDescription = callerLabel,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SharedRelaisAvatar(name = callerLabel.ifBlank { "?" }, size = 96.dp)
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.VideocamOff,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = tr("calls_video_peer_camera_off"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
            }
        }

        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val codecLabel = videoSnapshot.negotiatedCodec?.label
            if (codecLabel != null) {
                Surface(color = Color.Black.copy(alpha = 0.58f), shape = RoundedCornerShape(10.dp)) {
                    Text(
                        text = "$codecLabel · ${videoSnapshot.activeProfile.shortLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            if (videoSnapshot.isAudioFallbackActive) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        text = tr("calls_video_audio_fallback"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            } else if (videoSnapshot.videoBlockedReason.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        text = tr("calls_video_blocked_radio"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (videoSnapshot.localVideoEnabled) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .size(width = 192.dp, height = 108.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black),
            ) {
                if (localFrame != null) {
                    Image(
                        bitmap = localFrame,
                        contentDescription = tr("calls_camera_on"),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (availableWebcams.size > 1 && onSelectWebcam != null) {
                    Box(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                        IconButton(
                            onClick = { showCamMenu = true },
                            modifier = Modifier.size(28.dp).handCursor(),
                        ) {
                            Icon(Icons.Default.Videocam, contentDescription = tr("calls_video_webcam"), tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        DropdownMenu(expanded = showCamMenu, onDismissRequest = { showCamMenu = false }, shape = RoundedCornerShape(14.dp)) {
                            availableWebcams.forEach { (id, name) ->
                                val mark = if (id == selectedWebcamId) "✓ " else ""
                                SharedMenuActionItem(
                                    text = "$mark$name",
                                    onClick = { showCamMenu = false; onSelectWebcam(id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SharedIncomingCallActions(
    isVideoIncoming: Boolean,
    onDecline: () -> Unit,
    onAnswerAudio: () -> Unit,
    onAnswerVideo: (() -> Unit)?,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledIconButton(
            onClick = onDecline,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = Modifier.size(64.dp).handCursor(),
        ) { Icon(Icons.Default.CallEnd, contentDescription = tr("calls_decline")) }
        FilledIconButton(
            onClick = onAnswerAudio,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF1F9D55), contentColor = Color.White),
            modifier = Modifier.size(64.dp).handCursor(),
        ) { Icon(Icons.Default.Call, contentDescription = tr("calls_answer_audio")) }
        if (isVideoIncoming && onAnswerVideo != null) {
            FilledIconButton(
                onClick = onAnswerVideo,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.size(64.dp).handCursor(),
            ) { Icon(Icons.Default.Videocam, contentDescription = tr("calls_answer_video")) }
        }
    }
}

@Composable
fun SharedActiveCallActions(
    isMuted: Boolean,
    isPttMode: Boolean,
    isLocalVideoEnabled: Boolean,
    onToggleMute: () -> Unit,
    onTogglePttMode: () -> Unit,
    onHangup: () -> Unit,
    onToggleLocalVideo: (() -> Unit)?,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconToggleButton(checked = isMuted, onCheckedChange = { onToggleMute() }, modifier = Modifier.size(56.dp).handCursor()) {
            Icon(if (isMuted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = tr("calls_mute"))
        }
        if (onToggleLocalVideo != null) {
            FilledTonalIconToggleButton(checked = isLocalVideoEnabled, onCheckedChange = { onToggleLocalVideo() }, modifier = Modifier.size(56.dp).handCursor()) {
                Icon(if (isLocalVideoEnabled) Icons.Default.Videocam else Icons.Default.VideocamOff, contentDescription = tr("calls_camera_on"))
            }
        }
        FilledTonalIconToggleButton(checked = isPttMode, onCheckedChange = { onTogglePttMode() }, modifier = Modifier.size(56.dp).handCursor()) {
            Icon(Icons.Default.RecordVoiceOver, contentDescription = tr("calls_ptt"))
        }
        FilledIconButton(
            onClick = onHangup,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = Modifier.size(64.dp).handCursor(),
        ) { Icon(Icons.Default.CallEnd, contentDescription = tr("calls_hangup")) }
    }
}
