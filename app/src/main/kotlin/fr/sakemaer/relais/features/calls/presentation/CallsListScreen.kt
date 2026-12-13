package fr.sakemaer.relais.features.calls.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.onboarding.domain.repository.PermissionStatusReader
import fr.sakemaer.relais.ui.RelaisMediaPickerHelper
import fr.sakemaer.relais.ui.components.RelaisAvatar
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CallsListScreen(
    calls: List<CallHistoryModel>,
    onCallPeer: (destHash: String, label: String) -> Unit,
    onOpenChat: (destHash: String) -> Unit,
    modifier: Modifier = Modifier,
    permissionStatusReader: PermissionStatusReader = koinInject(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var fullScreenAllowed by remember { mutableStateOf(permissionStatusReader.canUseFullScreenCalls()) }
    var overlayAllowed by remember { mutableStateOf(permissionStatusReader.canDrawOverOtherApps()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                fullScreenAllowed = permissionStatusReader.canUseFullScreenCalls()
                overlayAllowed = permissionStatusReader.canDrawOverOtherApps()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val missingCallDisplayPerm = !fullScreenAllowed || !overlayAllowed

    if (calls.isEmpty()) {
        Column(modifier = modifier.fillMaxSize()) {
            if (missingCallDisplayPerm) {
                MissingCallDisplayBanner(
                    onConfigure = {
                        if (!fullScreenAllowed) {
                            RelaisMediaPickerHelper.openFullScreenIntentSettings(context)
                        } else {
                            RelaisMediaPickerHelper.openOverlayPermissionSettings(context)
                        }
                    },
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.calls_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
    ) {
        if (missingCallDisplayPerm) {
            item(key = "call_perm_banner") {
                MissingCallDisplayBanner(
                    onConfigure = {
                        if (!fullScreenAllowed) {
                            RelaisMediaPickerHelper.openFullScreenIntentSettings(context)
                        } else {
                            RelaisMediaPickerHelper.openOverlayPermissionSettings(context)
                        }
                    },
                )
            }
        }
        items(calls, key = { it.id }) { call ->
            val isMissed = call.direction == "MISSED"
            val icon = when (call.direction) {
                "OUTGOING" -> Icons.AutoMirrored.Filled.CallMade
                "MISSED" -> Icons.AutoMirrored.Filled.CallMissed
                else -> Icons.AutoMirrored.Filled.CallReceived
            }
            val dirLabel = when (call.direction) {
                "OUTGOING" -> stringResource(R.string.calls_dir_outgoing)
                "MISSED" -> stringResource(R.string.calls_dir_missed)
                else -> stringResource(R.string.calls_dir_incoming)
            }
            val dateText = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(call.startedAtMs))
            val durText = if (call.durationSec > 0) " · ${call.durationSec / 60}:${"%02d".format(call.durationSec % 60)}" else ""

            ListItem(
                headlineContent = {
                    Text(
                        text = call.contactLabel.ifBlank { call.peerDestHash.take(8) },
                        color = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                },
                supportingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("$dirLabel · $dateText$durText")
                    }
                },
                leadingContent = {
                    RelaisAvatar(name = call.contactLabel.ifBlank { "R" }, idHint = call.peerDestHash)
                },
                trailingContent = {
                    if (call.peerDestHash.length == 32) {
                        IconButton(onClick = { onCallPeer(call.peerDestHash, call.contactLabel) }) {
                            Icon(Icons.Default.Call, contentDescription = stringResource(R.string.contact_call))
                        }
                    }
                },
                modifier = Modifier.clickable(enabled = call.peerDestHash.length == 32) {
                    onOpenChat(call.peerDestHash)
                },
            )
        }
    }
}

@Composable
private fun MissingCallDisplayBanner(onConfigure: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.PhoneInTalk, contentDescription = null)
                Text(
                    text = stringResource(R.string.calls_perm_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                text = stringResource(R.string.calls_perm_banner_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Button(onClick = onConfigure, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.calls_perm_banner_action))
            }
        }
    }
}
