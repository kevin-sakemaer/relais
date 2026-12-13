package fr.sakemaer.relais.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.ui.components.RelaisAvatar

@Composable
internal fun ShareContactPickerDialog(
    conversationId: String,
    trustedContacts: List<ContactModel>,
    onSelectContact: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.attach_contact)) },
        text = {
            val shareable = trustedContacts.filter { it.destHash != conversationId }
            if (shareable.isEmpty()) {
                Text(stringResource(R.string.contacts_empty))
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                    items(shareable, key = { it.destHash }) { c ->
                        ListItem(
                            headlineContent = { Text(c.displayName) },
                            leadingContent = { RelaisAvatar(name = c.displayName, idHint = c.destHash, size = 36.dp) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectContact(c.destHash) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
