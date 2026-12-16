package fr.sakemaer.relais.features.advanced.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.interfaces.KnownReticulumTcpServers
import fr.sakemaer.relais.reticulum.interfaces.KnownTcpServer
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.shared.ui.components.SharedLoraBlockedByHighQualityDialog
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedInterfacesScreen(
    interfaces: List<InterfaceConfigModel>,
    runtimeStatuses: List<InterfaceStatusModel>,
    mediaQualityMode: MediaQualityMode = MediaQualityMode.AUTO,
    onSwitchMediaQualityToAuto: () -> Unit = {},
    onUpsertInterface: (InterfaceConfigModel) -> Unit,
    onDeleteInterface: (String) -> Unit,
    onRequestBlePermissions: () -> Unit,
    onBack: () -> Unit,
) {
    var showAddTcp by remember { mutableStateOf(false) }
    var editingTcp by remember { mutableStateOf<InterfaceConfigModel?>(null) }
    var editingLora by remember { mutableStateOf<InterfaceConfigModel?>(null) }
    var showLoraBlockedDialog by remember { mutableStateOf(false) }

    val statusById = remember(runtimeStatuses) { runtimeStatuses.associateBy { it.id } }
    val existingTcpKeys = remember(interfaces) {
        interfaces.filter { it.type == "TCP_CLIENT" }
            .map { KnownReticulumTcpServers.normalizedEndpointKey(it.host, it.port) }
            .toSet()
    }
    val availablePresets = remember(existingTcpKeys) {
        KnownReticulumTcpServers.all.filter {
            KnownReticulumTcpServers.normalizedEndpointKey(it.host, it.port) !in existingTcpKeys
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.adv_interfaces)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddTcp = true }) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.adv_add_tcp))
            }
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
        ) {
            items(interfaces, key = { it.id }) { iface ->
                val st = statusById[iface.id]
                val resolvedWarn = st?.warning?.let { raw ->
                    if (raw == TcpClientInterface.WARNING_IFAC_MISMATCH) stringResource(R.string.adv_iface_ifac_mismatch) else raw
                }
                val statusLabel = when {
                    st?.online == true -> {
                        val base = "${stringResource(R.string.adv_iface_online)} · ↑${st.txBytes / 1024}k ↓${st.rxBytes / 1024}k"
                        if (resolvedWarn != null) "$base · ⚠ $resolvedWarn" else base
                    }
                    !iface.enabled -> stringResource(R.string.adv_iface_offline)
                    resolvedWarn != null -> "${stringResource(R.string.adv_iface_offline)} · $resolvedWarn"
                    st != null -> stringResource(R.string.status_connecting)
                    else -> stringResource(R.string.adv_iface_offline)
                }
                ListItem(
                    headlineContent = { Text(iface.name) },
                    supportingContent = {
                        val extra = if (iface.type == "TCP_CLIENT") "${iface.host}:${iface.port} · " else ""
                        val ifacTag = if (iface.type == "TCP_CLIENT" &&
                            (iface.ifacNetName.isNotBlank() || iface.ifacPassphrase.isNotBlank())
                        ) {
                            "IFAC · "
                        } else {
                            ""
                        }
                        Text("$extra$ifacTag$statusLabel")
                    },
                    trailingContent = {
                        val isLora = MediaQualityPolicy.isLoraInterfaceType(iface.type, iface.id)
                        val loraBlocked = isLora && !MediaQualityPolicy.canEnableLoraInterface(mediaQualityMode) && !iface.enabled
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            if (isLora) {
                                IconButton(onClick = { editingLora = iface }) {
                                    Icon(Icons.Default.Tune, contentDescription = null)
                                }
                            }
                            if (iface.type == "TCP_CLIENT") {
                                IconButton(onClick = { editingTcp = iface }) {
                                    Icon(Icons.Default.Tune, contentDescription = stringResource(R.string.adv_edit_tcp))
                                }
                                IconButton(onClick = { onDeleteInterface(iface.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete))
                                }
                            }
                            if (loraBlocked) {
                                IconButton(onClick = { showLoraBlockedDialog = true }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.HelpOutline,
                                        contentDescription = stringResource(R.string.lora_media_help_cd),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Switch(
                                checked = iface.enabled,
                                enabled = !loraBlocked,
                                onCheckedChange = { checked ->
                                    if (checked && (iface.type == "BLE_MESH" || isLora)) {
                                        onRequestBlePermissions()
                                    }
                                    onUpsertInterface(iface.copy(enabled = checked))
                                },
                            )
                        }
                    },
                )
            }

            if (availablePresets.isNotEmpty()) {
                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        text = stringResource(R.string.adv_iface_presets),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(availablePresets, key = { it.id }) { preset: KnownTcpServer ->
                    ListItem(
                        headlineContent = { Text("${preset.name} (${preset.region})") },
                        supportingContent = { Text("${preset.host}:${preset.port} · ${preset.note}") },
                        trailingContent = {
                            OutlinedButton(
                                onClick = {
                                    onUpsertInterface(
                                        InterfaceConfigModel(
                                            id = preset.id,
                                            type = "TCP_CLIENT",
                                            name = preset.name,
                                            enabled = true,
                                            host = preset.host,
                                            port = preset.port,
                                            groupId = "reticulum",
                                            btAddress = "",
                                            freqHz = 868_000_000L,
                                            bandwidthHz = 125_000L,
                                            txPowerDbm = 14,
                                            spreadingFactor = 8,
                                            codingRate = 5,
                                        ),
                                    )
                                },
                            ) {
                                Text(stringResource(R.string.action_add_contact))
                            }
                        },
                    )
                }
            }
        }
    }

    if (showAddTcp) {
        TcpInterfaceEditorDialog(
            initial = null,
            onDismiss = { showAddTcp = false },
            onConfirm = { name, host, port, ifacNetName, ifacPassphrase ->
                onUpsertInterface(
                    InterfaceConfigModel(
                        id = "tcp_custom_${UUID.randomUUID().toString().take(8)}",
                        type = "TCP_CLIENT",
                        name = name.ifBlank { host },
                        enabled = true,
                        host = host,
                        port = port,
                        groupId = "reticulum",
                        btAddress = "",
                        freqHz = 868_000_000L,
                        bandwidthHz = 125_000L,
                        txPowerDbm = 14,
                        spreadingFactor = 8,
                        codingRate = 5,
                        ifacNetName = ifacNetName,
                        ifacPassphrase = ifacPassphrase,
                    ),
                )
                showAddTcp = false
            },
        )
    }

    editingTcp?.let { row ->
        TcpInterfaceEditorDialog(
            initial = row,
            onDismiss = { editingTcp = null },
            onConfirm = { name, host, port, ifacNetName, ifacPassphrase ->
                onUpsertInterface(
                    row.copy(
                        name = name.ifBlank { host },
                        host = host,
                        port = port,
                        ifacNetName = ifacNetName,
                        ifacPassphrase = ifacPassphrase,
                    ),
                )
                editingTcp = null
            },
        )
    }

    editingLora?.let { row ->
        LoraRadioDialog(
            row = row,
            onDismiss = { editingLora = null },
            onSave = { updated ->
                onUpsertInterface(updated)
                editingLora = null
            },
        )
    }

    if (showLoraBlockedDialog) {
        SharedLoraBlockedByHighQualityDialog(
            onSwitchToAuto = onSwitchMediaQualityToAuto,
            onDismiss = { showLoraBlockedDialog = false },
        )
    }
}

@Composable
private fun LoraRadioDialog(
    row: InterfaceConfigModel,
    onDismiss: () -> Unit,
    onSave: (InterfaceConfigModel) -> Unit,
) {
    var freq by remember(row) { mutableStateOf(row.freqHz.toString()) }
    var bw by remember(row) { mutableStateOf(row.bandwidthHz.toString()) }
    var txp by remember(row) { mutableStateOf(row.txPowerDbm.toString()) }
    var sf by remember(row) { mutableStateOf(row.spreadingFactor.toString()) }
    var cr by remember(row) { mutableStateOf(row.codingRate.toString()) }
    var bt by remember(row) { mutableStateOf(row.btAddress) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.adv_iface_lora_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(value = freq, onValueChange = { freq = it }, label = { Text(stringResource(R.string.adv_iface_lora_freq)) }, singleLine = true)
                OutlinedTextField(value = bw, onValueChange = { bw = it }, label = { Text(stringResource(R.string.adv_iface_lora_bw)) }, singleLine = true)
                OutlinedTextField(value = txp, onValueChange = { txp = it }, label = { Text(stringResource(R.string.adv_iface_lora_txp)) }, singleLine = true)
                OutlinedTextField(value = sf, onValueChange = { sf = it }, label = { Text(stringResource(R.string.adv_iface_lora_sf)) }, singleLine = true)
                OutlinedTextField(value = cr, onValueChange = { cr = it }, label = { Text(stringResource(R.string.adv_iface_lora_cr)) }, singleLine = true)
                OutlinedTextField(value = bt, onValueChange = { bt = it }, label = { Text(stringResource(R.string.adv_iface_lora_bt)) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        row.copy(
                            freqHz = freq.toLongOrNull() ?: row.freqHz,
                            bandwidthHz = bw.toLongOrNull() ?: row.bandwidthHz,
                            txPowerDbm = txp.toIntOrNull()?.coerceIn(0, 22) ?: row.txPowerDbm,
                            spreadingFactor = sf.toIntOrNull()?.coerceIn(7, 12) ?: row.spreadingFactor,
                            codingRate = cr.toIntOrNull()?.coerceIn(5, 8) ?: row.codingRate,
                            btAddress = bt.trim(),
                        ),
                    )
                },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
