package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedRuntimeSnapshot
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedPropagationPane(
    mode: String,
    manualNodeHex: String,
    runtime: SharedRuntimeSnapshot,
    announces: List<SharedAnnounce>,
    onSetPropagationConfig: (mode: String, manualHex: String) -> Unit,
    onSyncPropagationNow: () -> Unit,
    onCopyText: (String) -> Unit,
    onBack: () -> Unit,
) {
    val isManual = PropagationNodeSelectionPolicy.normalizeMode(mode) == PropagationNodeSelectionPolicy.MODE_MANUAL
    var draftNode by remember(manualNodeHex) { mutableStateOf(manualNodeHex) }

    AdvScaffold(tr("adv_propagation"), onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .handCursor()
                    .clickable {
                        onSetPropagationConfig(PropagationNodeSelectionPolicy.MODE_AUTO, draftNode.trim())
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = !isManual,
                    onClick = {
                        onSetPropagationConfig(PropagationNodeSelectionPolicy.MODE_AUTO, draftNode.trim())
                    },
                    modifier = Modifier.handCursor(),
                )
                Text(tr("adv_prop_mode_auto"))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .handCursor()
                    .clickable {
                        onSetPropagationConfig(PropagationNodeSelectionPolicy.MODE_MANUAL, draftNode.trim())
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = isManual,
                    onClick = {
                        onSetPropagationConfig(PropagationNodeSelectionPolicy.MODE_MANUAL, draftNode.trim())
                    },
                    modifier = Modifier.handCursor(),
                )
                Text(tr("adv_prop_mode_manual"))
            }

            if (isManual) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = draftNode,
                        onValueChange = { draftNode = it },
                        label = { Text(tr("adv_prop_node_hash")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    val clean = LxmaUriCodec.normalizeDestHashHex(draftNode)
                    Button(
                        onClick = {
                            if (clean != null) {
                                onSetPropagationConfig(PropagationNodeSelectionPolicy.MODE_MANUAL, clean)
                            }
                        },
                        enabled = clean != null,
                        modifier = Modifier.handCursor(clean != null),
                    ) {
                        Text(tr("adv_prop_set_btn"))
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("adv_prop_active"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = runtime.activePropagationNodeHex.ifBlank { "—" },
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                        )
                        if (runtime.activePropagationNodeHex.isNotBlank()) {
                            IconButton(
                                onClick = { onCopyText(runtime.activePropagationNodeHex) },
                                modifier = Modifier.handCursor(),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null)
                            }
                        }
                    }
                    if (runtime.lastSyncSummary.isNotBlank()) {
                        Text(runtime.lastSyncSummary, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        enabled = !runtime.isSyncingPropagation,
                        onClick = onSyncPropagationNow,
                        modifier = Modifier.fillMaxWidth().handCursor(!runtime.isSyncingPropagation),
                    ) {
                        Icon(Icons.Default.CloudSync, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(tr(if (runtime.isSyncingPropagation) "adv_prop_syncing" else "adv_sync_now"))
                    }
                }
            }
        }

        val propNodes = announces
            .filter { it.aspect == "lxmf.propagation" }
            .sortedWith(compareBy<SharedAnnounce> { it.hops }.thenByDescending { it.lastSeenMs })
        propNodes.forEach { node ->
            val selected = node.destHash.equals(runtime.activePropagationNodeHex, ignoreCase = true)
            SharedActionRow(
                headlineContent = { Text(node.displayName.ifBlank { node.destHash.take(12) }) },
                supportingContent = { Text("${node.hops} hops · ${node.viaInterface}") },
                trailingContent = {
                    if (selected) {
                        Icon(Icons.Default.Check, contentDescription = tr("adv_prop_active"))
                    }
                },
                onClick = {
                    onSetPropagationConfig(PropagationNodeSelectionPolicy.MODE_MANUAL, node.destHash)
                },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
            )
        }
    }
}
