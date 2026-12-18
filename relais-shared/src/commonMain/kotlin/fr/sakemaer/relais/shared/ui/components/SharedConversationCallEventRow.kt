package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationCallEvent
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelinePolicy
import fr.sakemaer.relais.shared.ui.theme.tr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Canonical inline call event pill rendered chronologically between messages in 1-to-1 chats.
 */
@Composable
fun SharedConversationCallEventRow(
    call: ConversationCallEvent,
    modifier: Modifier = Modifier,
) {
    val isMissed = call.direction == CallHistoryRecordPolicy.DIR_MISSED
    val mediaIcon = if (call.hasVideo) Icons.Default.Videocam else Icons.Default.Call
    val dirIcon = when (call.direction) {
        CallHistoryRecordPolicy.DIR_OUTGOING -> Icons.AutoMirrored.Filled.CallMade
        CallHistoryRecordPolicy.DIR_MISSED -> Icons.AutoMirrored.Filled.CallMissed
        else -> Icons.AutoMirrored.Filled.CallReceived
    }
    val label = tr(ConversationTimelinePolicy.resolveCallLabelKey(call.direction, call.hasVideo))
    val timeText = remember(call.startedAtMs) { formatCallTimestamp(call.startedAtMs) }
    val metadataText = ConversationTimelinePolicy.formatCallMetadata(
        timeText = timeText,
        durationSec = call.durationSec,
        direction = call.direction,
        noAnswerLabel = tr("calls_event_no_answer"),
    )
    val accentColor = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val containerColor = if (isMissed) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val badgeBg = accentColor.copy(alpha = if (isMissed) 0.14f else 0.12f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = containerColor,
            shape = RoundedCornerShape(16.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = mediaIcon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = accentColor,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = dirIcon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = accentColor,
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = metadataText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun formatCallTimestamp(startedAtMs: Long): String {
    val nowCal = Calendar.getInstance()
    val callCal = Calendar.getInstance().apply { timeInMillis = startedAtMs }
    val sameDay = nowCal.get(Calendar.YEAR) == callCal.get(Calendar.YEAR) &&
        nowCal.get(Calendar.DAY_OF_YEAR) == callCal.get(Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "HH:mm" else "dd/MM HH:mm"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(startedAtMs))
}
