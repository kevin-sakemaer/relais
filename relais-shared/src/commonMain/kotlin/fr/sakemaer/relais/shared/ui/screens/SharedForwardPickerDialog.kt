package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import fr.sakemaer.relais.features.messaging.domain.ForwardTarget
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.shared.ui.components.SharedSelfNoteAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedForwardPickerDialog(
    targets: List<ForwardTarget>,
    previewText: String,
    onConfirm: (List<ForwardTarget>) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    val filtered = remember(targets, query) { MessageForwardPolicy.filterEligibleTargets(targets, query) }
    val normalizedById = remember(targets) { targets.associateBy { it.conversationId.trim().lowercase() } }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(tr("forward_to_title"), style = MaterialTheme.typography.titleLarge)
                if (previewText.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(tr("forward_search_hint")) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                SharedSectionDivider(verticalPadding = 2.dp)
                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text(tr("forward_no_targets"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(filtered, key = { it.conversationId }) { target ->
                            val isSelected = target.conversationId in selectedIds
                            SharedActionRow(
                                headlineContent = { Text(target.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = target.subtitle.takeIf { it.isNotBlank() }?.let { sub ->
                                    { Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                },
                                leadingContent = {
                                    when {
                                        target.conversationId == SharedConstants.SELF_NOTE_ID -> SharedSelfNoteAvatar(size = 36.dp)
                                        target.isGroup -> Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            modifier = Modifier.size(36.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                        else -> SharedRelaisAvatar(name = target.displayName, idHint = target.conversationId, size = 36.dp)
                                    }
                                },
                                trailingContent = { Checkbox(checked = isSelected, onCheckedChange = null) },
                                onClick = {
                                    selectedIds = if (isSelected) selectedIds - target.conversationId else selectedIds + target.conversationId
                                },
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                        Text(tr("action_cancel"))
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                    Button(
                        enabled = selectedIds.isNotEmpty(),
                        onClick = {
                            val chosen = selectedIds.mapNotNull { normalizedById[it] }
                            if (chosen.isNotEmpty()) onConfirm(chosen)
                        },
                        modifier = Modifier.handCursor(enabled = selectedIds.isNotEmpty()),
                    ) {
                        Text(tr("forward_confirm_count", selectedIds.size))
                    }
                }
            }
        }
    }
}
