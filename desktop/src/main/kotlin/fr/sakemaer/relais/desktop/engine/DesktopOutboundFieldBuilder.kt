package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.reticulum.media.OggOpusContainer
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.messaging.domain.ForwardAudioWireMode
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind

internal object DesktopOutboundFieldBuilder {

    fun buildFieldsForMessage(
        contactsDao: DesktopContactsGroupsDao,
        vault: DesktopVault,
        msg: SharedMessage,
        localDestHex: String,
        messagesDao: DesktopMessagesDao? = null,
    ): Pair<LinkedHashMap<Int, Any?>, List<String>> {
        val fields = LinkedHashMap<Int, Any?>()
        fields[LxmfConstants.FIELD_CLIENT_CAPABILITIES] = LxmfConstants.CAP_DEFAULT_MASK
        if (msg.replyToHash.isNotBlank()) {
            fields.putAll(LxmfInteractionCodec.encodeReplyFields(msg.replyToHash, msg.replyQuote))
        }
        val targets = if (msg.isGroup) {
            val g = contactsDao.getGroup(msg.conversationId)
            val members = contactsDao.listGroupMembers(msg.conversationId).map {
                LxmfGroupCodec.GroupMemberDescriptor(it.memberDestHash, it.displayName, it.publicKeyHex.takeIf { p -> p.length == 128 })
            }
            fields.putAll(
                LxmfGroupCodec.encodeFields(
                    LxmfGroupCodec.GroupEnvelope(msg.conversationId, LxmfGroupCodec.GroupAction.MESSAGE, g?.name.orEmpty(), members, localDestHex),
                ),
            )
            members.map { it.destHashHex }.filter { !it.equals(localDestHex, ignoreCase = true) }
        } else {
            listOf(msg.conversationId)
        }
        val bytes = if (msg.attachmentPath.isNotBlank()) vault.readAttachmentBytes(msg.attachmentPath) else null
        when (msg.kind) {
            SharedMessageKind.IMAGE -> if (bytes != null) {
                if (MessageForwardPolicy.resolveImageWireMode(bytes.size.toLong()) == ForwardImageWireMode.LXMF_IMAGE) {
                    fields.putAll(LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(msg.attachmentName.substringAfterLast('.', "jpg"), bytes)))
                } else {
                    fields.putAll(LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(msg.attachmentName.ifBlank { "image.bin" }, bytes))))
                }
            }
            SharedMessageKind.AUDIO -> if (bytes != null) {
                val mode = MessageForwardPolicy.resolveAudioWireMode(msg.attachmentMime, msg.attachmentName, OggOpusContainer.isOggContainer(bytes))
                if (mode == ForwardAudioWireMode.OPUS_VOICE_NOTE) {
                    fields.putAll(LxmfAttachmentsCodec.encodeFields(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, bytes)))
                } else {
                    fields.putAll(LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(msg.attachmentName.ifBlank { "audio.bin" }, bytes))))
                }
            }
            SharedMessageKind.VIDEO,
            SharedMessageKind.FILE -> if (bytes != null) {
                fields.putAll(LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(msg.attachmentName.ifBlank { "file.bin" }, bytes))))
            }
            SharedMessageKind.LOCATION -> parseLocationMeta(msg.metadataJson)?.let { loc ->
                fields[LxmfConstants.FIELD_TELEMETRY] = LxmfTelemetryCodec.encodeTelemetryField(loc)
                fields[LxmfConstants.FIELD_LOCATION_PIN] = 1
            }
            SharedMessageKind.CONTACT_CARD -> parseContactCardMeta(msg.metadataJson)?.let { card ->
                fields.putAll(LxmfContactCardCodec.encodeFields(card))
            }
            else -> Unit
        }
        appendPiggybackedReadReceipts(fields, contactsDao, messagesDao, msg)
        return fields to targets
    }

    private fun appendPiggybackedReadReceipts(
        fields: MutableMap<Int, Any?>,
        contactsDao: DesktopContactsGroupsDao,
        messagesDao: DesktopMessagesDao?,
        msg: SharedMessage,
    ) {
        if (messagesDao == null || msg.isGroup || msg.conversationId == SharedConstants.SELF_NOTE_ID) return
        if (contactsDao.getContact(msg.conversationId)?.supportsReadReceipts != true) return
        val snap = messagesDao.listRecentReadReceiptCandidates(msg.conversationId)
        if (snap.hashes.isEmpty()) return
        val replyExtra = if (msg.replyToHash.length == 64) 36 + msg.replyQuote.trim().take(240).toByteArray(Charsets.UTF_8).size else 0
        val kindExtra = when (msg.kind) {
            SharedMessageKind.LOCATION -> 90
            SharedMessageKind.CONTACT_CARD -> 180
            else -> 0
        }
        val baseOppBytes = 108 + msg.body.toByteArray(Charsets.UTF_8).size + replyExtra + kindExtra
        val hasAtt = msg.attachmentPath.isNotBlank() || msg.attachmentSizeBytes > 0L
        val piggy = ReadReceiptDeliveryPolicy.selectPiggybackHashes(baseOppBytes, hasAtt, snap.hashes)
        if (piggy.isNotEmpty()) {
            fields.putAll(LxmfReadReceiptCodec.encodeReadReceiptFields(piggy, snap.latestReadAtMs))
        }
    }

    private fun parseLocationMeta(json: String): LxmfTelemetryCodec.LocationTelemetry? {
        val clean = MessageForwardPolicy.sanitizeLocationMetadataForForward(json) ?: return null
        val lat = extractDouble(clean, "lat") ?: return null
        val lon = extractDouble(clean, "lon") ?: return null
        return LxmfTelemetryCodec.LocationTelemetry(
            latitude = lat,
            longitude = lon,
            altitudeM = extractDouble(clean, "alt") ?: 0.0,
            speedMps = 0.0,
            bearingDeg = 0.0,
            accuracyM = extractDouble(clean, "acc") ?: 0.0,
            fixTimestampSec = extractLong(clean, "ts") ?: 0L,
            batteryPercent = extractLong(clean, "batt")?.toInt(),
            batteryCharging = extractBoolean(clean, "chg"),
        )
    }

    private fun parseContactCardMeta(json: String): LxmfContactCardCodec.ContactCardPayload? {
        val clean = MessageForwardPolicy.sanitizeContactCardMetadataForForward(json) ?: return null
        val dest = extractString(clean, "dest") ?: return null
        return LxmfContactCardCodec.ContactCardPayload(
            destHashHex = dest,
            displayName = extractString(clean, "name").orEmpty(),
            publicKeyHex = extractString(clean, "pk")?.takeIf { it.length == 128 },
            introNote = extractString(clean, "note").orEmpty(),
        )
    }

    private fun extractDouble(json: String, key: String): Double? =
        Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""").find(json)?.groupValues?.get(1)?.toDoubleOrNull()

    private fun extractLong(json: String, key: String): Long? =
        Regex(""""$key"\s*:\s*(-?\d+)""").find(json)?.groupValues?.get(1)?.toLongOrNull()

    private fun extractBoolean(json: String, key: String): Boolean? =
        Regex(""""$key"\s*:\s*(true|false)""").find(json)?.groupValues?.get(1)?.toBooleanStrictOrNull()

    private fun extractString(json: String, key: String): String? {
        val raw = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json)?.groupValues?.get(1) ?: return null
        return raw.replace("\\\"", "\"").replace("\\n", "\n").replace("\\r", "\r").replace("\\t", "\t").replace("\\\\", "\\")
    }
}
