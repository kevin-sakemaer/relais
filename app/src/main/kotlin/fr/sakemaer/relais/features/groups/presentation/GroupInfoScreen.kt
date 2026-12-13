package fr.sakemaer.relais.features.groups.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.presentation.OutboundLiveLocationCard
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.ui.components.RelaisAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoScreen(
    group: GroupModel,
    members: List<GroupMemberModel>,
    myDestHash: String,
    trustedDests: Set<String>,
    availableContactsToAdd: List<ContactModel>,
    onAddNonContactMemberToContacts: (GroupMemberModel) -> Unit,
    onAddContactToGroup: (destHash: String) -> Unit,
    onRenameGroup: (newName: String) -> Unit,
    onLeaveGroup: () -> Unit,
    onBack: () -> Unit,
    activeOutboundLiveSession: LiveLocationSession? = null,
    onStopLiveLocation: () -> Unit = {},
    useTrailingCloseButton: Boolean = false,
) {
    var showRename by remember { mutableStateOf(false) }
    var showAddMember by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.group_info_title)) },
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
        ) {
            item(key = "hdr") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RelaisAvatar(
                        name = group.name,
                        idHint = group.groupId,
                        size = 64.dp,
                        modifier = Modifier.relaisSharedAvatar(group.groupId),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        group.name,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.relaisSharedTitle(group.groupId),
                    )
                    Text(
                        text = stringResource(R.string.group_members_count, members.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SharedSectionDivider()
            }

            if (activeOutboundLiveSession != null) {
                item(key = "live_location") {
                    OutboundLiveLocationCard(
                        session = activeOutboundLiveSession,
                        onStop = onStopLiveLocation,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                    SharedSectionDivider()
                }
            }

            item(key = "rename") {
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.group_rename)) },
                    leadingContent = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = { showRename = true },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            if (availableContactsToAdd.isNotEmpty()) {
                item(key = "add_member") {
                    SharedActionRow(
                        headlineContent = { Text(stringResource(R.string.group_add_member)) },
                        leadingContent = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                        onClick = { showAddMember = true },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            item(key = "div2") { SharedSectionDivider() }

            items(members, key = { it.memberDestHash }) { m ->
                val isSelf = m.memberDestHash.equals(myDestHash, ignoreCase = true)
                val isTrusted = isSelf || m.memberDestHash.lowercase() in trustedDests
                ListItem(
                    headlineContent = { Text(m.displayName.ifBlank { m.memberDestHash.take(8) }) },
                    supportingContent = if (!isTrusted) {
                        { Text(stringResource(R.string.unknown_sender_badge)) }
                    } else null,
                    leadingContent = { RelaisAvatar(name = m.displayName.ifBlank { "M" }, idHint = m.memberDestHash, size = 38.dp) },
                    trailingContent = if (!isTrusted) {
                        {
                            TextButton(onClick = { onAddNonContactMemberToContacts(m) }) {
                                Text(stringResource(R.string.action_add_contact))
                            }
                        }
                    } else null,
                )
            }

            item(key = "leave") {
                SharedSectionDivider()
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.group_leave), color = MaterialTheme.colorScheme.error) },
                    leadingContent = {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = onLeaveGroup,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }

    if (showRename) {
        var newName by remember(group.name) { mutableStateOf(group.name) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text(stringResource(R.string.group_rename)) },
            text = {
                OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true)
            },
            confirmButton = {
                Button(enabled = newName.isNotBlank(), onClick = { showRename = false; onRenameGroup(newName.trim()) }) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (showAddMember) {
        AlertDialog(
            onDismissRequest = { showAddMember = false },
            title = { Text(stringResource(R.string.group_add_member)) },
            text = {
                LazyColumn(modifier = Modifier.height(240.dp)) {
                    items(availableContactsToAdd, key = { it.destHash }) { c ->
                        SharedActionRow(
                            headlineContent = { Text(c.displayName) },
                            leadingContent = { RelaisAvatar(name = c.displayName, idHint = c.destHash, size = 34.dp) },
                            onClick = {
                                showAddMember = false
                                onAddContactToGroup(c.destHash)
                            },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAddMember = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
