package fr.sakemaer.relais.features.contacts.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.ui.components.RelaisAvatar
import fr.sakemaer.relais.ui.components.SelfNoteAvatar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsPickerSheet(
    contacts: List<ContactModel>,
    forCallOnly: Boolean = false,
    titleOverride: String? = null,
    onSelectSelfNote: (() -> Unit)? = null,
    onSelectContact: (ContactModel) -> Unit,
    onNewGroup: () -> Unit = {},
    onScanQr: () -> Unit = {},
    onShowMyQr: () -> Unit = {},
    useTrailingCloseButton: Boolean = false,
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val selfTitle = stringResource(R.string.self_note_title)
    val filtered = remember(contacts, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) contacts else contacts.filter { it.displayName.lowercase().contains(q) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(titleOverride ?: stringResource(if (forCallOnly) R.string.calls_new_call else R.string.contacts_new_chat))
                },
                navigationIcon = {
                    if (!useTrailingCloseButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                        }
                    }
                },
                actions = {
                    if (useTrailingCloseButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_chats_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (!forCallOnly) {
                item(key = "new_group") {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.contacts_new_group)) },
                        leadingContent = { Icon(Icons.Default.GroupAdd, contentDescription = null) },
                        modifier = Modifier.clickable(onClick = onNewGroup),
                    )
                }
                item(key = "scan_qr") {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.contacts_scan_qr)) },
                        leadingContent = { Icon(Icons.Default.QrCodeScanner, contentDescription = null) },
                        modifier = Modifier.clickable(onClick = onScanQr),
                    )
                }
                item(key = "my_qr") {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.contacts_my_qr)) },
                        leadingContent = { Icon(Icons.Default.QrCode, contentDescription = null) },
                        modifier = Modifier.clickable(onClick = onShowMyQr),
                    )
                }
                item(key = "div") { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
            }
            if (onSelectSelfNote != null) {
                val q = query.trim().lowercase()
                if (q.isEmpty() || selfTitle.lowercase().contains(q)) {
                    item(key = "self_note") {
                        ListItem(
                            headlineContent = { Text(selfTitle) },
                            supportingContent = { Text(stringResource(R.string.self_note_subtitle)) },
                            leadingContent = { SelfNoteAvatar(size = 40.dp) },
                            modifier = Modifier.clickable(onClick = onSelectSelfNote),
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.contacts_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            } else {
                items(filtered, key = { it.destHash }) { contact ->
                    ListItem(
                        headlineContent = { Text(contact.displayName) },
                        leadingContent = {
                            RelaisAvatar(name = contact.displayName, idHint = contact.destHash)
                        },
                        modifier = Modifier.clickable { onSelectContact(contact) },
                    )
                }
            }
        }
    }
}
