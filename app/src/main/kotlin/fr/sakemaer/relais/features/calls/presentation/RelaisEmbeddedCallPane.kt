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
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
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
    var isMuted by remember { mutableStateOf(false) }
    var isSpeakerOn by remember { mutableStateOf(false) }
    var isBluetoothOn by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            clearSplitAudioRouting(context)
        }
    }

    RelaisCallScreen(
        callerLabel = callerLabel.ifBlank { stringResource(R.string.app_name) },
        isUnknownCaller = isUnknownCaller,
        callSnapshot = callSnapshot,
        isMuted = isMuted,
        isSpeakerOn = isSpeakerOn,
        isBluetoothOn = isBluetoothOn,
        onAnswer = {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                callViewModel.answerCall()
            } else {
                activityBridge.onRequestRecordAudioPermission { callViewModel.answerCall() }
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
        },
        onToggleBluetooth = {
            isBluetoothOn = !isBluetoothOn
            if (isBluetoothOn) isSpeakerOn = false
            applySplitAudioRouting(context, isBluetoothOn = isBluetoothOn, isSpeakerOn = isSpeakerOn)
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
    )
}

@Composable
fun ActiveCallReturnBanner(
    callerLabel: String,
    callSnapshot: LxstCallEngine.CallSnapshot,
    onReturnToCall: () -> Unit,
    onHangup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(callSnapshot.state, callSnapshot.startedAtMs) {
        while (callSnapshot.state == LxstCallEngine.CallState.ACTIVE) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    val statusSuffix = when (callSnapshot.state) {
        LxstCallEngine.CallState.ACTIVE -> {
            val sec = ((nowMs - callSnapshot.startedAtMs).coerceAtLeast(0L) / 1_000L).toInt()
            " · %02d:%02d".format(sec / 60, sec % 60)
        }
        LxstCallEngine.CallState.INCOMING_RINGING -> " · ${stringResource(R.string.calls_incoming)}"
        LxstCallEngine.CallState.OUTGOING_RINGING -> " · ${stringResource(R.string.calls_outgoing)}"
        else -> ""
    }

    Surface(
        color = Color(0xFF1F9D55),
        contentColor = Color.White,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onReturnToCall),
    ) {
        Row(
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = stringResource(
                    R.string.split_return_to_call_banner,
                    callerLabel.ifBlank { stringResource(R.string.app_name) },
                ) + statusSuffix,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReturnToCall) {
                Text(stringResource(R.string.split_return_to_call_action), color = Color.White)
            }
            IconButton(onClick = onHangup, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.CallEnd,
                    contentDescription = stringResource(R.string.calls_hangup),
                    tint = Color(0xFFFFDAD6),
                )
            }
        }
    }
}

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
