package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import fr.sakemaer.relais.reticulum.lxmf.TelemetrySnapshot
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedTypingActivity
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.shared.core.sanitizeLocalFileName
import java.util.concurrent.ConcurrentHashMap

class DesktopInboundHandler(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val messagesDao: DesktopMessagesDao,
    private val vault: DesktopVault,
    private val platform: DesktopPlatformActions,
) {
    private val typingStates = ConcurrentHashMap<String, MutableMap<String, Pair<SharedTypingActivity, Long>>>()

    var onDataChanged: (() -> Unit)? = null
    var onInboundMessageSeqIncrement: (() -> Unit)? = null

    fun classifyAnnounceAspect(identity: fr.sakemaer.relais.reticulum.crypto.RnsIdentity, destHash: ByteArray): String = when {
        RnsDestination.destinationHash(identity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY).contentEquals(destHash) -> "lxmf.delivery"
        RnsDestination.destinationHash(identity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION).contentEquals(destHash) -> "lxmf.propagation"
        RnsDestination.destinationHash(identity, "lxst", "telephony").contentEquals(destHash) -> "lxst.telephony"
        else -> "other"
    }

    fun handleAnnounce(
        evt: fr.sakemaer.relais.reticulum.rns.RnsTransport.InboundAnnounceEvent,
    ): Pair<String, String> {
        val ann = evt.announce
        val aspect = classifyAnnounceAspect(ann.identity, ann.destinationHash)
        val name = if (aspect == "lxmf.propagation") {
            LxmaUriCodec.decodePropagationAnnounceAppData(ann.appData).displayName
        } else {
            LxmaUriCodec.decodeAnnounceAppData(ann.appData).displayName
        }
        val annPubHex = RelaisCryptoPrimitives.toHexLower(ann.identity.publicKey)
        identityDao.upsertAnnounce(
            SharedAnnounce(
                destHash = ann.destHashHex,
                identityHash = ann.identity.hexHash,
                publicKeyHex = annPubHex,
                displayName = name,
                aspect = aspect,
                hops = ann.hops,
                viaInterface = evt.interfaceId,
                lastSeenMs = System.currentTimeMillis(),
            ),
        )
        if (aspect == "lxmf.delivery") {
            contactsDao.getContact(ann.destHashHex)?.let { existing ->
                if (existing.publicKeyHex.isBlank() || (name.isNotBlank() && existing.announcedName != name)) {
                    contactsDao.upsertContact(
                        destHash = existing.destHash,
                        displayName = name.ifBlank { existing.displayName },
                        identityHash = ann.identity.hexHash,
                        publicKeyHex = annPubHex,
                        trustState = when {
                            existing.isBlocked -> "BLOCKED"
                            existing.isTrusted -> "TRUSTED"
                            else -> "REQUEST_PENDING"
                        },
                    )
                }
            }
        }
        return aspect to name
    }

    fun handleInboundLxmf(msg: LxmfMessage, router: LxmfRouter, onReplyTelemetry: (String) -> Unit) {
        val senderHex = msg.sourceHex
        val msgHashHex = msg.messageHashHex.ifBlank {
            RelaisCryptoPrimitives.sha256Hex("${senderHex}:${msg.timestampSeconds}".toByteArray())
        }
        if (senderHex == router.deliveryDestHex.lowercase()) return

        val existing = contactsDao.getContact(senderHex)
        if (existing?.isBlocked == true) return
        val allowUnknown = identityDao.getSetting("allow_unknown_messages") == "1"
        if (existing == null && !allowUnknown) return

        val caps = LxmfReadReceiptCodec.decodeCapabilitiesMask(msg.fields)
        if (caps > 0 && existing != null && caps != existing.capabilitiesMask) {
            contactsDao.updateCapabilities(senderHex, caps)
        }

        // Telemetry commands & samples
        if (LxmfTelemetryCodec.isTelemeterRequest(msg.fields)) {
            onReplyTelemetry(senderHex)
        }
        val tsMs = (msg.timestampSeconds * 1000.0).toLong().takeIf { it > 0L } ?: System.currentTimeMillis()
        LxmfTelemetryCodec.decodeFullTelemetryFromFields(msg.fields).forEach { entry ->
            val json = encodeTelemetryJson(entry.snapshot)
            contactsDao.insertTelemetrySample("tel_${msgHashHex}_${entry.receivedAtSec}", senderHex, json, tsMs)
        }

        // Ephemeral typing
        LxmfTypingCodec.decodeTypingIndicator(msg.fields)?.let { typing ->
            if (msg.content.isBlank() && msg.fields.keys.all { it == LxmfConstants.FIELD_TYPING_INDICATOR || it == LxmfConstants.FIELD_CLIENT_CAPABILITIES }) {
                val convKey = LxmfGroupCodec.decode(msg.fields)?.groupIdHex ?: senderHex
                val map = typingStates.getOrPut(convKey) { ConcurrentHashMap() }
                if (typing.activity == LxmfTypingCodec.TypingActivity.STOP) {
                    map.remove(senderHex)
                } else {
                    val act = if (typing.activity == LxmfTypingCodec.TypingActivity.VOICE) SharedTypingActivity.VOICE else SharedTypingActivity.TEXT
                    map[senderHex] = act to (System.currentTimeMillis() + typing.ttlMs)
                }
                onDataChanged?.invoke()
                return
            }
        }

        // Read receipts
        LxmfReadReceiptCodec.decodeReadReceipt(msg.fields)?.let { receipt ->
            val rAt = receipt.readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            receipt.targetMessageHashes.forEach { h -> messagesDao.markPeerReadByHashOrWire(h, rAt) }
            if (msg.content.isBlank() && LxmfAttachmentsCodec.decodeFields(msg.fields).let { it.image == null && it.audio == null && it.files.isEmpty() }) {
                onDataChanged?.invoke()
                return
            }
        }

        // Reactions
        val groupEnv = LxmfGroupCodec.decode(msg.fields)
        val convId = groupEnv?.groupIdHex ?: senderHex
        val isGroup = groupEnv != null
        fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec.decodeReaction(msg.fields)?.let { rxn ->
            messagesDao.toggleReaction(rxn.targetHashHex, convId, senderHex, rxn.emoji, rxn.isRemoval)
            onDataChanged?.invoke()
            return
        }

        if (existing == null) {
            contactsDao.upsertContact(senderHex, senderHex.take(8), trustState = "REQUEST_PENDING")
        }

        // Group signaling
        if (groupEnv != null) {
            handleGroupEnvelope(groupEnv, senderHex)
            if (groupEnv.action != LxmfGroupCodec.GroupAction.MESSAGE) {
                onDataChanged?.invoke()
                return
            }
        }

        typingStates[convId]?.remove(senderHex)

        val reply = fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec.decodeReply(msg.fields)
        val atts = LxmfAttachmentsCodec.decodeFields(msg.fields)
        val telPin = LxmfTelemetryCodec.decodeFullTelemetryFromFields(msg.fields).firstOrNull()?.snapshot?.takeIf {
            LxmfTelemetryCodec.isExplicitLocationPin(msg.fields)
        }
        val card = fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec.decode(msg.fields, msg.content)

        val (kind, body, attPath, attMime, attName, attSize, metaJson) = when {
            atts.image != null -> {
                val p = vault.saveAttachmentBytes(atts.image!!.bytes)
                val name = "image.${atts.image!!.formatExt}"
                SevenTuple(SharedMessageKind.IMAGE, msg.content, p, LxmfAttachmentsCodec.normalizeImageMime(atts.image!!.formatExt), name, atts.image!!.bytes.size.toLong(), "")
            }
            atts.audio != null -> {
                val p = vault.saveAttachmentBytes(atts.audio!!.bytes)
                SevenTuple(SharedMessageKind.AUDIO, msg.content, p, "audio/ogg", "voice.ogg", atts.audio!!.bytes.size.toLong(), "")
            }
            atts.files.isNotEmpty() -> {
                val f = atts.files.first()
                val k = when {
                    LxmfAttachmentsCodec.isVideoFileName(f.fileName) -> SharedMessageKind.VIDEO
                    LxmfAttachmentsCodec.isImageFileName(f.fileName) -> SharedMessageKind.IMAGE
                    else -> SharedMessageKind.FILE
                }
                val p = vault.saveAttachmentBytes(f.bytes)
                SevenTuple(k, msg.content, p, LxmfAttachmentsCodec.guessMimeForFileName(f.fileName), sanitizeLocalFileName(f.fileName), f.bytes.size.toLong(), "")
            }
            telPin != null -> SevenTuple(SharedMessageKind.LOCATION, msg.content, "", "", "", 0L, encodeTelemetryJson(telPin))
            card != null -> SevenTuple(SharedMessageKind.CONTACT_CARD, "${card.displayName}\n${card.destHashHex}", "", "", "", 0L, """{"destHash":"${card.destHashHex}","displayName":"${card.displayName.replace("\"", "")}","publicKeyHex":"${card.publicKeyHex.orEmpty()}"}""")
            else -> SevenTuple(SharedMessageKind.TEXT, msg.content, "", "", "", 0L, "")
        }

        val saved = SharedMessage(
            messageHash = msgHashHex,
            conversationId = convId,
            isGroup = isGroup,
            senderDestHash = senderHex,
            outgoing = false,
            body = body,
            kind = kind,
            deliveryState = SharedDeliveryState.DELIVERED,
            attachmentPath = attPath,
            attachmentMime = attMime,
            attachmentName = attName,
            attachmentSizeBytes = attSize,
            metadataJson = metaJson,
            replyToHash = reply?.replyToHashHex.orEmpty(),
            replyQuote = reply?.replyQuote.orEmpty(),
            timestampMs = tsMs,
        )
        messagesDao.upsertMessage(saved, readAtMs = 0L)
        onInboundMessageSeqIncrement?.invoke()
        if (existing?.isTrusted == true || isGroup) {
            platform.notifyMessage(existing?.displayName ?: groupEnv?.groupName ?: senderHex.take(8), body.ifBlank { attName.ifBlank { kind.name } })
        }
        onDataChanged?.invoke()
    }

    private fun handleGroupEnvelope(env: LxmfGroupCodec.GroupEnvelope, senderHex: String) {
        when (env.action) {
            LxmfGroupCodec.GroupAction.INVITE -> {
                val trusted = contactsDao.getContact(senderHex)?.isTrusted == true
                contactsDao.upsertGroup(env.groupIdHex, env.groupName.ifBlank { "Group" }, if (trusted) "ACTIVE" else "PENDING_INVITE", senderHex)
                env.members.forEach { m -> contactsDao.addGroupMember(env.groupIdHex, m.destHashHex, m.displayName, m.publicKeyHex.orEmpty()) }
            }
            LxmfGroupCodec.GroupAction.RENAME -> {
                if (env.groupName.isNotBlank()) contactsDao.upsertGroup(env.groupIdHex, env.groupName, "ACTIVE")
            }
            LxmfGroupCodec.GroupAction.MEMBER_ADD -> {
                env.members.forEach { m -> contactsDao.addGroupMember(env.groupIdHex, m.destHashHex, m.displayName, m.publicKeyHex.orEmpty()) }
            }
            else -> Unit
        }
    }

    fun getTypingSummary(convId: String, senderResolver: (String) -> String): SharedTypingSummary? {
        val now = System.currentTimeMillis()
        val m = typingStates[convId.lowercase()] ?: return null
        m.entries.removeIf { it.value.second < now }
        if (m.isEmpty()) return null
        val names = m.keys.map { senderResolver(it) }
        val act = if (m.values.any { it.first == SharedTypingActivity.VOICE }) SharedTypingActivity.VOICE else SharedTypingActivity.TEXT
        return SharedTypingSummary(act, names)
    }

    private fun encodeTelemetryJson(t: TelemetrySnapshot): String {
        val sb = StringBuilder("{")
        sb.append("\"ts\":").append(t.fixTimestampSec)
        t.location?.let { l ->
            sb.append(",\"lat\":").append(l.latitude).append(",\"lon\":").append(l.longitude)
                .append(",\"alt\":").append(l.altitudeM).append(",\"spd\":").append(l.speedMps)
                .append(",\"brg\":").append(l.bearingDeg).append(",\"acc\":").append(l.accuracyM)
        }
        t.batteryPercent?.let { b ->
            sb.append(",\"batt\":").append(b).append(",\"chg\":").append(t.batteryCharging == true)
        }
        t.batteryTempC?.let { sb.append(",\"temp\":").append(it) }
        sb.append("}")
        return sb.toString()
    }

    private data class SevenTuple(
        val kind: SharedMessageKind, val body: String, val path: String,
        val mime: String, val name: String, val size: Long, val meta: String,
    )
}
