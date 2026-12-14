package fr.sakemaer.relais.service

import android.util.Log
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.PendingOutboundRow
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundRecoveryPolicy
import java.io.File

internal object RelaisOutboundRecovery {

    fun recoverOrphanedSendingMessages(
        contactsDao: ContactsAndGroupsDao,
        messagesDao: MessagesAndQueueDao,
        localDestHex: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val orphans = messagesDao.listOrphanSendingMessages()
        if (orphans.isEmpty()) return 0
        var recovered = 0
        val cleanLocal = localDestHex.lowercase()

        for (msg in orphans) {
            if (messagesDao.countPendingQueueForMessage(msg.messageHash) > 0) {
                messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.QUEUED_WAITING_ONLINE)
                recovered++
                continue
            }
            val hasAtt = msg.attachmentPath.isNotBlank()
            val attExists = hasAtt && File(msg.attachmentPath).isFile
            val isSelf = msg.conversationType == ConversationType.DIRECT && SelfNoteConversation.isSelfNote(msg.conversationId)
            when (
                OutboundRecoveryPolicy.decideOrphanSendingAction(
                    timestampMs = msg.timestampMs,
                    nowMs = nowMs,
                    isSelfNote = isSelf,
                    hasAttachment = hasAtt,
                    attachmentExists = attExists,
                )
            ) {
                OutboundRecoveryPolicy.RecoveryAction.MARK_DELIVERED -> {
                    messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.DELIVERED, updatedAtMs = nowMs)
                    recovered++
                }
                OutboundRecoveryPolicy.RecoveryAction.MARK_FAILED -> {
                    messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.FAILED)
                    recovered++
                }
                OutboundRecoveryPolicy.RecoveryAction.REQUEUE -> {
                    val targets = if (msg.conversationType == ConversationType.GROUP) {
                        contactsDao.listGroupMembers(msg.conversationId, activeOnly = true)
                            .map { it.memberDestHash.lowercase() }
                            .filter { it != cleanLocal }
                    } else {
                        listOf(msg.conversationId.lowercase())
                    }
                    if (targets.isEmpty()) {
                        messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.FAILED)
                    } else {
                        for (targetHex in targets) {
                            messagesDao.enqueueOutbound(
                                PendingOutboundRow(
                                    queueId = "${msg.messageHash}:$targetHex",
                                    messageHash = msg.messageHash,
                                    targetDestHash = targetHex,
                                    groupId = if (msg.conversationType == ConversationType.GROUP) msg.conversationId else "",
                                    reason = "RECOVERED_AFTER_RESTART",
                                    attempts = 0,
                                    nextRetryMs = nowMs,
                                    createdAtMs = msg.timestampMs,
                                ),
                            )
                        }
                        messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.QUEUED_WAITING_ONLINE)
                    }
                    recovered++
                }
            }
        }
        if (recovered > 0) {
            Log.i("RelaisOutbound", "Recovered $recovered orphaned SENDING message(s) after startup")
        }
        return recovered
    }

    fun markUploadCancelled(messagesDao: MessagesAndQueueDao, messageHash: String) {
        messagesDao.removeQueueItemsForMessage(messageHash)
        val cur = messagesDao.getMessage(messageHash)?.deliveryState
        if (cur == null || cur == DeliveryState.SENDING || cur == DeliveryState.QUEUED_WAITING_ONLINE) {
            messagesDao.updateDeliveryState(messageHash, DeliveryState.FAILED)
        }
    }
}
