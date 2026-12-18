package fr.sakemaer.relais.features.calls.presentation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.calls.domain.VideoCallSessionPolicy
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.shared.ui.screens.SharedActiveCallReturnBanner
import fr.sakemaer.relais.ui.RelaisActivityBridge
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

@Composable
fun RelaisEmbeddedCallPane(
    callerLabel: String,
    isUnknownCaller: Boolean,
    callSnapshot: LxstCallEngine.CallSnapshot,
    activityBridge: RelaisActivityBridge,
    callViewModel: CallActivityViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val videoSnap by callViewModel.videoSnapshot.collectAsState()
    var selectedVideoMode by remember { mutableStateOf(callViewModel.readVideoQualityMode()) }
    var isMuted by remember { mutableStateOf(false) }
    var isSpeakerOn by remember { mutableStateOf(false) }
    var isBluetoothOn by remember { mutableStateOf(false) }
    var autoSpeakerApplied by remember { mutableStateOf(false) }

    LaunchedEffect(callSnapshot.state, videoSnap.localVideoEnabled, videoSnap.remoteVideoEnabled) {
        val vidActive = callSnapshot.state == LxstCallEngine.CallState.ACTIVE &&
            (videoSnap.localVideoEnabled || videoSnap.remoteVideoEnabled)
        if (vidActive && !autoSpeakerApplied && VideoCallSessionPolicy.shouldAutoEnableSpeaker(true, isBluetoothOn, false)) {
            isSpeakerOn = true
            applySplitAudioRouting(context, isBluetoothOn = isBluetoothOn, isSpeakerOn = true)
            callViewModel.setSpeakerphoneActive(!isBluetoothOn)
            autoSpeakerApplied = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            callViewModel.setSpeakerphoneActive(false)
            clearSplitAudioRouting(context)
        }
    }

    RelaisCallScreen(
        callerLabel = callerLabel.ifBlank { stringResource(R.string.app_name) },
        isUnknownCaller = isUnknownCaller,
        callSnapshot = callSnapshot,
        videoSnapshot = videoSnap,
        selectedVideoQualityMode = selectedVideoMode,
        isMuted = isMuted,
        isSpeakerOn = isSpeakerOn,
        isBluetoothOn = isBluetoothOn,
        onAnswer = { withVideo ->
            val proceed = {
                if (!withVideo || context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    callViewModel.answerCall(withVideo)
                } else {
                    activityBridge.onRequestCameraPermission { callViewModel.answerCall(true) }
                }
            }
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                proceed()
            } else {
                activityBridge.onRequestRecordAudioPermission { proceed() }
            }
        },
        onDecline = { callViewModel.hangupCall() },
        onHangup = { callViewModel.hangupCall() },
        onToggleMute = {
            isMuted = !isMuted
            callViewModel.setMuted(isMuted)
        },
        onToggleSpeaker = {
            isSpeakerOn = !isSpeakerOn
            if (isSpeakerOn) isBluetoothOn = false
            applySplitAudioRouting(context, isBluetoothOn = isBluetoothOn, isSpeakerOn = isSpeakerOn)
            callViewModel.setSpeakerphoneActive(isSpeakerOn && !isBluetoothOn)
        },
        onToggleBluetooth = {
            isBluetoothOn = !isBluetoothOn
            if (isBluetoothOn) isSpeakerOn = false
            applySplitAudioRouting(context, isBluetoothOn = isBluetoothOn, isSpeakerOn = isSpeakerOn)
            callViewModel.setSpeakerphoneActive(isSpeakerOn && !isBluetoothOn)
        },
        onTogglePttMode = {
            val nextMode = if (callSnapshot.activeMode == LxstCallMode.HALF_DUPLEX) {
                LxstCallMode.FULL_DUPLEX
            } else {
                LxstCallMode.HALF_DUPLEX
            }
            callViewModel.switchMode(nextMode)
        },
        onPttPressedChanged = { pressed -> callViewModel.setPttTalking(pressed) },
        onSelectProfile = { profile -> callViewModel.switchProfile(profile) },
        onToggleLocalVideo = {
            if (videoSnap.localVideoEnabled) {
                callViewModel.setLocalVideoEnabled(false)
            } else if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                callViewModel.setLocalVideoEnabled(true)
            } else {
                activityBridge.onRequestCameraPermission { callViewModel.setLocalVideoEnabled(true) }
            }
        },
        onSwitchCamera = { callViewModel.switchCamera() },
        onSelectVideoQualityMode = { mode ->
            selectedVideoMode = mode
            callViewModel.selectVideoQualityMode(mode)
        },
        onAttachRemoteSurface = { callViewModel.attachRemoteVideoSurface(it) },
        onAttachLocalPreviewSurface = { callViewModel.attachLocalPreviewSurface(it) },
    )
}

@Composable
fun ActiveCallReturnBanner(
    callerLabel: String,
    callSnapshot: LxstCallEngine.CallSnapshot,
    onReturnToCall: () -> Unit,
    onHangup: () -> Unit,
    modifier: Modifier = Modifier,
) = SharedActiveCallReturnBanner(
    callerLabel = callerLabel,
    callSnapshot = callSnapshot,
    onReturnToCall = onReturnToCall,
    onHangup = onHangup,
    modifier = modifier,
    applyStatusBarsPadding = true,
)

@Suppress("DEPRECATION")
private fun applySplitAudioRouting(
    context: Context,
    isBluetoothOn: Boolean,
    isSpeakerOn: Boolean,
) {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val wantedType = when {
            isBluetoothOn -> AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            isSpeakerOn -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            else -> AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
        val dev = am.availableCommunicationDevices.firstOrNull { it.type == wantedType }
        if (dev != null) am.setCommunicationDevice(dev)
    } else {
        am.isBluetoothScoOn = isBluetoothOn
        am.isSpeakerphoneOn = isSpeakerOn
    }
}

@Suppress("DEPRECATION")
private fun clearSplitAudioRouting(context: Context) {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        am.clearCommunicationDevice()
    } else {
        am.isBluetoothScoOn = false
        am.isSpeakerphoneOn = false
    }
}
