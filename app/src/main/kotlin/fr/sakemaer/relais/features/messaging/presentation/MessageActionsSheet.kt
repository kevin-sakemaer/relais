package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedQuickReactionBar
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionsSheet(
    message: MessageModel,
    myDestHash: String,
    reactions: List<MessageReactionModel>,
    onToggleReaction: (emoji: String, currentlyMine: Boolean) -> Unit,
    onRetry: (() -> Unit)? = null,
    onReply: () -> Unit,
    onForward: (() -> Unit)? = null,
    onCopy: () -> Unit,
    onSave: (() -> Unit)?,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 20.dp)) {
            if (MessageReactionPolicy.canAddReactionToMessage(message.outgoing)) {
                val mySelected = reactions
                    .filter { it.senderHash.equals(myDestHash, ignoreCase = true) }
                    .map { it.emoji }
                    .toSet()
                SharedQuickReactionBar(
                    onSelectEmoji = { emoji ->
                        onToggleReaction(emoji, emoji in mySelected)
                        onDismiss()
                    },
                    selectedEmojis = mySelected,
                    buttonSize = 44.dp,
                    emojiFontSize = 24.sp,
                    showUnselectedSurface = true,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                )
                SharedSectionDivider()
            }
            val rowMod = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            if (onRetry != null) {
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.action_retry)) },
                    leadingContent = { Icon(Icons.Default.Refresh, contentDescription = null) },
                    onClick = { onDismiss(); onRetry() },
                    modifier = rowMod,
                )
            }
            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.action_reply)) },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null) },
                onClick = { onDismiss(); onReply() },
                modifier = rowMod,
            )
            if (onForward != null) {
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.action_forward)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null) },
                    onClick = { onDismiss(); onForward() },
                    modifier = rowMod,
                )
            }
            if (message.body.isNotBlank()) {
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.action_copy)) },
                    leadingContent = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                    onClick = { onDismiss(); onCopy() },
                    modifier = rowMod,
                )
            }
            if (onSave != null && message.attachmentPath.isNotBlank() && message.messageKind != MessageContentKind.AUDIO) {
                val saveRes = if (message.messageKind == MessageContentKind.FILE) R.string.action_download else R.string.action_save
                SharedActionRow(
                    headlineContent = { Text(stringResource(saveRes)) },
                    leadingContent = { Icon(Icons.Default.Download, contentDescription = null) },
                    onClick = { onDismiss(); onSave() },
                    modifier = rowMod,
                )
            }
            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.action_info)) },
                leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
                onClick = { onDismiss(); onInfo() },
                modifier = rowMod,
            )
            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = { onDismiss(); onDelete() },
                modifier = rowMod,
            )
        }
    }
}
