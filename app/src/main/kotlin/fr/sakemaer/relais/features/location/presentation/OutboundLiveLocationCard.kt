package fr.sakemaer.relais.features.location.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import kotlinx.coroutines.delay

@Composable
fun OutboundLiveLocationCard(
    session: LiveLocationSession,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    var nowMs by remember(session.conversationId, session.expiresAtMs) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(session.conversationId, session.expiresAtMs) {
        while (session.expiresAtMs != null) {
            nowMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    val remSub = formatOutboundShareRemaining(session, nowMs)
    val cardModifier = modifier
        .fillMaxWidth()
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }

    Surface(
        modifier = cardModifier,
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF22A06B).copy(alpha = 0.12f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.MyLocation,
                contentDescription = null,
                tint = Color(0xFF22A06B),
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.location_sharing_card_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF17724B),
                )
                Text(
                    text = remSub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onStop) {
                Text(
                    text = stringResource(R.string.location_sharing_card_stop),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun formatOutboundShareRemaining(session: LiveLocationSession, nowMs: Long): String {
    val rem = session.remainingMsAt(nowMs) ?: return stringResource(R.string.location_sharing_card_sub_unlimited)
    val mins = (rem / 60_000L).coerceAtLeast(1L)
    val dur = if (mins >= 60L) "${mins / 60L}h${(mins % 60L).toString().padStart(2, '0')}" else "${mins} min"
    return stringResource(R.string.location_sharing_card_sub_until, dur)
}
