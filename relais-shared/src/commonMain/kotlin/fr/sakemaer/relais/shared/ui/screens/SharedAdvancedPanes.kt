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
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.reticulum.interfaces.KnownReticulumTcpServers
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedNomadBookmark
import fr.sakemaer.relais.shared.core.SharedRuntimeSnapshot
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedFilterChip
import fr.sakemaer.relais.shared.ui.components.SharedLoraBlockedByHighQualityDialog
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.shell.SharedAdvancedSubRoute
import fr.sakemaer.relais.shared.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedAdvancedWorkspace(
    subRoute: SharedAdvancedSubRoute,
    runtime: SharedRuntimeSnapshot,
    interfaces: List<SharedInterfaceConfig>,
    announces: List<SharedAnnounce>,
    defaultProfile: LxstCallProfile,
    mediaQualityMode: MediaQualityMode = MediaQualityMode.AUTO,
    nomadBookmarks: List<SharedNomadBookmark>,
    nomadMarkup: String,
    propagationMode: String = "auto",
    manualPropagationNodeHex: String = "",
    onNavigateSub: (SharedAdvancedSubRoute) -> Unit,
    onCloseToSettings: () -> Unit,
    onToggleInterface: (String, Boolean) -> Unit,
    onSwitchMediaQualityToAuto: () -> Unit = {},
    onSaveTcpInterface: (id: String?, name: String, host: String, port: Int, ifacNet: String, ifacPass: String) -> Unit,
    onDeleteInterface: (String) -> Unit,
    onSetPropagationConfig: (mode: String, manualHex: String) -> Unit,
    onSyncPropagationNow: () -> Unit,
    onAnnounceNow: () -> Unit,
    onAddAnnounceAsContact: (SharedAnnounce) -> Unit,
    onSelectCallProfile: (LxstCallProfile) -> Unit,
    onCopyText: (String) -> Unit,
    onFetchNomadPage: (nodeHash: String, path: String) -> Unit,
) {
    when (subRoute) {
        SharedAdvancedSubRoute.NONE,
        SharedAdvancedSubRoute.HUB -> SharedAdvancedHubScreen(
            onNavigate = onNavigateSub,
            onBack = onCloseToSettings,
            splitIdentityAndAudio = false,
        )
        SharedAdvancedSubRoute.INTERFACES -> InterfacesPane(
            interfaces = interfaces,
            mediaQualityMode = mediaQualityMode,
            onSwitchMediaQualityToAuto = onSwitchMediaQualityToAuto,
            onBack = { onNavigateSub(SharedAdvancedSubRoute.HUB) },
            onToggleInterface = onToggleInterface,
            onSaveTcpInterface = onSaveTcpInterface,
            onDeleteInterface = onDeleteInterface,
        )
        SharedAdvancedSubRoute.PROPAGATION -> SharedPropagationPane(
            mode = propagationMode,
            manualNodeHex = manualPropagationNodeHex,
            runtime = runtime,
            announces = announces,
            onSetPropagationConfig = onSetPropagationConfig,
            onSyncPropagationNow = onSyncPropagationNow,
            onCopyText = onCopyText,
            onBack = { onNavigateSub(SharedAdvancedSubRoute.HUB) },
        )
        SharedAdvancedSubRoute.ANNOUNCES -> Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(tr("adv_announces")) },
                    navigationIcon = { IconButton(onClick = { onNavigateSub(SharedAdvancedSubRoute.HUB) }, modifier = Modifier.handCursor()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("action_close")) } },
                    actions = { IconButton(onClick = onAnnounceNow, modifier = Modifier.handCursor()) { Icon(Icons.Default.Campaign, contentDescription = "Announce") } },
                )
            },
        ) { pad ->
            LazyColumn(modifier = Modifier.fillMaxSize().padding(pad)) {
                items(announces, key = { it.destHash }) { ann ->
                    ListItem(
                        headlineContent = { Text(ann.displayName.ifBlank { ann.destHash.take(12) }) },
                        supportingContent = { Text("${ann.aspect} · ${ann.hops} hops · ${ann.viaInterface}") },
                        trailingContent = {
                            if (ann.aspect == "lxmf.delivery") {
                                IconButton(onClick = { onAddAnnounceAsContact(ann) }, modifier = Modifier.handCursor()) { Icon(Icons.Default.PersonAdd, tr("action_add_contact")) }
                            }
                        },
                    )
                }
            }
        }
        SharedAdvancedSubRoute.CALL_AUDIO,
        SharedAdvancedSubRoute.TECHNICAL_ID,
        SharedAdvancedSubRoute.IDENTITY_AUDIO -> AdvScaffold(tr("adv_technical_id"), { onNavigateSub(SharedAdvancedSubRoute.HUB) }) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val uri = remember(runtime.lxmfDestHex, runtime.displayName, runtime.publicKeyHex) {
                    if (runtime.lxmfDestHex.length == 32) LxmaUriCodec.formatUri(runtime.lxmfDestHex, runtime.displayName, runtime.publicKeyHex.takeIf { it.length == 128 }) else ""
                }
                ListItem(
                    headlineContent = { Text("Identity Hash") },
                    supportingContent = { Text(runtime.identityHashHex, fontFamily = FontFamily.Monospace) },
                    trailingContent = { IconButton(onClick = { onCopyText(runtime.identityHashHex) }, modifier = Modifier.handCursor()) { Icon(Icons.Default.ContentCopy, null) } },
                )
                ListItem(
                    headlineContent = { Text("LXMF Destination") },
                    supportingContent = { Text(runtime.lxmfDestHex, fontFamily = FontFamily.Monospace) },
                    trailingContent = { IconButton(onClick = { onCopyText(runtime.lxmfDestHex) }, modifier = Modifier.handCursor()) { Icon(Icons.Default.ContentCopy, null) } },
                )
                if (uri.isNotEmpty()) {
                    OutlinedButton(onClick = { onCopyText(uri) }, modifier = Modifier.fillMaxWidth().handCursor()) { Text(tr("qr_copy_link")) }
                }
                Text(tr("calls_audio_quality"), style = MaterialTheme.typography.titleSmall)
                LxstCallProfile.entries.forEach { p ->
                    SharedFilterChip(
                        selected = p == defaultProfile,
                        onClick = { onSelectCallProfile(p) },
                        label = { Text("${p.displayName} (${p.bitrateBps / 1000} kbps)") },
                    )
                }
            }
        }
        SharedAdvancedSubRoute.NOMADNET -> NomadPane(
            bookmarks = nomadBookmarks,
            markup = nomadMarkup,
            onBack = { onNavigateSub(SharedAdvancedSubRoute.HUB) },
            onFetch = onFetchNomadPage,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InterfacesPane(
    interfaces: List<SharedInterfaceConfig>,
    mediaQualityMode: MediaQualityMode,
    onSwitchMediaQualityToAuto: () -> Unit,
    onBack: () -> Unit,
    onToggleInterface: (String, Boolean) -> Unit,
    onSaveTcpInterface: (id: String?, name: String, host: String, port: Int, ifacNet: String, ifacPass: String) -> Unit,
    onDeleteInterface: (String) -> Unit,
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showLoraBlockedDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("adv_interfaces")) },
                navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.handCursor()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("action_close")) } },
                actions = { IconButton(onClick = { showAddDialog = true }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Add, contentDescription = "Add TCP") } },
            )
        },
    ) { pad ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(pad)) {
            items(interfaces, key = { it.id }) { iface ->
                ListItem(
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(iface.name)
                            if (iface.isOnline) Text("●", color = Color(0xFF22A06B))
                        }
                    },
                    supportingContent = {
                        val endpoint = if (iface.type == "AUTO_LAN") "LAN Multicast" else "${iface.host}:${iface.port}${if (iface.ifacNetName.isNotBlank()) " · IFAC" else ""}"
                        Text("$endpoint · RX ${formatAttachmentSize(iface.rxBytes).ifEmpty { "0 B" }} / TX ${formatAttachmentSize(iface.txBytes).ifEmpty { "0 B" }}")
                    },
                    trailingContent = {
                        val isLora = MediaQualityPolicy.isLoraInterfaceType(iface.type, iface.id)
                        val loraBlocked = isLora && !MediaQualityPolicy.canEnableLoraInterface(mediaQualityMode) && !iface.enabled
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (loraBlocked) {
                                IconButton(onClick = { showLoraBlockedDialog = true }, modifier = Modifier.handCursor()) {
                                    Icon(Icons.AutoMirrored.Filled.HelpOutline, tr("lora_media_help_cd"), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Switch(checked = iface.enabled, enabled = !loraBlocked, onCheckedChange = { onToggleInterface(iface.id, it) }, modifier = Modifier.handCursor(!loraBlocked))
                            if (iface.type == "TCP_CLIENT") {
                                IconButton(onClick = { onDeleteInterface(iface.id) }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Delete, tr("action_delete")) }
                            }
                        }
                    },
                )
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
        var name by remember { mutableStateOf("") }
        var host by remember { mutableStateOf("") }
        var port by remember { mutableStateOf("4242") }
        var ifacNet by remember { mutableStateOf("") }
        var ifacPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(tr("adv_add_tcp")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("adv_iface_name")) }, singleLine = true)
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text(tr("adv_iface_host")) }, singleLine = true)
                    OutlinedTextField(value = port, onValueChange = { port = it.filter(Char::isDigit) }, label = { Text(tr("adv_iface_port")) }, singleLine = true)
                    OutlinedTextField(value = ifacNet, onValueChange = { ifacNet = it }, label = { Text("IFAC Netname (optional)") }, singleLine = true)
                    OutlinedTextField(value = ifacPass, onValueChange = { ifacPass = it }, label = { Text("IFAC Passphrase (optional)") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        KnownReticulumTcpServers.all.take(2).forEach { preset ->
                            SharedFilterChip(selected = host == preset.host, onClick = { name = preset.name; host = preset.host; port = preset.port.toString() }, label = { Text(preset.name) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = host.isNotBlank(), onClick = { showAddDialog = false; onSaveTcpInterface(null, name.ifBlank { host }, host.trim(), port.toIntOrNull() ?: 4242, ifacNet.trim(), ifacPass) }, modifier = Modifier.handCursor(host.isNotBlank())) {
                    Text(tr("action_save"))
                }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) } },
        )
    }
}

@Composable
private fun NomadPane(
    bookmarks: List<SharedNomadBookmark>,
    markup: String,
    onBack: () -> Unit,
    onFetch: (String, String) -> Unit,
) {
    var nodeHash by remember { mutableStateOf(bookmarks.firstOrNull()?.nodeHash.orEmpty()) }
    var path by remember { mutableStateOf(bookmarks.firstOrNull()?.path ?: "/page/index.mu") }
    AdvScaffold(tr("adv_nomadnet"), onBack) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(value = nodeHash, onValueChange = { nodeHash = it }, label = { Text("Node hash") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = path, onValueChange = { path = it }, label = { Text("Path") }, singleLine = true, modifier = Modifier.weight(1f))
                Button(enabled = nodeHash.isNotBlank(), onClick = { onFetch(nodeHash.trim(), path.trim()) }, modifier = Modifier.handCursor(nodeHash.isNotBlank())) { Text("Fetch") }
            }
            if (markup.isNotBlank()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(markup, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }
        }
    }
}

@Composable
fun SharedAdvancedHubScreen(
    onNavigate: (SharedAdvancedSubRoute) -> Unit,
    onBack: () -> Unit,
    splitIdentityAndAudio: Boolean = true,
) {
    AdvScaffold(tr("settings_advanced"), onBack) {
        val rowMod = Modifier.padding(horizontal = 8.dp, vertical = 1.dp)
        SharedActionRow(
            headlineContent = { Text(tr("adv_interfaces")) },
            supportingContent = { Text(tr("adv_interfaces_sub")) },
            leadingContent = { Icon(Icons.Default.Router, null) },
            onClick = { onNavigate(SharedAdvancedSubRoute.INTERFACES) },
            modifier = rowMod,
        )
        SharedActionRow(
            headlineContent = { Text(tr("adv_propagation")) },
            supportingContent = { Text(tr("adv_propagation_sub")) },
            leadingContent = { Icon(Icons.Default.CloudSync, null) },
            onClick = { onNavigate(SharedAdvancedSubRoute.PROPAGATION) },
            modifier = rowMod,
        )
        SharedActionRow(
            headlineContent = { Text(tr("adv_announces")) },
            supportingContent = { Text(tr("adv_announces_sub")) },
            leadingContent = { Icon(Icons.Default.Sensors, null) },
            onClick = { onNavigate(SharedAdvancedSubRoute.ANNOUNCES) },
            modifier = rowMod,
        )
        if (splitIdentityAndAudio) {
            SharedActionRow(
                headlineContent = { Text(tr("adv_call_audio")) },
                supportingContent = { Text(tr("adv_call_audio_sub")) },
                leadingContent = { Icon(Icons.Default.GraphicEq, null) },
                onClick = { onNavigate(SharedAdvancedSubRoute.CALL_AUDIO) },
                modifier = rowMod,
            )
            SharedActionRow(
                headlineContent = { Text(tr("adv_technical_id")) },
                supportingContent = { Text(tr("adv_technical_id_sub")) },
                leadingContent = { Icon(Icons.Default.Key, null) },
                onClick = { onNavigate(SharedAdvancedSubRoute.TECHNICAL_ID) },
                modifier = rowMod,
            )
        } else {
            SharedActionRow(
                headlineContent = { Text(tr("adv_technical_id")) },
                supportingContent = { Text(tr("adv_technical_id_sub")) },
                leadingContent = { Icon(Icons.Default.Tune, null) },
                onClick = { onNavigate(SharedAdvancedSubRoute.IDENTITY_AUDIO) },
                modifier = rowMod,
            )
        }
        SharedActionRow(
            headlineContent = { Text(tr("adv_nomadnet")) },
            supportingContent = { Text(tr("adv_nomadnet_sub")) },
            leadingContent = { Icon(Icons.Default.Public, null) },
            onClick = { onNavigate(SharedAdvancedSubRoute.NOMADNET) },
            modifier = rowMod,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdvScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.handCursor()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("action_close")) } },
            )
        },
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            content()
        }
    }
}
