package fr.sakemaer.relais.service

import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy

internal object RelaisMessageForwarder {

    fun forwardMessage(
        db: RelaisDatabase,
        messagesDao: MessagesAndQueueDao,
        gateway: RelaisOutboundGateway,
        sourceMessageHash: String,
        targets: List<Pair<String, Boolean>>,
    ): Int {
        if (targets.isEmpty()) return 0
        val source = messagesDao.getMessage(sourceMessageHash) ?: return 0
        if (!MessageForwardPolicy.canForward(
                kind = source.messageKind.name,
                body = source.body,
                attachmentPath = source.attachmentPath,
                metadataJson = source.metadataJson,
            )
        ) return 0

        val meta = when (source.messageKind) {
            MessageKind.LOCATION -> MessageForwardPolicy.sanitizeLocationMetadataForForward(source.metadataJson) ?: return 0
            MessageKind.CONTACT_CARD -> MessageForwardPolicy.sanitizeContactCardMetadataForForward(source.metadataJson) ?: return 0
            MessageKind.VIDEO, MessageKind.IMAGE -> MediaPreviewMetadata.sanitizeForForward(source.metadataJson)
            else -> ""
        }
        val extHint = source.attachmentName.substringAfterLast('.', "bin").ifBlank { "bin" }
        val uniqueTargets = targets
            .asSequence()
            .map { it.first.trim().lowercase() to it.second }
            .filter { it.first.isNotEmpty() }
            .distinctBy { it.first }
            .toList()

        var sentCount = 0
        for ((convId, isGroup) in uniqueTargets) {
            val clonedPath = if (source.attachmentPath.isNotBlank()) {
                db.vault.attachments.cloneFile(source.attachmentPath, extHint) ?: continue
            } else {
                ""
            }
            gateway.sendForwardedMessage(
                conversationId = convId,
                isGroup = isGroup,
                kind = source.messageKind,
                body = source.body,
                attachmentPath = clonedPath,
                attachmentMime = source.attachmentMime,
                attachmentName = source.attachmentName,
                attachmentSizeBytes = source.attachmentSizeBytes,
                mediaDurationMs = source.mediaDurationMs,
                metadataJson = meta,
            )
            sentCount++
        }
        return sentCount
    }
}
