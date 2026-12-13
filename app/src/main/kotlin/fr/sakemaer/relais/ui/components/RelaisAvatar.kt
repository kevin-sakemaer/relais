package fr.sakemaer.relais.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.ui.components.SharedConnectivityStatusPill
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
    val sharedBadge = when (badge) {
        RelaisRuntimeState.ConnectivityBadge.CONNECTED -> SharedConnectivityBadge.CONNECTED
        RelaisRuntimeState.ConnectivityBadge.LOCAL_ONLY -> SharedConnectivityBadge.LOCAL_ONLY
        RelaisRuntimeState.ConnectivityBadge.OFFLINE -> SharedConnectivityBadge.OFFLINE
        RelaisRuntimeState.ConnectivityBadge.CONNECTING -> SharedConnectivityBadge.CONNECTING
    }
    SharedConnectivityStatusPill(badge = sharedBadge, modifier = modifier)
}
