package fr.sakemaer.relais.desktop.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopUiState
import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.shared.ui.screens.SharedCallDetailPane

@Composable
internal fun DesktopCallDetailHost(
    state: DesktopUiState,
    controller: DesktopAppController,
) {
    val bridge = controller.videoCall
    val vidSnap by (bridge?.snapshot?.collectAsState() ?: remember { mutableStateOf(VideoCallSnapshot()) })
    val remoteFrame by (bridge?.remoteFrame?.collectAsState() ?: remember { mutableStateOf(null) })
    val localFrame by (bridge?.localFrame?.collectAsState() ?: remember { mutableStateOf(null) })
    val webcams by (bridge?.availableWebcams?.collectAsState() ?: remember { mutableStateOf(emptyList()) })
    val selectedWebcam by (bridge?.selectedWebcamId?.collectAsState() ?: remember { mutableStateOf(null) })
    var selectedQuality by remember { mutableStateOf(bridge?.selectedMode ?: VideoQualityMode.AUTO) }

    Surface(modifier = Modifier.fillMaxSize()) {
        SharedCallDetailPane(
            callerLabel = state.runtime.activeCallLabel,
            isUnknownCaller = state.runtime.activeCallIsUnknown,
            callSnapshot = state.runtime.callSnapshot,
            isMuted = state.runtime.isCallMuted,
            onAnswer = { controller.answerCall(withVideo = false) },
            onDecline = controller::hangupCall,
            onHangup = controller::hangupCall,
            onToggleMute = controller::toggleMute,
            onTogglePttMode = controller::togglePtt,
            onPttPressedChanged = controller::setPttTalking,
            onSelectProfile = controller::selectCallProfile,
            videoSnapshot = vidSnap,
            remoteVideoFrame = remoteFrame,
            localVideoFrame = localFrame,
            availableWebcams = webcams.map { it.id to it.name },
            selectedWebcamId = selectedWebcam,
            selectedVideoQualityMode = selectedQuality,
            onAnswerVideo = { controller.answerCall(withVideo = true) },
            onToggleLocalVideo = { bridge?.toggleLocalVideo() },
            onSelectWebcam = { bridge?.selectWebcam(it) },
            onSelectVideoQualityMode = { mode ->
                selectedQuality = mode
                bridge?.selectQualityMode(mode)
            },
        )
    }
}
