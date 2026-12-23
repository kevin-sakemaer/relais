package fr.sakemaer.relais.service

import fr.sakemaer.relais.reticulum.media.OggOpusContainer
import fr.sakemaer.relais.features.messaging.domain.ForwardAudioWireMode
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import org.json.JSONObject

internal object RelaisOutboundFieldBuilder {

    fun buildFieldsForMessage(
        db: RelaisDatabase,
        contactsDao: ContactsAndGroupsDao,
        msg: MessageRow,
        messagesDao: MessagesAndQueueDao? = null,
    ): Map<Int, Any?> {
        val out = LinkedHashMap<Int, Any?>()
        out.putAll(LxmfReadReceiptCodec.encodeCapabilityFields(LxmfConstants.CAP_DEFAULT_MASK))
        if (msg.replyToHash.length == 64) {
            out.putAll(LxmfInteractionCodec.encodeReplyFields(msg.replyToHash, msg.replyQuote))
        }
        if (msg.conversationType == ConversationType.GROUP) {
            val group = contactsDao.getGroup(msg.conversationId)
            val members = contactsDao.listGroupMembers(msg.conversationId, activeOnly = true)
            out.putAll(
                LxmfGroupCodec.encodeFields(
                    LxmfGroupCodec.GroupEnvelope(
                        groupIdHex = msg.conversationId,
                        action = LxmfGroupCodec.GroupAction.MESSAGE,
                        groupName = group?.name.orEmpty(),
                        members = members.map {
                            LxmfGroupCodec.GroupMemberDescriptor(
                                it.memberDestHash,
                                it.displayName,
                                it.publicKeyHex.takeIf { pk -> pk.length == 128 },
                            )
                        },
                    ),
                ),
            )
        }
        when (msg.messageKind) {
            MessageKind.IMAGE -> {
                val bytes = db.vault.attachments.readBytes(msg.attachmentPath)
                if (bytes != null) {
                    if (MessageForwardPolicy.resolveImageWireMode(bytes.size.toLong()) == ForwardImageWireMode.LXMF_IMAGE) {
                        val ext = msg.attachmentName.substringAfterLast('.', "jpg")
                        out.putAll(LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(ext, bytes)))
                    } else {
                        out.putAll(
                            LxmfAttachmentsCodec.encodeFields(
                                files = listOf(LxmfAttachmentsCodec.FileAttachment(msg.attachmentName.ifBlank { "image.bin" }, bytes)),
                            ),
                        )
                    }
                }
            }
            MessageKind.AUDIO -> {
                val bytes = db.vault.attachments.readBytes(msg.attachmentPath)
                if (bytes != null) {
                    val mode = MessageForwardPolicy.resolveAudioWireMode(
                        mimeType = msg.attachmentMime,
                        fileName = msg.attachmentName,
                        isOggOpus = OggOpusContainer.isOggContainer(bytes),
                    )
                    if (mode == ForwardAudioWireMode.OPUS_VOICE_NOTE) {
                        out.putAll(
                            LxmfAttachmentsCodec.encodeFields(
                                audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, bytes),
                            ),
                        )
                    } else {
                        out.putAll(
                            LxmfAttachmentsCodec.encodeFields(
                                files = listOf(LxmfAttachmentsCodec.FileAttachment(msg.attachmentName.ifBlank { "audio.bin" }, bytes)),
                            ),
                        )
                    }
                }
            }
            MessageKind.VIDEO,
            MessageKind.FILE -> {
                val bytes = db.vault.attachments.readBytes(msg.attachmentPath)
                if (bytes != null) {
                    out.putAll(
                        LxmfAttachmentsCodec.encodeFields(
                            files = listOf(LxmfAttachmentsCodec.FileAttachment(msg.attachmentName.ifBlank { "file.bin" }, bytes)),
                        ),
                    )
                }
            }
            MessageKind.CONTACT_CARD -> {
                parseContactCardMeta(msg.metadataJson)?.let { card ->
                    out.putAll(LxmfContactCardCodec.encodeFields(card))
                }
            }
            MessageKind.LOCATION -> {
                parseLocationMeta(msg.metadataJson)?.let { loc ->
                    out[LxmfConstants.FIELD_TELEMETRY] = LxmfTelemetryCodec.encodeTelemetryField(loc)
                    out[LxmfConstants.FIELD_LOCATION_PIN] = 1
                }
            }
            else -> Unit
        }
        appendPiggybackedReadReceipts(out, contactsDao, messagesDao, msg)
        return out
    }

    private fun appendPiggybackedReadReceipts(
        out: MutableMap<Int, Any?>,
        contactsDao: ContactsAndGroupsDao,
        messagesDao: MessagesAndQueueDao?,
        msg: MessageRow,
    ) {
        if (messagesDao == null || msg.conversationType != ConversationType.DIRECT || SelfNoteConversation.isSelfNote(msg.conversationId)) return
        if (contactsDao.getContact(msg.conversationId)?.supportsReadReceipts != true) return
        val snap = messagesDao.listRecentReadReceiptCandidates(msg.conversationId)
        if (snap.hashes.isEmpty()) return
        val replyExtra = if (msg.replyToHash.length == 64) 36 + msg.replyQuote.trim().take(240).toByteArray(Charsets.UTF_8).size else 0
        val kindExtra = when (msg.messageKind) {
            MessageKind.LOCATION -> 90
            MessageKind.CONTACT_CARD -> 180
            else -> 0
        }
        val baseOppBytes = 108 + msg.body.toByteArray(Charsets.UTF_8).size + replyExtra + kindExtra
        val hasAtt = msg.attachmentPath.isNotBlank() || msg.attachmentSizeBytes > 0L
        val piggy = ReadReceiptDeliveryPolicy.selectPiggybackHashes(baseOppBytes, hasAtt, snap.hashes)
        if (piggy.isNotEmpty()) {
            out.putAll(LxmfReadReceiptCodec.encodeReadReceiptFields(piggy, snap.latestReadAtMs))
        }
    }

    fun estimateBytes(msg: MessageRow): Int =
        msg.body.toByteArray(Charsets.UTF_8).size + msg.attachmentSizeBytes.toInt() + 1024

    private fun parseContactCardMeta(json: String): LxmfContactCardCodec.ContactCardPayload? {
        if (json.isBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            LxmfContactCardCodec.ContactCardPayload(
                destHashHex = obj.getString("dest"),
                displayName = obj.optString("name", ""),
                publicKeyHex = obj.optString("pk", "").takeIf { it.length == 128 },
                introNote = obj.optString("note", ""),
            )
        }.getOrNull()
    }

    private fun parseLocationMeta(json: String): LxmfTelemetryCodec.LocationTelemetry? {
        if (json.isBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            LxmfTelemetryCodec.LocationTelemetry(
                latitude = obj.getDouble("lat"),
                longitude = obj.getDouble("lon"),
                altitudeM = obj.optDouble("alt", 0.0),
                speedMps = 0.0,
                bearingDeg = 0.0,
                accuracyM = obj.optDouble("acc", 0.0),
                fixTimestampSec = obj.optLong("ts", System.currentTimeMillis() / 1000L),
                batteryPercent = if (obj.has("batt")) obj.optInt("batt").takeIf { it in 0..100 } else null,
                batteryCharging = if (obj.has("chg")) obj.optBoolean("chg") else null,
            )
        }.getOrNull()
    }
}
