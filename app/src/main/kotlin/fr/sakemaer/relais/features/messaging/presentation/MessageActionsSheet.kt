package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel

private val QuickReactions = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsSheet(
    message: MessageModel,
    myDestHash: String,
    reactions: List<MessageReactionModel>,
    onToggleReaction: (emoji: String, currentlyMine: Boolean) -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onSave: (() -> Unit)?,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            if (MessageReactionPolicy.canAddReactionToMessage(message.outgoing)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    QuickReactions.forEach { emoji ->
                        val mine = reactions.any { it.emoji == emoji && it.senderHash.equals(myDestHash, ignoreCase = true) }
                        Surface(
                            shape = CircleShape,
                            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            onClick = {
                                onToggleReaction(emoji, mine)
                                onDismiss()
                            },
                        ) {
                            Text(
                                text = emoji,
                                fontSize = 24.sp,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
                HorizontalDivider()
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.action_reply)) },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null) },
                modifier = Modifier.clickable { onDismiss(); onReply() },
            )
            if (message.body.isNotBlank()) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.action_copy)) },
                    leadingContent = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                    modifier = Modifier.clickable { onDismiss(); onCopy() },
                )
            }
            if (onSave != null && message.attachmentPath.isNotBlank() && message.messageKind != MessageContentKind.AUDIO) {
                val saveRes = if (message.messageKind == MessageContentKind.FILE) R.string.action_download else R.string.action_save
                ListItem(
                    headlineContent = { Text(stringResource(saveRes)) },
                    leadingContent = { Icon(Icons.Default.Download, contentDescription = null) },
                    modifier = Modifier.clickable { onDismiss(); onSave() },
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.action_info)) },
                leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
                modifier = Modifier.clickable { onDismiss(); onInfo() },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                modifier = Modifier.clickable { onDismiss(); onDelete() },
            )
        }
    }
}
