package fr.sakemaer.relais.service

import android.util.Log
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.PendingOutboundRow
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactCardSenderPort
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.features.messaging.domain.PeerRouteLookupPolicy
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class RelaisOutboundGateway(
    private val identityDao: IdentityAndSettingsDao,
    private val contactsDao: ContactsAndGroupsDao,
    private val messagesDao: MessagesAndQueueDao,
    private val dispatcher: RelaisOutboundDispatcher,
    private val engineCoordinator: RelaisNodeEngineCoordinator,
) : ContactCardSenderPort {

    private data class PathLookupAttempt(val timestampMs: Long, val onlineInterfaceIds: Set<String>)

    private val scope: CoroutineScope get() = engineCoordinator.serviceScope
    private val lastPathLookups = ConcurrentHashMap<String, PathLookupAttempt>()
    private val peerLinkProbeHelper = RelaisPeerLinkProbeHelper()

    fun sendTextMessage(
        conversationId: String,
        isGroup: Boolean,
        body: String,
        replyToHash: String = "",
        replyQuote: String = "",
    ) {
        val cleanBody = body.trim()
        if (cleanBody.isEmpty()) return
        RelaisTypingDispatcher.resetLocalThrottle(conversationId)
        val row = createLocalMessage(
            conversationId = conversationId,
            isGroup = isGroup,
            body = cleanBody,
            kind = MessageKind.TEXT,
            replyToHash = replyToHash,
            replyQuote = replyQuote,
        )
        dispatchAsync(row)
    }

    fun sendMediaMessage(
        conversationId: String,
        isGroup: Boolean,
        kind: MessageKind,
        attachmentPath: String,
        attachmentMime: String,
        attachmentName: String,
        attachmentSizeBytes: Long,
        mediaDurationMs: Long = 0L,
        caption: String = "",
        metadataJson: String = "",
        replyToHash: String = "",
        replyQuote: String = "",
    ) {
        RelaisTypingDispatcher.resetLocalThrottle(conversationId)
        val row = createLocalMessage(conversationId, isGroup, caption.trim(), kind, attachmentPath, attachmentMime, attachmentName, attachmentSizeBytes, mediaDurationMs, metadataJson, replyToHash, replyQuote)
        dispatchAsync(row)
    }

    internal fun sendForwardedMessage(conversationId: String, isGroup: Boolean, kind: MessageKind, body: String, attachmentPath: String, attachmentMime: String, attachmentName: String, attachmentSizeBytes: Long, mediaDurationMs: Long, metadataJson: String) =
        dispatchAsync(createLocalMessage(conversationId, isGroup, body, kind, attachmentPath, attachmentMime, attachmentName, attachmentSizeBytes, mediaDurationMs, metadataJson))

    fun sendLocationPin(
        conversationId: String,
        isGroup: Boolean,
        tel: LxmfTelemetryCodec.LocationTelemetry,
        label: String = "",
    ) {
        val battJson = tel.batteryPercent?.let { ""","batt":$it""" }.orEmpty() +
            tel.batteryCharging?.let { ""","chg":$it""" }.orEmpty()
        val meta = """{"lat":${tel.latitude},"lon":${tel.longitude},"alt":${tel.altitudeM},"acc":${tel.accuracyM},"ts":${tel.fixTimestampSec},"live":false$battJson}"""
        val row = createLocalMessage(
            conversationId = conversationId,
            isGroup = isGroup,
            body = label.trim(),
            kind = MessageKind.LOCATION,
            metadataJson = meta,
        )
        dispatchAsync(row)
    }

    fun toggleReaction(
        conversationId: String,
        isGroup: Boolean,
        targetHashHex: String,
        emoji: String,
        currentlyMine: Boolean,
    ) {
        val myDest = identityDao.getLocalIdentityRow()?.lxmfDestHash.orEmpty()
        if (myDest.isBlank()) return
        val resolvedTarget = messagesDao.resolveLocalMessageHash(targetHashHex)
        val targetMsg = messagesDao.getMessage(resolvedTarget)
        if (targetMsg != null && !MessageReactionPolicy.canToggleReactionPill(targetMsg.outgoing, currentlyMine)) {
            return
        }
        if (currentlyMine) {
            messagesDao.deleteReaction(targetHashHex, myDest, emoji)
        } else {
            messagesDao.upsertReaction(targetHashHex, conversationId, myDest, emoji, System.currentTimeMillis())
        }
        if (SelfNoteConversation.isSelfNote(conversationId)) return
        val r = engineCoordinator.lxmfRouter ?: return
        val t = engineCoordinator.transport ?: return
        scope.launch(Dispatchers.IO) {
            dispatcher.sendReaction(r, t, conversationId, isGroup, targetHashHex, emoji, remove = currentlyMine)
        }
    }

    override suspend fun sendContactCard(
        recipientDestHash: String,
        card: LxmfContactCardCodec.ContactCardPayload,
    ): Boolean {
        val meta = """{"dest":"${card.destHashHex}","name":"${card.displayName.replace("\"", "\\\"")}","pk":"${card.publicKeyHex.orEmpty()}","note":"${card.introNote.replace("\"", "\\\"")}"}"""
        if (SelfNoteConversation.isSelfNote(recipientDestHash)) {
            createLocalMessage(
                conversationId = recipientDestHash,
                isGroup = false,
                body = LxmfContactCardCodec.buildFallbackBody(card),
                kind = MessageKind.CONTACT_CARD,
                metadataJson = meta,
            )
            return true
        }
        val myDest = identityDao.getLocalIdentityRow()?.lxmfDestHash.orEmpty()
        val r = engineCoordinator.lxmfRouter
        val t = engineCoordinator.transport
        if (r == null || t == null) {
            val row = createLocalMessage(
                conversationId = recipientDestHash,
                isGroup = false,
                body = LxmfContactCardCodec.buildFallbackBody(card),
                kind = MessageKind.CONTACT_CARD,
                metadataJson = meta,
            )
            queueFallback(row)
            return true
        }
        return dispatcher.sendContactCardDirect(r, t, recipientDestHash, card, myDest)
    }

    fun sendGroupControl(envelope: LxmfGroupCodec.GroupEnvelope, targetDests: List<String>) {
        val r = engineCoordinator.lxmfRouter ?: return
        val t = engineCoordinator.transport ?: return
        scope.launch(Dispatchers.IO) {
            dispatcher.sendGroupControlEnvelope(r, t, envelope, targetDests)
        }
    }

    fun sendReadReceipt(conversationId: String, messageHashes: List<String>, readAtMs: Long) {
        if (SelfNoteConversation.isSelfNote(conversationId)) return
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(conversationId) ?: return
        val contact = contactsDao.getContact(cleanPeer) ?: return
        if (!contact.supportsReadReceipts) return
        val validHashes = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(messageHashes)
        if (validHashes.isEmpty()) return
        val effectiveReadAt = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val r = engineCoordinator.lxmfRouter
        val t = engineCoordinator.transport
        if (r == null || t == null) {
            val now = System.currentTimeMillis()
            RelaisReadReceiptDispatcher.enqueuePendingReadReceipts(messagesDao, cleanPeer, validHashes, effectiveReadAt, attempts = 0, nextRetryMs = now)
            return
        }
        scope.launch(Dispatchers.IO) {
            dispatcher.sendReadReceipt(r, t, cleanPeer, validHashes, effectiveReadAt)
        }
    }

    fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?) {
        RelaisTypingDispatcher.notifyLocalActivity(
            conversationId = conversationId,
            isGroup = isGroup,
            activity = activity,
            identityDao = identityDao,
            contactsDao = contactsDao,
            dispatcher = dispatcher,
            engineCoordinator = engineCoordinator,
        )
    }

    fun requestPeerRouteIfMissing(destHash: String) {
        val cleanHex = destHash.trim().lowercase()
        if (!PeerRouteLookupPolicy.isValidPeerDestHash(cleanHex)) return
        scope.launch(Dispatchers.IO) {
            val isBlocked = contactsDao.getContact(cleanHex)?.trustState == ContactTrustState.BLOCKED
            val t = engineCoordinator.transport ?: return@launch
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(cleanHex) }.getOrNull() ?: return@launch
            val livePath = t.pathTable.getPath(destBytes)
            if (livePath != null) {
                RelaisRuntimeState.setPeerRoute(
                    cleanHex,
                    RelaisRuntimeState.PeerRouteSnapshot(
                        interfaceType = t.getInterfaceKind(livePath.interfaceId)?.name.orEmpty(),
                        interfaceId = livePath.interfaceId,
                        hops = livePath.hops,
                    ),
                )
                peerLinkProbeHelper.probePeerIfEligible(cleanHex, contactsDao, identityDao, engineCoordinator, timeoutMs = 4_500L)
                return@launch
            }
            val onlineIds = t.getRegisteredInterfaces().asSequence().filter { it.isOnline }.map { it.id }.toSet()
            val now = System.currentTimeMillis()
            var allowed = false
            lastPathLookups.compute(cleanHex) { _, prev ->
                val canRequest = PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                    isGroup = false,
                    destHash = cleanHex,
                    isBlocked = isBlocked,
                    hasLivePath = false,
                    onlineInterfaceIds = onlineIds,
                    nowMs = now,
                    lastAttemptMs = prev?.timestampMs ?: 0L,
                    lastAttemptInterfaceIds = prev?.onlineInterfaceIds.orEmpty(),
                )
                if (canRequest) {
                    allowed = true
                    PathLookupAttempt(now, onlineIds)
                } else {
                    prev
                }
            }
            if (!allowed) return@launch
            Log.i("RelaisRouteLookup", "Requesting path for ${cleanHex.take(8)} across ${onlineIds.size} online interface(s)")
            runCatching { t.requestPath(destBytes) }
            peerLinkProbeHelper.probePeerIfEligible(cleanHex, contactsDao, identityDao, engineCoordinator, timeoutMs = 4_500L)
        }
    }

    suspend fun ensurePeerLinkMetricsBeforeMedia(
        conversationId: String,
        isGroup: Boolean,
        timeoutMs: Long = 2_500L,
    ) = peerLinkProbeHelper.ensureMetricsBeforeMedia(
        conversationId = conversationId,
        isGroup = isGroup,
        contactsDao = contactsDao,
        identityDao = identityDao,
        engineCoordinator = engineCoordinator,
        timeoutMs = timeoutMs,
    )

    fun startOutboundCall(destHashHex: String, label: String, withVideo: Boolean = false): Boolean {
        if (SelfNoteConversation.isSelfNote(destHashHex)) return false
        return engineCoordinator.callCoordinator.startOutboundCall(
            transport = engineCoordinator.transport,
            scope = scope,
            destHashHex = destHashHex,
            label = label,
            withVideo = withVideo,
        )
    }

    fun cancelOutboundUpload(messageHash: String) = dispatcher.cancelOutboundUpload(messageHash)

    fun retryFailedMessage(messageHash: String) {
        val existing = messagesDao.getMessage(messageHash) ?: return
        if (!existing.outgoing || existing.deliveryState != DeliveryState.FAILED) return
        if (SelfNoteConversation.isSelfNote(existing.conversationId)) return
        dispatcher.prepareRetry(messageHash)
        messagesDao.removeQueueItemsForMessage(messageHash)
        messagesDao.updateDeliveryState(messageHash, DeliveryState.SENDING)
        dispatchAsync(existing.copy(deliveryState = DeliveryState.SENDING))
    }

    private fun createLocalMessage(
        conversationId: String,
        isGroup: Boolean,
        body: String,
        kind: MessageKind,
        attachmentPath: String = "",
        attachmentMime: String = "",
        attachmentName: String = "",
        attachmentSizeBytes: Long = 0L,
        mediaDurationMs: Long = 0L,
        metadataJson: String = "",
        replyToHash: String = "",
        replyQuote: String = "",
    ): MessageRow {
        val myDest = identityDao.getLocalIdentityRow()?.lxmfDestHash.orEmpty()
        val now = System.currentTimeMillis()
        val isSelf = !isGroup && SelfNoteConversation.isSelfNote(conversationId)
        val row = MessageRow(
            messageHash = UUID.randomUUID().toString(),
            conversationId = conversationId.trim().lowercase(),
            conversationType = if (isGroup) ConversationType.GROUP else ConversationType.DIRECT,
            senderDestHash = myDest,
            outgoing = true,
            body = body,
            messageKind = kind,
            deliveryState = if (isSelf) DeliveryState.DELIVERED else DeliveryState.SENDING,
            attachmentPath = attachmentPath,
            attachmentMime = attachmentMime,
            attachmentName = attachmentName,
            attachmentSizeBytes = attachmentSizeBytes,
            mediaDurationMs = mediaDurationMs,
            metadataJson = metadataJson,
            replyToHash = replyToHash,
            replyQuote = replyQuote,
            timestampMs = now,
            readAtMs = now,
            deliveredAtMs = if (isSelf) now else 0L,
            peerReadAtMs = SelfNoteConversation.initialPeerReadAtMs(conversationId, isGroup, now),
        )
        messagesDao.upsertMessage(row)
        return row
    }

    private fun dispatchAsync(row: MessageRow) {
        if (SelfNoteConversation.isSelfNote(row.conversationId)) return
        val r = engineCoordinator.lxmfRouter
        val t = engineCoordinator.transport
        if (r == null || t == null) {
            queueFallback(row)
            return
        }
        if (row.attachmentPath.isNotBlank() || row.attachmentSizeBytes > 0L) {
            RelaisRuntimeState.setUploadProgress(row.messageHash, null)
        }
        scope.launch(Dispatchers.IO) {
            dispatcher.sendSingleMessage(
                router = r,
                transport = t,
                msg = row,
                propagationLimitKb = RelaisRuntimeState.snapshot.value.propagationLimitKb,
            )
        }
    }

    private fun queueFallback(row: MessageRow) {
        val targets = if (row.conversationType == ConversationType.GROUP) {
            val myDest = identityDao.getLocalIdentityRow()?.lxmfDestHash.orEmpty()
            contactsDao.listGroupMembers(row.conversationId, activeOnly = true)
                .map { it.memberDestHash.lowercase() }
                .filter { it != myDest }
        } else listOf(row.conversationId.lowercase())

        for (target in targets) {
            messagesDao.enqueueOutbound(
                PendingOutboundRow(
                    queueId = "${row.messageHash}:$target",
                    messageHash = row.messageHash,
                    targetDestHash = target,
                    groupId = if (row.conversationType == ConversationType.GROUP) row.conversationId else "",
                    reason = "NO_PATH",
                    attempts = 0,
                    nextRetryMs = System.currentTimeMillis(),
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
        }
        messagesDao.updateDeliveryState(row.messageHash, DeliveryState.QUEUED_WAITING_ONLINE)
    }
}
