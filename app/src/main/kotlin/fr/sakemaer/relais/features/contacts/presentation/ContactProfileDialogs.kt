package fr.sakemaer.relais.features.contacts.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

@Composable
internal fun RenameContactDialog(
    currentCustomName: String,
    announcedName: String,
    onConfirm: (String) -> Unit,
    onClearCustomName: () -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(currentCustomName) { mutableStateOf(currentCustomName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.contact_rename)) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(40) },
                label = { Text(stringResource(R.string.contact_custom_name_label)) },
                placeholder = { if (announcedName.isNotBlank()) Text(announcedName) },
                supportingText = if (announcedName.isNotBlank()) {
                    { Text(stringResource(R.string.contact_announced_name_sub, announcedName)) }
                } else null,
                trailingIcon = if (draft.isNotEmpty()) {
                    {
                        IconButton(onClick = { draft = "" }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_clear))
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = draft.trim().isNotEmpty() || currentCustomName.isNotBlank(),
                onClick = {
                    val trimmed = draft.trim()
                    if (trimmed.isEmpty()) onClearCustomName() else onConfirm(trimmed)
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

@Composable
internal fun IntroducePickDialog(
    targetName: String,
    candidates: List<ContactModel>,
    onConfirm: (otherDestHash: String, note: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedDest by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${stringResource(R.string.contact_introduce_to)} ($targetName)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.contact_introduce_note_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.height(220.dp)) {
                    items(candidates, key = { it.destHash }) { c ->
                        val chosen = selectedDest == c.destHash
                        ListItem(
                            headlineContent = { Text(c.displayName) },
                            leadingContent = { RelaisAvatar(name = c.displayName, idHint = c.destHash, size = 36.dp) },
                            trailingContent = if (chosen) {
                                { Text("✓", color = MaterialTheme.colorScheme.primary) }
                            } else null,
                            modifier = Modifier.clickable { selectedDest = c.destHash },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedDest != null,
                onClick = { selectedDest?.let { onConfirm(it, note) } },
            ) {
                Text(stringResource(R.string.action_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
