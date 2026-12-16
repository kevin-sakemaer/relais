package fr.sakemaer.relais.shared.ui.screens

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
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedRenameContactDialog(
    currentCustomName: String,
    announcedName: String,
    onConfirm: (String) -> Unit,
    onClearCustomName: () -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(currentCustomName) { mutableStateOf(currentCustomName) }
    val saveEnabled = draft.trim().isNotEmpty() || currentCustomName.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("contact_rename")) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(40) },
                label = { Text(tr("contact_custom_name_label")) },
                placeholder = { if (announcedName.isNotBlank()) Text(announcedName) },
                supportingText = if (announcedName.isNotBlank()) {
                    { Text(tr("contact_announced_name_sub", announcedName)) }
                } else {
                    null
                },
                trailingIcon = if (draft.isNotEmpty()) {
                    {
                        IconButton(onClick = { draft = "" }, modifier = Modifier.handCursor()) {
                            Icon(Icons.Default.Close, contentDescription = tr("action_clear"))
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = saveEnabled,
                onClick = {
                    val trimmed = draft.trim()
                    if (trimmed.isEmpty()) onClearCustomName() else onConfirm(trimmed)
                },
                modifier = Modifier.handCursor(saveEnabled),
            ) {
                Text(tr("action_save"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(tr("action_cancel"))
            }
        },
    )
}

@Composable
fun SharedIntroduceContactDialog(
    targetName: String,
    candidates: List<SharedContact>,
    onConfirm: (otherDestHash: String, note: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedDest by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${tr("contact_introduce_to")} ($targetName)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(tr("contact_introduce_note_hint")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.height(220.dp)) {
                    items(candidates, key = { it.destHash }) { candidate ->
                        val chosen = selectedDest == candidate.destHash
                        SharedActionRow(
                            headlineContent = { Text(candidate.displayName) },
                            leadingContent = {
                                SharedRelaisAvatar(name = candidate.displayName, idHint = candidate.destHash, size = 36.dp)
                            },
                            trailingContent = if (chosen) {
                                { Text("✓", color = MaterialTheme.colorScheme.primary) }
                            } else {
                                null
                            },
                            onClick = { selectedDest = candidate.destHash },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedDest != null,
                onClick = { selectedDest?.let { onConfirm(it, note) } },
                modifier = Modifier.handCursor(selectedDest != null),
            ) {
                Text(tr("action_send"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(tr("action_cancel"))
            }
        },
    )
}
