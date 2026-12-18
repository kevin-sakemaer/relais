package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.delay

data class SharedConversationCallBannerState(
    val callSnapshot: LxstCallEngine.CallSnapshot,
    val isVideo: Boolean,
    val onReturnToCall: () -> Unit,
    val onHangup: () -> Unit,
)

/**
 * In-conversation ongoing call bar shown exclusively inside the chat of the peer currently
 * on a voice/video call, offering one-tap return to the call screen and immediate hangup.
 */
@Composable
fun SharedConversationActiveCallBanner(
    state: SharedConversationCallBannerState,
    modifier: Modifier = Modifier,
) {
    val snap = state.callSnapshot
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(snap.state, snap.startedAtMs) {
        while (snap.state == LxstCallEngine.CallState.ACTIVE) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    val labelText = when (snap.state) {
        LxstCallEngine.CallState.ACTIVE -> {
            val sec = ((nowMs - snap.startedAtMs).coerceAtLeast(0L) / 1_000L).toInt()
            val prefix = tr(if (state.isVideo) "calls_video_ongoing" else "calls_ongoing")
            "$prefix · %02d:%02d".format(sec / 60, sec % 60)
        }
        LxstCallEngine.CallState.INCOMING_RINGING -> tr("calls_incoming")
        LxstCallEngine.CallState.OUTGOING_RINGING -> tr("calls_outgoing")
        else -> tr("calls_ongoing")
    }

    Surface(
        color = Color(0xFF1F9D55),
        contentColor = Color.White,
        modifier = modifier
            .fillMaxWidth()
            .handCursor()
            .clickable(onClick = state.onReturnToCall),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (state.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = state.onReturnToCall, modifier = Modifier.handCursor()) {
                Text(tr("split_return_to_call_action"), color = Color.White)
            }
            IconButton(onClick = state.onHangup, modifier = Modifier.size(34.dp).handCursor()) {
                Icon(
                    imageVector = Icons.Default.CallEnd,
                    contentDescription = tr("calls_hangup"),
                    tint = Color(0xFFFFDAD6),
                )
            }
        }
    }
}
