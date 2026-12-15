package fr.sakemaer.relais.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.groups.domain.model.GroupMembershipStatus
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.ForwardTarget
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.shared.ui.components.formatSharedReplyPreview
import fr.sakemaer.relais.shared.ui.screens.SharedForwardPickerDialog

@Composable
fun RelaisForwardDialogHost(
    message: MessageModel,
    trustedContacts: List<ContactModel>,
    groups: List<GroupModel>,
    onForwardToTargets: (List<Pair<String, Boolean>>, onComplete: (Int) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val selfNoteTitle = stringResource(R.string.self_note_title)
    val groupLabel = stringResource(R.string.forward_group_subtitle)
    val targets = remember(trustedContacts, groups, selfNoteTitle, groupLabel) {
        buildList {
            add(ForwardTarget(SelfNoteConversation.CONVERSATION_ID, isGroup = false, displayName = selfNoteTitle))
            groups.filter { it.membershipStatus == GroupMembershipStatus.JOINED }.forEach { g ->
                add(ForwardTarget(g.groupId, isGroup = true, displayName = g.name, subtitle = groupLabel))
            }
            trustedContacts.forEach { c ->
                add(ForwardTarget(c.destHash, isGroup = false, displayName = c.displayName))
            }
        }
    }
    val preview = remember(message) {
        formatSharedReplyPreview(message.messageKind.name, message.body, message.attachmentName)
    }
    SharedForwardPickerDialog(
        targets = targets,
        previewText = preview,
        onConfirm = { selected ->
            onDismiss()
            onForwardToTargets(selected.map { it.conversationId to it.isGroup }) { count ->
                val msg = when {
                    count <= 0 -> context.getString(R.string.forward_failed)
                    count == 1 -> context.getString(R.string.forward_sent)
                    else -> context.getString(R.string.forward_sent_count, count)
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        },
        onDismiss = onDismiss,
    )
}
