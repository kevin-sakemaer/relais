package fr.sakemaer.relais.features.calls.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.R
import fr.sakemaer.relais.ui.components.RelaisAvatar
import kotlinx.coroutines.delay

@Composable
fun RelaisCallScreen(
    callerLabel: String,
    isUnknownCaller: Boolean,
    callSnapshot: LxstCallEngine.CallSnapshot,
    isMuted: Boolean,
    isSpeakerOn: Boolean,
    isBluetoothOn: Boolean,
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    onHangup: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleBluetooth: () -> Unit,
    onTogglePttMode: () -> Unit,
    onPttPressedChanged: (Boolean) -> Unit,
    onSelectProfile: (LxstCallProfile) -> Unit,
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showQualityMenu by remember { mutableStateOf(false) }

    LaunchedEffect(callSnapshot.state, callSnapshot.startedAtMs) {
        while (callSnapshot.state == LxstCallEngine.CallState.ACTIVE) {
            nowMs = System.currentTimeMillis()
            delay(500L)
        }
    }

    val isPttMode = callSnapshot.activeMode == LxstCallMode.HALF_DUPLEX

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (callSnapshot.state == LxstCallEngine.CallState.ACTIVE) {
                    Box {
                        IconButton(onClick = { showQualityMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.calls_audio_quality))
                        }
                        DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                            LxstCallProfile.entries.forEach { profile ->
                                DropdownMenuItem(
                                    text = { Text("${profile.displayName} (${profile.bitrateBps / 1000} kbps)") },
                                    onClick = {
                                        showQualityMenu = false
                                        onSelectProfile(profile)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (isUnknownCaller) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(bottom = 16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.calls_unknown_warning),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            RelaisAvatar(name = callerLabel, size = 104.dp)
            Spacer(Modifier.height(18.dp))
            Text(
                text = callerLabel,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))

            val statusText = when (callSnapshot.state) {
                LxstCallEngine.CallState.INCOMING_RINGING -> stringResource(R.string.calls_incoming)
                LxstCallEngine.CallState.OUTGOING_RINGING -> stringResource(R.string.calls_outgoing)
                LxstCallEngine.CallState.ACTIVE -> {
                    val elapsedSec = ((nowMs - callSnapshot.startedAtMs).coerceAtLeast(0L) / 1000L).toInt()
                    "%02d:%02d".format(elapsedSec / 60, elapsedSec % 60)
                }
                LxstCallEngine.CallState.ENDED -> stringResource(R.string.calls_ended)
                LxstCallEngine.CallState.IDLE -> stringResource(R.string.calls_connecting)
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.weight(1f))

            if (callSnapshot.state == LxstCallEngine.CallState.ACTIVE && isPttMode) {
                val talking = callSnapshot.isPttTalking
                Box(
                    modifier = Modifier
                        .size(156.dp)
                        .clip(CircleShape)
                        .background(if (talking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onPress = {
                                    onPttPressedChanged(true)
                                    tryAwaitRelease()
                                    onPttPressedChanged(false)
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.RecordVoiceOver,
                            contentDescription = null,
                            modifier = Modifier.size(38.dp),
                            tint = if (talking) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.calls_ptt_hold),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (talking) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
            }

            if (callSnapshot.state == LxstCallEngine.CallState.INCOMING_RINGING) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 28.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledIconButton(
                            onClick = onDecline,
                            modifier = Modifier.size(72.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFD92D20)),
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = stringResource(R.string.calls_decline), tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.calls_decline))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledIconButton(
                            onClick = onAnswer,
                            modifier = Modifier.size(72.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF1F9D55)),
                        ) {
                            Icon(Icons.Default.Call, contentDescription = stringResource(R.string.calls_answer), tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.calls_answer))
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    CallToggleTile(
                        checked = isMuted,
                        icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        label = stringResource(R.string.calls_mute),
                        onClick = onToggleMute,
                    )
                    CallToggleTile(
                        checked = isSpeakerOn,
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        label = stringResource(R.string.calls_speaker),
                        onClick = onToggleSpeaker,
                    )
                    CallToggleTile(
                        checked = isBluetoothOn,
                        icon = Icons.Default.BluetoothAudio,
                        label = stringResource(R.string.calls_bluetooth),
                        onClick = onToggleBluetooth,
                    )
                    CallToggleTile(
                        checked = isPttMode,
                        icon = Icons.Default.RecordVoiceOver,
                        label = stringResource(R.string.calls_ptt),
                        onClick = onTogglePttMode,
                    )
                }
                Spacer(Modifier.height(28.dp))
                FilledIconButton(
                    onClick = onHangup,
                    modifier = Modifier.size(72.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFD92D20)),
                ) {
                    Icon(Icons.Default.CallEnd, contentDescription = stringResource(R.string.calls_hangup), tint = Color.White, modifier = Modifier.size(32.dp))
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun CallToggleTile(
    checked: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconToggleButton(
            checked = checked,
            onCheckedChange = { onClick() },
            modifier = Modifier.size(56.dp),
        ) {
            Icon(icon, contentDescription = label)
        }
        Spacer(Modifier.height(4.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall)
    }
}
