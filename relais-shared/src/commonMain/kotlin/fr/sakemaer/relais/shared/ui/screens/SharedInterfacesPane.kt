package fr.sakemaer.relais.shared.ui.screens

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
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.reticulum.interfaces.KnownReticulumTcpServers
import fr.sakemaer.relais.reticulum.interfaces.KnownTcpServer
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.components.SharedLoraBlockedByHighQualityDialog
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedInterfacesPane(
    interfaces: List<SharedInterfaceConfig>,
    mediaQualityMode: MediaQualityMode = MediaQualityMode.AUTO,
    onSwitchMediaQualityToAuto: () -> Unit = {},
    onBack: () -> Unit,
    onToggleInterface: (String, Boolean) -> Unit,
    onSaveTcpInterface: (id: String?, name: String, host: String, port: Int, ifacNet: String, ifacPass: String) -> Unit,
    onDeleteInterface: (String) -> Unit,
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var editingTcp by remember { mutableStateOf<SharedInterfaceConfig?>(null) }
    var showLoraBlockedDialog by remember { mutableStateOf(false) }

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
                title = { Text(tr("adv_interfaces")) },
                navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.handCursor()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("action_close")) } },
                actions = { IconButton(onClick = { showAddDialog = true }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Add, contentDescription = tr("adv_add_tcp")) } },
            )
        },
    ) { pad ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(pad)) {
            items(interfaces, key = { it.id }) { iface ->
                val isTcp = iface.type == "TCP_CLIENT"
                val endpoint = if (iface.type == "AUTO_LAN") "LAN Multicast" else "${iface.host}:${iface.port}"
                val ifacTag = if (isTcp && (iface.ifacNetName.isNotBlank() || iface.ifacPassphrase.isNotBlank())) " · IFAC" else ""
                val resolvedWarn = iface.statusWarning?.let { raw ->
                    if (raw == TcpClientInterface.WARNING_IFAC_MISMATCH) tr("adv_iface_ifac_mismatch") else raw
                }
                val statusLabel = when {
                    iface.isOnline -> {
                        val base = "${tr("adv_iface_online")} · ↑${formatAttachmentSize(iface.txBytes).ifEmpty { "0 B" }} ↓${formatAttachmentSize(iface.rxBytes).ifEmpty { "0 B" }}"
                        if (resolvedWarn != null) "$base · ⚠ $resolvedWarn" else base
                    }
                    !iface.enabled -> tr("adv_iface_offline")
                    resolvedWarn != null -> "${tr("adv_iface_offline")} · $resolvedWarn"
                    else -> tr("status_connecting")
                }
                val dotColor = when {
                    iface.isOnline && resolvedWarn == null -> Color(0xFF22A06B)
                    iface.isOnline -> Color(0xFFD97706)
                    iface.enabled && resolvedWarn != null -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.outline
                }
                ListItem(
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("●", color = dotColor)
                            Text(iface.name)
                        }
                    },
                    supportingContent = { Text("$endpoint$ifacTag · $statusLabel") },
                    trailingContent = {
                        val isLora = MediaQualityPolicy.isLoraInterfaceType(iface.type, iface.id)
                        val loraBlocked = isLora && !MediaQualityPolicy.canEnableLoraInterface(mediaQualityMode) && !iface.enabled
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (loraBlocked) {
                                IconButton(onClick = { showLoraBlockedDialog = true }, modifier = Modifier.handCursor()) {
                                    Icon(Icons.AutoMirrored.Filled.HelpOutline, tr("lora_media_help_cd"), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (isTcp) {
                                IconButton(onClick = { editingTcp = iface }, modifier = Modifier.handCursor()) {
                                    Icon(Icons.Default.Tune, tr("adv_edit_tcp"))
                                }
                                IconButton(onClick = { onDeleteInterface(iface.id) }, modifier = Modifier.handCursor()) {
                                    Icon(Icons.Default.Delete, tr("action_delete"))
                                }
                            }
                            Switch(checked = iface.enabled, enabled = !loraBlocked, onCheckedChange = { onToggleInterface(iface.id, it) }, modifier = Modifier.handCursor(!loraBlocked))
                        }
                    },
                )
            }

            if (availablePresets.isNotEmpty()) {
                item(key = "presets_header") {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        text = tr("adv_iface_presets"),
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
                                onClick = { onSaveTcpInterface(preset.id, preset.name, preset.host, preset.port, "", "") },
                                modifier = Modifier.handCursor(),
                            ) {
                                Text(tr("action_add_contact"))
                            }
                        },
                    )
                }
            }
        }
    }

    if (showLoraBlockedDialog) {
        SharedLoraBlockedByHighQualityDialog(
            onSwitchToAuto = onSwitchMediaQualityToAuto,
            onDismiss = { showLoraBlockedDialog = false },
        )
    }

    if (showAddDialog) {
        SharedTcpInterfaceEditorDialog(
            initial = null,
            onDismiss = { showAddDialog = false },
            onConfirm = { name, host, port, ifacNet, ifacPass ->
                showAddDialog = false
                onSaveTcpInterface(null, name, host, port, ifacNet, ifacPass)
            },
        )
    }

    editingTcp?.let { row ->
        SharedTcpInterfaceEditorDialog(
            initial = row,
            onDismiss = { editingTcp = null },
            onConfirm = { name, host, port, ifacNet, ifacPass ->
                editingTcp = null
                onSaveTcpInterface(row.id, name, host, port, ifacNet, ifacPass)
            },
        )
    }
}

@Composable
private fun SharedTcpInterfaceEditorDialog(
    initial: SharedInterfaceConfig?,
    onDismiss: () -> Unit,
    onConfirm: (name: String, host: String, port: Int, ifacNet: String, ifacPass: String) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var host by remember(initial) { mutableStateOf(initial?.host.orEmpty()) }
    var portStr by remember(initial) { mutableStateOf((initial?.port ?: 4242).toString()) }
    var ifacNet by remember(initial) { mutableStateOf(initial?.ifacNetName.orEmpty()) }
    var ifacPass by remember(initial) { mutableStateOf(initial?.ifacPassphrase.orEmpty()) }
    var showPassphrase by remember(initial) { mutableStateOf(false) }

    val parsedPort = KnownReticulumTcpServers.parseCustomPort(portStr)
    val valid = KnownReticulumTcpServers.isValidHost(host) && parsedPort != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(if (initial == null) "adv_add_tcp" else "adv_edit_tcp")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("adv_iface_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text(tr("adv_iface_host")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = portStr, onValueChange = { portStr = it.filter(Char::isDigit) }, label = { Text(tr("adv_iface_port")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ifacNet, onValueChange = { ifacNet = it }, label = { Text(tr("adv_iface_ifac_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = ifacPass,
                    onValueChange = { ifacPass = it },
                    label = { Text(tr("adv_iface_ifac_pass")) },
                    singleLine = true,
                    visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassphrase = !showPassphrase }, modifier = Modifier.handCursor()) {
                            Icon(if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = valid,
                onClick = {
                    val cleanHost = host.trim()
                    if (parsedPort != null && KnownReticulumTcpServers.isValidHost(cleanHost)) {
                        onConfirm(name.trim().ifBlank { cleanHost }, cleanHost, parsedPort, ifacNet.trim(), ifacPass.trim())
                    }
                },
                modifier = Modifier.handCursor(valid),
            ) { Text(tr("action_save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) } },
    )
}
