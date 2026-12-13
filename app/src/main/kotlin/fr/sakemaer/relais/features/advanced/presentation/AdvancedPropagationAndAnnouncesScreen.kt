package fr.sakemaer.relais.features.advanced.presentation

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.advanced.domain.AnnounceActionState
import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.resolveAnnounceActionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedPropagationScreen(
    mode: String,
    manualNodeHex: String,
    activePropagationHex: String,
    lastSyncMs: Long,
    onSetModeAndNode: (mode: String, manualHex: String) -> Unit,
    onSyncNow: () -> Unit,
    onBack: () -> Unit,
) {
    var draftNode by remember(manualNodeHex) { mutableStateOf(manualNodeHex) }
    val isManual = mode == "manual"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.adv_propagation)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onSetModeAndNode("auto", draftNode.trim()) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = !isManual, onClick = { onSetModeAndNode("auto", draftNode.trim()) })
                Text(stringResource(R.string.adv_prop_mode_auto))
            }

            Row(
                modifier = Modifier.fillMaxWidth().clickable { onSetModeAndNode("manual", draftNode.trim()) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = isManual, onClick = { onSetModeAndNode("manual", draftNode.trim()) })
                Text(stringResource(R.string.adv_prop_mode_manual))
            }

            if (isManual) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draftNode,
                        onValueChange = { draftNode = it },
                        label = { Text(stringResource(R.string.adv_prop_node_hash)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    val clean = LxmaUriCodec.normalizeDestHashHex(draftNode)
                    Button(onClick = { if (clean != null) onSetModeAndNode("manual", clean) }, enabled = clean != null) {
                        Text(stringResource(R.string.adv_prop_set_btn))
                    }
                }
            }

            Text(
                text = "${stringResource(R.string.adv_prop_active)}: ${activePropagationHex.ifBlank { "—" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (lastSyncMs > 0L) {
                Text(
                    text = DateUtils.getRelativeTimeSpanString(lastSyncMs).toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(onClick = onSyncNow, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.CloudSync, contentDescription = null)
                Text("  " + stringResource(R.string.adv_sync_now))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedAnnouncesScreen(
    announces: List<AnnounceModel>,
    trustedContactDests: Set<String>,
    activePropagationHex: String,
    onAddAsContact: (AnnounceModel) -> Unit,
    onOpenContactChat: (String) -> Unit,
    onUseAsPropagation: (String) -> Unit,
    onOpenNomadNet: (String) -> Unit,
    onAnnounceNow: () -> Unit = {},
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(announces, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) announces else announces.filter {
            it.displayName.lowercase().contains(q) || it.destHash.contains(q) || it.aspect.lowercase().contains(q)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.adv_announces)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                    }
                },
                actions = {
                    IconButton(onClick = onAnnounceNow) {
                        Icon(
                            imageVector = Icons.Default.Campaign,
                            contentDescription = stringResource(R.string.adv_announces_send_now),
                        )
                    }
                },
            )
        },
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.adv_announces_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (filtered.isEmpty()) {
                Text(
                    text = stringResource(R.string.adv_announces_empty),
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered, key = { it.destHash }) { a ->
                        ListItem(
                            headlineContent = { Text(a.displayName.ifBlank { a.destHash.take(12) }) },
                            supportingContent = {
                                val rel = DateUtils.getRelativeTimeSpanString(a.lastSeenMs)
                                Text("${a.aspect} · ${stringResource(R.string.adv_announces_hops, a.hops)} · $rel\n${a.destHash.take(16)}")
                            },
                            trailingContent = {
                                when (resolveAnnounceActionState(a.aspect, a.destHash, trustedContactDests, activePropagationHex)) {
                                    AnnounceActionState.ADD_CONTACT -> OutlinedButton(onClick = { onAddAsContact(a) }) {
                                        Text(stringResource(R.string.action_add_contact))
                                    }
                                    AnnounceActionState.ALREADY_CONTACT -> FilledTonalButton(onClick = { onOpenContactChat(a.destHash) }) {
                                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text(stringResource(R.string.action_added))
                                    }
                                    AnnounceActionState.USE_PROPAGATION -> OutlinedButton(onClick = { onUseAsPropagation(a.destHash) }) {
                                        Text(stringResource(R.string.adv_announces_use_prop))
                                    }
                                    AnnounceActionState.ACTIVE_PROPAGATION -> FilledTonalButton(onClick = {}, enabled = false) {
                                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text(stringResource(R.string.adv_prop_active))
                                    }
                                    AnnounceActionState.OPEN_NOMADNET -> OutlinedButton(onClick = { onOpenNomadNet(a.destHash) }) {
                                        Text(stringResource(R.string.adv_announces_open_nomad))
                                    }
                                    AnnounceActionState.NONE -> Unit
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
