package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedMessageRequest
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedOverlayTopBar
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.SharedSelfNoteAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedContactsPickerPane(
    contacts: List<SharedContact>,
    forCallOnly: Boolean,
    useTrailingCloseButton: Boolean,
    onSelectSelfNote: (() -> Unit)?,
    onSelectContact: (SharedContact) -> Unit,
    onNewGroup: () -> Unit,
    onScanQr: () -> Unit,
    onShowMyQr: () -> Unit,
    onClose: () -> Unit,
    titleOverride: String? = null,
) {
    var query by remember { mutableStateOf("") }
    val selfTitle = tr("self_note_title")
    val filtered = remember(contacts, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) contacts else contacts.filter { it.displayName.lowercase().contains(q) }
    }

    Scaffold(
        topBar = {
            SharedOverlayTopBar(
                title = titleOverride ?: tr(if (forCallOnly) "calls_new_call" else "contacts_new_chat"),
                useTrailingCloseButton = useTrailingCloseButton,
                onCloseOrBack = onClose,
            )
        },
    ) { innerPadding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(innerPadding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(tr("search_chats_hint")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            val rowMod = Modifier.padding(horizontal = 8.dp, vertical = 1.dp)
            if (!forCallOnly) {
                item(key = "new_group") {
                    SharedActionRow(headlineContent = { Text(tr("contacts_new_group")) }, leadingContent = { Icon(Icons.Default.GroupAdd, null) }, onClick = onNewGroup, modifier = rowMod)
                }
                item(key = "scan_qr") {
                    SharedActionRow(headlineContent = { Text(tr("contacts_scan_qr")) }, leadingContent = { Icon(Icons.Default.QrCodeScanner, null) }, onClick = onScanQr, modifier = rowMod)
                }
                item(key = "my_qr") {
                    SharedActionRow(headlineContent = { Text(tr("contacts_my_qr")) }, leadingContent = { Icon(Icons.Default.QrCode, null) }, onClick = onShowMyQr, modifier = rowMod)
                }
                item(key = "div") { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
            }
            if (onSelectSelfNote != null && (query.isBlank() || selfTitle.lowercase().contains(query.trim().lowercase()))) {
                item(key = "self_note") {
                    SharedActionRow(
                        headlineContent = { Text(selfTitle) },
                        supportingContent = { Text(tr("self_note_subtitle")) },
                        leadingContent = { SharedSelfNoteAvatar(size = 40.dp) },
                        onClick = onSelectSelfNote,
                        modifier = rowMod,
                    )
                }
            }
            if (filtered.isEmpty()) {
                item(key = "empty") {
                    Text(tr("contacts_empty"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
                }
            } else {
                items(filtered, key = { it.destHash }) { contact ->
                    SharedActionRow(
                        headlineContent = { Text(contact.displayName) },
                        leadingContent = { SharedRelaisAvatar(name = contact.displayName, idHint = contact.destHash) },
                        onClick = { onSelectContact(contact) },
                        modifier = rowMod,
                    )
                }
            }
        }
    }
}

@Composable
fun SharedCreateGroupPane(
    trustedContacts: List<SharedContact>,
    useTrailingCloseButton: Boolean,
    onCreateGroup: (name: String, memberDests: List<String>) -> Unit,
    onClose: () -> Unit,
) {
    var groupName by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }

    Scaffold(
        topBar = {
            SharedOverlayTopBar(
                title = tr("group_create_title"),
                useTrailingCloseButton = useTrailingCloseButton,
                onCloseOrBack = onClose,
            )
        },
        bottomBar = {
            val canCreate = groupName.isNotBlank() && selected.isNotEmpty()
            Button(
                enabled = canCreate,
                onClick = { onCreateGroup(groupName.trim(), selected.toList()) },
                modifier = Modifier.fillMaxWidth().padding(16.dp).handCursor(canCreate),
            ) {
                Text(tr("group_create_btn"))
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = groupName,
                onValueChange = { groupName = it },
                label = { Text(tr("group_name_label")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Text(tr("group_select_members"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp))
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(trustedContacts, key = { it.destHash }) { contact ->
                    val checked = contact.destHash in selected
                    SharedActionRow(
                        headlineContent = { Text(contact.displayName) },
                        leadingContent = { SharedRelaisAvatar(name = contact.displayName, idHint = contact.destHash) },
                        trailingContent = {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { ok -> selected = if (ok) selected + contact.destHash else selected - contact.destHash },
                                modifier = Modifier.handCursor(),
                            )
                        },
                        onClick = { selected = if (checked) selected - contact.destHash else selected + contact.destHash },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SharedMessageRequestsPane(
    requests: List<SharedMessageRequest>,
    useTrailingCloseButton: Boolean,
    onAccept: (String) -> Unit,
    onDelete: (String) -> Unit,
    onBlock: (String) -> Unit,
    onClose: () -> Unit,
) {
    Scaffold(
        topBar = {
            SharedOverlayTopBar(title = tr("requests_title"), useTrailingCloseButton = useTrailingCloseButton, onCloseOrBack = onClose)
        },
    ) { innerPadding ->
        if (requests.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                Text(tr("requests_empty"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(innerPadding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(requests, key = { it.contact.destHash }) { req ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                SharedRelaisAvatar(name = req.contact.displayName, idHint = req.contact.destHash)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(req.contact.displayName, style = MaterialTheme.typography.titleMedium)
                                    Text(req.previewText.ifBlank { tr("requests_media_hidden") }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                }
                            }
                            if (req.hadHiddenMedia) {
                                Text(
                                    text = tr("requests_media_hidden"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { onBlock(req.contact.destHash) }, modifier = Modifier.handCursor()) { Text(tr("action_block"), color = MaterialTheme.colorScheme.error) }
                                OutlinedButton(onClick = { onDelete(req.contact.destHash) }, modifier = Modifier.weight(1f).handCursor()) { Text(tr("action_delete")) }
                                Button(onClick = { onAccept(req.contact.destHash) }, modifier = Modifier.weight(1f).handCursor()) { Text(tr("action_accept")) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SharedArchivedChatsPane(
    items: List<SharedConversationItem>,
    useTrailingCloseButton: Boolean,
    onOpenConversation: (String, Boolean) -> Unit,
    onUnarchive: (SharedConversationItem) -> Unit,
    onClose: () -> Unit,
) {
    Scaffold(
        topBar = {
            SharedOverlayTopBar(title = tr("archived_chats_title"), useTrailingCloseButton = useTrailingCloseButton, onCloseOrBack = onClose)
        },
    ) { innerPadding ->
        if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(tr("archived_chats_empty"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(innerPadding), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(items, key = { it.id }) { item ->
                    SharedConversationRow(
                        item = item,
                        onClick = { onOpenConversation(item.id, item.isGroup) },
                        onToggleArchive = { onUnarchive(item) },
                    )
                }
            }
        }
    }
}
