package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.shared.core.SharedCallRecord
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.ui.components.SharedConnectivityStatusPill
import fr.sakemaer.relais.shared.ui.components.SharedMenuActionItem
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedCallsListPane(
    calls: List<SharedCallRecord>,
    connectivityBadge: SharedConnectivityBadge,
    onOpenSearch: () -> Unit,
    onNewCall: () -> Unit,
    onCallPeer: (destHash: String, label: String) -> Unit,
    onOpenChat: (destHash: String) -> Unit,
    callActionsEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(tr("tab_calls"))
                        SharedConnectivityStatusPill(badge = connectivityBadge)
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSearch, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Search, contentDescription = tr("action_search"))
                    }
                    IconButton(onClick = onNewCall, enabled = callActionsEnabled, modifier = Modifier.handCursor(callActionsEnabled)) {
                        Icon(Icons.Default.Call, contentDescription = tr("calls_new_call"))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (calls.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(tr("calls_empty"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(calls, key = { it.id }) { call ->
                    SharedCallHistoryRow(call = call, onCallPeer = onCallPeer, onOpenChat = onOpenChat, callActionsEnabled = callActionsEnabled)
                }
            }
        }
    }
}

@Composable
fun SharedCallHistoryRow(
    call: SharedCallRecord,
    onCallPeer: (destHash: String, label: String) -> Unit,
    onOpenChat: (destHash: String) -> Unit,
    callActionsEnabled: Boolean = true,
) {
    val isMissed = call.direction == "MISSED"
    val icon = when (call.direction) {
        "OUTGOING" -> Icons.AutoMirrored.Filled.CallMade
        "MISSED" -> Icons.AutoMirrored.Filled.CallMissed
        else -> Icons.AutoMirrored.Filled.CallReceived
    }
    val dirLabel = when (call.direction) {
        "OUTGOING" -> tr("calls_dir_outgoing")
        "MISSED" -> tr("calls_dir_missed")
        else -> tr("calls_dir_incoming")
    }
    val dateText = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(call.startedAtMs))
    val durText = if (call.durationSec > 0) " · ${call.durationSec / 60}:${"%02d".format(call.durationSec % 60)}" else ""
    val label = call.contactLabel.ifBlank { call.peerDestHash.ifBlank { call.peerIdentityHash }.take(12) }

    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = {
            Text(label, color = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp), tint = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                if (call.hasVideo) {
                    Icon(Icons.Default.Videocam, contentDescription = tr("calls_video_call"), modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("$dirLabel · $dateText$durText")
            }
        },
        leadingContent = {
            SharedRelaisAvatar(name = label, idHint = call.peerDestHash.ifBlank { call.peerIdentityHash })
        },
        trailingContent = {
            if (call.peerDestHash.length == 32) {
                IconButton(onClick = { onCallPeer(call.peerDestHash, label) }, enabled = callActionsEnabled, modifier = Modifier.handCursor(callActionsEnabled)) {
                    Icon(Icons.Default.Call, contentDescription = tr("calls_new_call"))
                }
            }
        },
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .handCursor(call.peerDestHash.length == 32)
            .clickable(enabled = call.peerDestHash.length == 32) {
                onOpenChat(call.peerDestHash)
            },
    )
}

@Composable
fun SharedActiveCallReturnBanner(
    callerLabel: String,
    callSnapshot: LxstCallEngine.CallSnapshot,
    onReturnToCall: () -> Unit,
    onHangup: () -> Unit,
    modifier: Modifier = Modifier,
    applyStatusBarsPadding: Boolean = false,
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
        LxstCallEngine.CallState.INCOMING_RINGING -> " · ${tr("calls_incoming")}"
        LxstCallEngine.CallState.OUTGOING_RINGING -> " · ${tr("calls_outgoing")}"
        else -> ""
    }

    Surface(
        color = Color(0xFF1F9D55),
        contentColor = Color.White,
        modifier = modifier
            .fillMaxWidth()
            .handCursor()
            .clickable(onClick = onReturnToCall),
    ) {
        Row(
            modifier = Modifier
                .let { if (applyStatusBarsPadding) it.statusBarsPadding() else it }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = tr("split_return_to_call_banner", callerLabel.ifBlank { tr("app_name") }) + statusSuffix,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReturnToCall, modifier = Modifier.handCursor()) {
                Text(tr("split_return_to_call_action"), color = Color.White)
            }
            IconButton(onClick = onHangup, modifier = Modifier.size(36.dp).handCursor()) {
                Icon(
                    imageVector = Icons.Default.CallEnd,
                    contentDescription = tr("calls_hangup"),
                    tint = Color(0xFFFFDAD6),
                )
            }
        }
    }
}

@Composable
fun SharedCallDetailPane(
    callerLabel: String,
    isUnknownCaller: Boolean,
    callSnapshot: LxstCallEngine.CallSnapshot,
    isMuted: Boolean,
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    onHangup: () -> Unit,
    onToggleMute: () -> Unit,
    onTogglePttMode: () -> Unit,
    onPttPressedChanged: (Boolean) -> Unit,
    onSelectProfile: (LxstCallProfile) -> Unit,
    videoSnapshot: VideoCallSnapshot = VideoCallSnapshot(),
    remoteVideoFrame: ImageBitmap? = null,
    localVideoFrame: ImageBitmap? = null,
    availableWebcams: List<Pair<String, String>> = emptyList(),
    selectedWebcamId: String? = null,
    selectedVideoQualityMode: VideoQualityMode = VideoQualityMode.AUTO,
    onAnswerVideo: (() -> Unit)? = null,
    onToggleLocalVideo: (() -> Unit)? = null,
    onSelectWebcam: ((String) -> Unit)? = null,
    onSelectVideoQualityMode: ((VideoQualityMode) -> Unit)? = null,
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
    val elapsedSec = if (callSnapshot.state == LxstCallEngine.CallState.ACTIVE && callSnapshot.startedAtMs > 0L) {
        ((nowMs - callSnapshot.startedAtMs) / 1000L).coerceAtLeast(0L)
    } else 0L

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (callSnapshot.state == LxstCallEngine.CallState.ACTIVE) {
                    Box {
                        IconButton(onClick = { showQualityMenu = true }, modifier = Modifier.handCursor()) {
                            Icon(Icons.Default.MoreVert, contentDescription = tr("calls_audio_quality"))
                        }
                        DropdownMenu(
                            expanded = showQualityMenu,
                            onDismissRequest = { showQualityMenu = false },
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            LxstCallProfile.entries.forEach { profile ->
                                SharedMenuActionItem(
                                    text = "${profile.displayName} (${profile.bitrateBps / 1000} kbps)",
                                    onClick = { showQualityMenu = false; onSelectProfile(profile) },
                                )
                            }
                            if (onSelectVideoQualityMode != null) {
                                HorizontalDivider()
                                VideoQualityMode.entries.forEach { vMode ->
                                    val mark = if (vMode == selectedVideoQualityMode) "✓ " else ""
                                    val lbl = if (vMode == VideoQualityMode.AUTO) tr("calls_video_quality_auto") else "${tr("calls_video_quality")}: ${vMode.code}"
                                    SharedMenuActionItem(text = "$mark$lbl", onClick = { showQualityMenu = false; onSelectVideoQualityMode(vMode) })
                                }
                            }
                        }
                    }
                }
            }
            if (isUnknownCaller) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                    Text(tr("calls_unknown_warning"), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
            val showVideoStage = callSnapshot.state == LxstCallEngine.CallState.ACTIVE && (videoSnapshot.localVideoEnabled || videoSnapshot.remoteVideoEnabled)
            if (showVideoStage) {
                Text(callerLabel.ifBlank { tr("unknown_sender_badge") }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("%02d:%02d".format(elapsedSec / 60L, elapsedSec % 60L), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                SharedVideoCallStage(
                    callerLabel = callerLabel, videoSnapshot = videoSnapshot, remoteFrame = remoteVideoFrame, localFrame = localVideoFrame,
                    availableWebcams = availableWebcams, selectedWebcamId = selectedWebcamId, onSelectWebcam = onSelectWebcam,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
            } else {
                Spacer(Modifier.height(20.dp))
                SharedRelaisAvatar(name = callerLabel.ifBlank { "?" }, size = 104.dp)
                Spacer(Modifier.height(18.dp))
                Text(callerLabel.ifBlank { tr("unknown_sender_badge") }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                val statusText = when {
                    callSnapshot.state == LxstCallEngine.CallState.ACTIVE -> "%02d:%02d".format(elapsedSec / 60L, elapsedSec % 60L)
                    callSnapshot.state == LxstCallEngine.CallState.INCOMING_RINGING && videoSnapshot.remoteRequestedVideoOnRing -> tr("calls_incoming_video")
                    else -> callSnapshot.statusDetail.ifBlank { callSnapshot.state.name }
                }
                Text(statusText, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
            }

            if (callSnapshot.state == LxstCallEngine.CallState.ACTIVE && isPttMode) {
                Surface(
                    color = if (callSnapshot.isPttTalking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = if (callSnapshot.isPttTalking) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.padding(bottom = 20.dp).clip(RoundedCornerShape(24.dp)).handCursor().pointerInput(Unit) {
                        detectTapGestures(onPress = { onPttPressedChanged(true); tryAwaitRelease(); onPttPressedChanged(false) })
                    },
                ) {
                    Row(modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.RecordVoiceOver, contentDescription = null)
                        Text(tr(if (callSnapshot.isPttTalking) "calls_ptt" else "calls_ptt_hold"))
                    }
                }
            }

            if (callSnapshot.state == LxstCallEngine.CallState.INCOMING_RINGING) {
                SharedIncomingCallActions(
                    isVideoIncoming = videoSnapshot.remoteRequestedVideoOnRing,
                    onDecline = onDecline,
                    onAnswerAudio = onAnswer,
                    onAnswerVideo = onAnswerVideo,
                )
            } else {
                SharedActiveCallActions(
                    isMuted = isMuted,
                    isPttMode = isPttMode,
                    isLocalVideoEnabled = videoSnapshot.localVideoEnabled,
                    onToggleMute = onToggleMute,
                    onTogglePttMode = onTogglePttMode,
                    onHangup = onHangup,
                    onToggleLocalVideo = onToggleLocalVideo,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
