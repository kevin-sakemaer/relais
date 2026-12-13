package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.JvmAutoInterface
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.isDelivered
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class DesktopNodeEngine(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val messagesDao: DesktopMessagesDao,
    private val vault: DesktopVault,
    private val audio: DesktopAudioPipeline,
    val inboundHandler: DesktopInboundHandler,
    private val enableNetworkSockets: Boolean = true,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startMutex = Mutex()
    private val activeInterfaces = ArrayList<RnsInterface>()

    @Volatile var transport: RnsTransport? = null; private set
    @Volatile var router: LxmfRouter? = null; private set
    @Volatile var callEngine: LxstCallEngine? = null; private set
    @Volatile var localIdentity: RnsIdentity? = null; private set
    @Volatile var isSyncingPropagation: Boolean = false; private set
    @Volatile var lastSyncSummary: String = ""; private set

    private var tickerJob: Job? = null
    private var announceJob: Job? = null
    private var inboundJob: Job? = null

    var onStateUpdated: (() -> Unit)? = null

    suspend fun startIfReady() = startMutex.withLock {
        if (transport != null && router != null) return@withLock
        val row = identityDao.getLocalIdentityRow()
        if (row == null || !row.onboardingDone) return@withLock
        val id = identityDao.resolveOrCreateIdentity(row.displayName, true)
        localIdentity = id

        val t = RnsTransport(
            scope = scope,
            stampConfig = RnsStampConfig.RETICULUM_1_6_2,
            localTransportIdHash = id.identityHash,
        )
        val r = LxmfRouter(t, id, row.displayName).apply {
            val savedPn = identityDao.getSetting("selected_propagation_node").orEmpty()
            if (savedPn.length == 32) propagationNodeDestHash = RelaisCryptoPrimitives.hexToBytes(savedPn)
            start()
        }
        val c = LxstCallEngine(t, id) { callerIdHex ->
            if (identityDao.getSetting("allow_unknown_calls") == "1") true
            else {
                val d = contactsDao.findDestByIdentity(callerIdHex)
                d != null && contactsDao.getContact(d)?.isTrusted == true
            }
        }.apply {
            defaultProfile = LxstCallProfile.fromId(identityDao.getSetting("default_call_profile")?.toIntOrNull() ?: LxstCallProfile.DEFAULT.id) ?: LxstCallProfile.DEFAULT
            onAudioFrameReceived = { cid, bytes -> audio.onRemoteAudioFrame(cid, bytes) }
            onAudioProfileChanged = { prof -> audio.switchProfile(prof) }
            onTransmitGateChanged = { allow -> audio.setTransmitAllowed(allow) }
            onCallCompleted = { done ->
                audio.stopCallAudio()
                val dest = contactsDao.findDestByIdentity(done.peerIdentityHex).orEmpty()
                val contactName = dest.takeIf { it.isNotBlank() }?.let { contactsDao.getContact(it)?.displayName }
                val lbl = CallHistoryRecordPolicy.resolveDisplayLabel(contactName, dest, done.peerIdentityHex)
                val durSec = CallHistoryRecordPolicy.resolveDurationSec(done.answered, done.answeredAtMs, done.endedAtMs)
                val dir = CallHistoryRecordPolicy.resolveDirection(done.incoming, done.answered)
                val isRead = CallHistoryRecordPolicy.isInitiallyRead(dir)
                identityDao.insertCall(dest, done.peerIdentityHex, lbl, dir, done.startedAtMs, durSec, done.reason, isRead)
                onStateUpdated?.invoke()
            }
        }
        t.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = c.telephonyDestHash,
                identity = id,
                onData = {},
                onLinkRequest = { pkt, ifaceId ->
                    RnsLink.acceptInbound(t, pkt, id, ifaceId) { link -> c.attachIncomingLink(link) }
                },
            ),
        )

        transport = t; router = r; callEngine = c
        reloadInterfacesLocked()
        seedKnownContactsIntoPathTable(t)

        announceJob?.cancel()
        announceJob = scope.launch {
            t.announces.collect { evt ->
                val (aspect, _) = inboundHandler.handleAnnounce(evt)
                if (aspect == "lxmf.propagation" && r.propagationNodeDestHash == null) {
                    r.propagationNodeDestHash = evt.announce.destinationHash
                    identityDao.putSetting("selected_propagation_node", evt.announce.destHashHex)
                }
                flushOutboundQueue()
                onStateUpdated?.invoke()
            }
        }
        inboundJob?.cancel()
        inboundJob = scope.launch {
            r.inboundMessages.collect { msg ->
                inboundHandler.handleInboundLxmf(msg, r) { senderHex ->
                    scope.launch {
                        val destBytes = RelaisCryptoPrimitives.hexToBytes(senderHex)
                        r.sendMessage(destBytes, content = "", fields = mapOf(LxmfConstants.FIELD_TELEMETRY to ByteArray(0)))
                    }
                }
            }
        }
        tickerJob?.cancel()
        tickerJob = scope.launch {
            r.announce(); c.announceTelephony()
            while (isActive) {
                delay(15_000L)
                flushOutboundQueue()
                onStateUpdated?.invoke()
            }
        }
        onStateUpdated?.invoke()
    }

    suspend fun reloadInterfaces() = startMutex.withLock { reloadInterfacesLocked() }

    private suspend fun reloadInterfacesLocked() {
        val t = transport ?: return
        activeInterfaces.forEach { runCatching { t.unregisterInterface(it.id); it.stop() } }
        activeInterfaces.clear()
        if (!enableNetworkSockets) return
        for (cfg in identityDao.getInterfaces().filter { it.enabled }) {
            val iface: RnsInterface = if (cfg.type == "AUTO_LAN") {
                JvmAutoInterface(id = cfg.id, name = cfg.name, groupId = cfg.groupId, scope = scope)
            } else {
                TcpClientInterface(
                    id = cfg.id, name = cfg.name, host = cfg.host, port = cfg.port,
                    ifacNetName = cfg.ifacNetName, ifacPassphrase = cfg.ifacPassphrase, scope = scope,
                    onConnected = { scope.launch { delay(400); router?.announce(it); callEngine?.announceTelephony(it) } },
                )
            }
            t.registerInterface(iface)
            activeInterfaces.add(iface)
            scope.launch { iface.start() }
        }
    }

    private fun seedKnownContactsIntoPathTable(t: RnsTransport) {
        contactsDao.listContactsByTrust("TRUSTED").forEach { c ->
            if (c.publicKeyHex.length == 128 && c.destHash.length == 32) {
                runCatching {
                    val pk = RelaisCryptoPrimitives.hexToBytes(c.publicKeyHex)
                    t.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(c.destHash), RnsIdentity.fromPublicKey(pk))
                }
            }
        }
    }

    suspend fun announceNow() {
        router?.announce(); callEngine?.announceTelephony()
    }

    suspend fun syncPropagationNow() {
        val r = router ?: return
        val pn = r.propagationNodeDestHash ?: return
        if (isSyncingPropagation) return
        isSyncingPropagation = true
        onStateUpdated?.invoke()
        runCatching {
            val res = PropagationSyncClient(r).syncMessages(pn)
            lastSyncSummary = if (res.success) "Synced ${res.fetchedCount} msgs" else (res.error ?: "Sync failed")
        }.onFailure { lastSyncSummary = it.message ?: "Sync error" }
        isSyncingPropagation = false
        onStateUpdated?.invoke()
    }

    suspend fun sendTextOrMedia(
        convId: String,
        isGroup: Boolean,
        body: String,
        kind: SharedMessageKind = SharedMessageKind.TEXT,
        plainBytes: ByteArray? = null,
        attName: String = "",
        attMime: String = "",
        mediaDurationMs: Long = 0L,
        replyTo: SharedMessage? = null,
    ) {
        val r = router ?: return
        val vaultPath = if (plainBytes != null) vault.saveAttachmentBytes(plainBytes) else ""
        val msgHash = RelaisCryptoPrimitives.sha256Hex("${r.deliveryDestHex}:$convId:${System.nanoTime()}".toByteArray())
        val isSelf = convId == fr.sakemaer.relais.shared.core.SharedConstants.SELF_NOTE_ID
        val localMsg = SharedMessage(
            messageHash = msgHash,
            conversationId = convId,
            isGroup = isGroup,
            senderDestHash = r.deliveryDestHex.lowercase(),
            outgoing = true,
            body = body,
            kind = kind,
            deliveryState = if (isSelf) SharedDeliveryState.DELIVERED else SharedDeliveryState.SENDING,
            attachmentPath = vaultPath,
            attachmentMime = attMime,
            attachmentName = attName,
            attachmentSizeBytes = plainBytes?.size?.toLong() ?: 0L,
            mediaDurationMs = mediaDurationMs,
            replyToHash = replyTo?.messageHash.orEmpty(),
            replyQuote = replyTo?.body?.take(120).orEmpty(),
            timestampMs = System.currentTimeMillis(),
            deliveredAtMs = if (isSelf) System.currentTimeMillis() else 0L,
            peerReadAtMs = if (isSelf) System.currentTimeMillis() else 0L,
        )
        messagesDao.upsertMessage(localMsg)
        onStateUpdated?.invoke()
        if (isSelf) return

        val fields = LinkedHashMap<Int, Any?>()
        fields[LxmfConstants.FIELD_CLIENT_CAPABILITIES] = LxmfConstants.CAP_DEFAULT_MASK
        if (replyTo != null) fields.putAll(LxmfInteractionCodec.encodeReplyFields(replyTo.messageHash, replyTo.body))
        if (plainBytes != null) {
            when (kind) {
                SharedMessageKind.IMAGE -> fields.putAll(LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(attName.substringAfterLast('.', "jpg"), plainBytes)))
                SharedMessageKind.AUDIO -> fields.putAll(LxmfAttachmentsCodec.encodeFields(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, plainBytes)))
                else -> fields.putAll(LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(attName.ifBlank { "file.bin" }, plainBytes))))
            }
        }
        val targets = if (isGroup) {
            val g = contactsDao.getGroup(convId)
            val members = contactsDao.listGroupMembers(convId).map {
                LxmfGroupCodec.GroupMemberDescriptor(it.memberDestHash, it.displayName, it.publicKeyHex.takeIf { p -> p.length == 128 })
            }
            fields.putAll(LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(convId, LxmfGroupCodec.GroupAction.MESSAGE, g?.name.orEmpty(), members, r.deliveryDestHex)))
            members.map { it.destHashHex }.filter { !it.equals(r.deliveryDestHex, ignoreCase = true) }
        } else listOf(convId)

        var anyDelivered = false
        for (target in targets) {
            val res = r.sendMessage(
                destinationHash16 = RelaisCryptoPrimitives.hexToBytes(target),
                content = body,
                fields = fields,
                preferDirectLink = plainBytes != null,
                onMessageHashComputed = { wire -> messagesDao.linkWireHash(wire, msgHash, target) },
            )
            if (res.outcome.isDelivered()) anyDelivered = true
            else messagesDao.enqueueOutbound(UUID.randomUUID().toString(), msgHash, target, if (isGroup) convId else "")
        }
        if (anyDelivered) messagesDao.updateDeliveryState(msgHash, SharedDeliveryState.DELIVERED, System.currentTimeMillis())
        onStateUpdated?.invoke()
    }

    suspend fun flushOutboundQueue() {
        val r = router ?: return
        for (entry in messagesDao.listDueQueueEntries()) {
            val m = messagesDao.getMessage(entry.messageHash)
            if (m == null) { messagesDao.removeQueueEntry(entry.queueId); continue }
            val bytes = if (m.attachmentPath.isNotBlank()) vault.readAttachmentBytes(m.attachmentPath) else null
            val fields = LinkedHashMap<Int, Any?>()
            fields[LxmfConstants.FIELD_CLIENT_CAPABILITIES] = LxmfConstants.CAP_DEFAULT_MASK
            if (bytes != null) {
                when (m.kind) {
                    SharedMessageKind.IMAGE -> fields.putAll(LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(m.attachmentName.substringAfterLast('.', "jpg"), bytes)))
                    SharedMessageKind.AUDIO -> fields.putAll(LxmfAttachmentsCodec.encodeFields(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, bytes)))
                    else -> fields.putAll(LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(m.attachmentName, bytes))))
                }
            }
            val res = r.sendMessage(RelaisCryptoPrimitives.hexToBytes(entry.targetDestHash), content = m.body, fields = fields)
            if (res.outcome.isDelivered()) {
                messagesDao.removeQueueEntry(entry.queueId)
                messagesDao.updateDeliveryState(m.messageHash, SharedDeliveryState.DELIVERED, System.currentTimeMillis())
            } else messagesDao.bumpQueueRetry(entry.queueId, entry.attempts)
        }
    }

    fun sendTyping(convId: String, active: Boolean) {
        if (identityDao.getSetting("typing_indicators_enabled") == "0") return
        val r = router ?: return
        val c = contactsDao.getContact(convId) ?: return
        scope.launch {
            val act = if (active) LxmfTypingCodec.TypingActivity.TEXT else LxmfTypingCodec.TypingActivity.STOP
            r.sendMessage(RelaisCryptoPrimitives.hexToBytes(c.destHash), fields = LxmfTypingCodec.encodeTypingFields(act), allowPropagatedFallback = false)
        }
    }

    fun sendReadReceipts(convId: String, hashes: List<String>) {
        val r = router ?: return
        if (hashes.isEmpty() || convId == fr.sakemaer.relais.shared.core.SharedConstants.SELF_NOTE_ID) return
        scope.launch {
            r.sendMessage(RelaisCryptoPrimitives.hexToBytes(convId), fields = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, System.currentTimeMillis()))
        }
    }

    fun startCall(destHash: String) {
        val eng = callEngine ?: return
        val t = transport ?: return
        val contact = contactsDao.getContact(destHash) ?: return
        val idHex = contact.identityHash.takeIf { it.length == 32 } ?: return
        val idBytes = RelaisCryptoPrimitives.hexToBytes(idHex)
        val destBytes = RnsDestination.destinationHash(RnsDestination.nameHash("lxst", "telephony"), idBytes)
        if (!eng.prepareOutboundCall(idHex)) return
        audio.startCallAudio(eng.snapshot.value.activeProfile) { cid, bytes -> scope.launch { eng.sendAudioFrame(cid, bytes) } }
        scope.launch { eng.startOutboundCall(destBytes, t.pathTable.recallIdentity(RelaisCryptoPrimitives.hexToBytes(destHash))) }
        onStateUpdated?.invoke()
    }

    fun answerCall() {
        val eng = callEngine ?: return
        audio.startCallAudio(eng.snapshot.value.activeProfile) { cid, bytes -> scope.launch { eng.sendAudioFrame(cid, bytes) } }
        scope.launch { eng.answerIncomingCall() }
    }

    fun hangupCall() { audio.stopCallAudio(); scope.launch { callEngine?.hangup() } }
    fun togglePttMode() { val e = callEngine ?: return; val next = if (e.snapshot.value.activeMode == LxstCallMode.HALF_DUPLEX) LxstCallMode.FULL_DUPLEX else LxstCallMode.HALF_DUPLEX; scope.launch { e.switchMode(next) } }
    fun setPttTalking(talking: Boolean) { callEngine?.setPttTalking(talking) }
    fun selectCallProfile(profile: LxstCallProfile) { scope.launch { callEngine?.switchProfile(profile) } }

    suspend fun fetchNomadPage(nodeHash: String, path: String): String {
        val t = transport ?: return "Node offline"
        val res = NomadNetClient(t).fetchPage(nodeHash, path)
        return if (res.ok) res.markup else "Error: ${res.error}"
    }

    fun onlineInterfaceSummaries(): List<SharedInterfaceConfig> {
        val byId = activeInterfaces.associateBy { it.id }
        return identityDao.getInterfaces().map { cfg ->
            val live = byId[cfg.id]
            cfg.copy(isOnline = live?.isOnline == true, rxBytes = live?.rxBytes ?: 0L, txBytes = live?.txBytes ?: 0L)
        }
    }

    fun shutdown() {
        tickerJob?.cancel(); announceJob?.cancel(); inboundJob?.cancel()
        audio.stopCallAudio(); audio.stopVoiceNotePlayback()
        val toStop = activeInterfaces.toList()
        activeInterfaces.clear()
        kotlinx.coroutines.runBlocking { toStop.forEach { runCatching { it.stop() } } }
        router?.stop(); transport?.shutdown()
    }
}
