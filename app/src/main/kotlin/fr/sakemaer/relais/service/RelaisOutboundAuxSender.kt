package fr.sakemaer.relais.service

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import java.util.UUID

/** Auxiliary outbound senders extracted to keep [RelaisOutboundDispatcher] concise. */
internal object RelaisOutboundAuxSender {

    suspend fun sendContactCardDirect(
        messagesDao: MessagesAndQueueDao,
        recipientDestHash: String,
        card: LxmfContactCardCodec.ContactCardPayload,
        localSenderHex: String,
        sendRow: suspend (MessageRow) -> Unit,
    ): Boolean {
        val msgHash = UUID.randomUUID().toString()
        val meta = """{"dest":"${card.destHashHex}","name":"${card.displayName.replace("\"", "\\\"")}","pk":"${card.publicKeyHex.orEmpty()}","note":"${card.introNote.replace("\"", "\\\"")}"}"""
        val row = MessageRow(
            messageHash = msgHash,
            conversationId = recipientDestHash.lowercase(),
            conversationType = ConversationType.DIRECT,
            senderDestHash = localSenderHex,
            outgoing = true,
            body = LxmfContactCardCodec.buildFallbackBody(card),
            messageKind = MessageKind.CONTACT_CARD,
            deliveryState = DeliveryState.SENDING,
            metadataJson = meta,
            timestampMs = System.currentTimeMillis(),
            readAtMs = System.currentTimeMillis(),
        )
        messagesDao.upsertMessage(row)
        sendRow(row)
        return true
    }

    suspend fun sendLiveTelemetry(
        router: LxmfRouter,
        conversationId: String,
        isGroup: Boolean,
        tel: LxmfTelemetryCodec.LocationTelemetry,
        appendGroupFields: (MutableMap<Int, Any?>, String) -> Unit,
        resolveTargets: (String, Boolean, String) -> List<String>,
        dispatch: suspend (String, ByteArray, Map<Int, Any?>, Boolean) -> LxmfRouter.SendResult,
    ) {
        val fields = LinkedHashMap<Int, Any?>()
        fields[LxmfConstants.FIELD_TELEMETRY] = LxmfTelemetryCodec.encodeTelemetryField(tel)
        if (isGroup) appendGroupFields(fields, conversationId)
        for (tHex in resolveTargets(conversationId, isGroup, router.deliveryDestHex)) {
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(tHex) }.getOrNull() ?: continue
            dispatch(tHex, destBytes, fields, false)
        }
    }
}
