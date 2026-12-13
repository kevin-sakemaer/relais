package fr.sakemaer.relais.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.SharedSelfNoteAvatar

@Composable
fun RelaisAvatar(
    name: String,
    idHint: String = name,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) = SharedRelaisAvatar(name = name, idHint = idHint, size = size, modifier = modifier)

@Composable
fun SelfNoteAvatar(
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) = SharedSelfNoteAvatar(size = size, modifier = modifier)

@Composable
fun ConnectivityStatusPill(
    badge: RelaisRuntimeState.ConnectivityBadge,
    modifier: Modifier = Modifier,
) {
    val (labelRes, dotColor) = when (badge) {
        RelaisRuntimeState.ConnectivityBadge.CONNECTED -> R.string.status_connected to Color(0xFF22A06B)
        RelaisRuntimeState.ConnectivityBadge.LOCAL_ONLY -> R.string.status_local_only to Color(0xFF0B66E4)
        RelaisRuntimeState.ConnectivityBadge.OFFLINE -> R.string.status_offline to Color(0xFFE34935)
        RelaisRuntimeState.ConnectivityBadge.CONNECTING -> R.string.status_connecting to Color(0xFFCF9F02)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
