package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind

internal object DesktopMessageForwarder {

    suspend fun forwardMessage(
        messagesDao: DesktopMessagesDao,
        vault: DesktopVault,
        outbound: DesktopOutboundDispatcher,
        localDestHex: String,
        router: LxmfRouter?,
        transport: RnsTransport?,
        sourceMessageHash: String,
        targets: List<Pair<String, Boolean>>,
        onStateUpdated: (() -> Unit)? = null,
    ): Int {
        if (targets.isEmpty() || localDestHex.isBlank()) return 0
        val source = messagesDao.getMessage(sourceMessageHash) ?: return 0
        if (!MessageForwardPolicy.canForward(
                kind = source.kind.name,
                body = source.body,
                attachmentPath = source.attachmentPath,
                metadataJson = source.metadataJson,
            )
        ) return 0

        val meta = when (source.kind) {
            SharedMessageKind.LOCATION -> MessageForwardPolicy.sanitizeLocationMetadataForForward(source.metadataJson) ?: return 0
            SharedMessageKind.CONTACT_CARD -> MessageForwardPolicy.sanitizeContactCardMetadataForForward(source.metadataJson) ?: return 0
            SharedMessageKind.VIDEO, SharedMessageKind.IMAGE -> MediaPreviewMetadata.sanitizeForForward(source.metadataJson)
            else -> ""
        }
        val uniqueTargets = targets
            .asSequence()
            .map { it.first.trim().lowercase() to it.second }
            .filter { it.first.isNotEmpty() }
            .distinctBy { it.first }
            .toList()

        var sentCount = 0
        for ((convId, isGroup) in uniqueTargets) {
            val clonedPath = if (source.attachmentPath.isNotBlank()) {
                vault.cloneAttachment(source.attachmentPath) ?: continue
            } else {
                ""
            }
            val now = System.currentTimeMillis()
            val msgHash = RelaisCryptoPrimitives.sha256Hex("$localDestHex:$convId:${System.nanoTime()}:$sentCount".toByteArray())
            val isSelf = !isGroup && convId == SharedConstants.SELF_NOTE_ID
            val msg = SharedMessage(
                messageHash = msgHash,
                conversationId = convId,
                isGroup = isGroup,
                senderDestHash = localDestHex.lowercase(),
                outgoing = true,
                body = source.body,
                kind = source.kind,
                deliveryState = if (isSelf) SharedDeliveryState.DELIVERED else SharedDeliveryState.SENDING,
                attachmentPath = clonedPath,
                attachmentMime = source.attachmentMime,
                attachmentName = source.attachmentName,
                attachmentSizeBytes = source.attachmentSizeBytes,
                mediaDurationMs = source.mediaDurationMs,
                metadataJson = meta,
                timestampMs = now,
                deliveredAtMs = if (isSelf) now else 0L,
                peerReadAtMs = if (isSelf) now else 0L,
            )
            messagesDao.upsertMessage(msg)
            onStateUpdated?.invoke()
            if (!isSelf) {
                if (router != null && transport != null) {
                    outbound.dispatchExistingMessage(router, transport, msg, onStateUpdated)
                } else if (!isGroup) {
                    messagesDao.enqueueOutbound("${msg.messageHash}:$convId", msg.messageHash, convId, "")
                }
            }
            sentCount++
        }
        return sentCount
    }
}
