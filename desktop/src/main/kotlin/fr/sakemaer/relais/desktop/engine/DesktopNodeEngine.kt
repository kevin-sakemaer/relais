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
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    private val outbound = DesktopOutboundDispatcher(identityDao, contactsDao, messagesDao, vault)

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
                val (aspect, _) = inboundHandler.handleAnnounce(evt, t)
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
        val t = transport ?: return
        outbound.sendTextOrMedia(
            router = r,
            transport = t,
            convId = convId,
            isGroup = isGroup,
            body = body,
            kind = kind,
            plainBytes = plainBytes,
            attName = attName,
            attMime = attMime,
            mediaDurationMs = mediaDurationMs,
            replyTo = replyTo,
            onStateUpdated = onStateUpdated,
        )
    }

    suspend fun flushOutboundQueue() {
        val r = router ?: return
        val t = transport ?: return
        outbound.flushOutboundQueue(r, t, onStateUpdated)
    }

    fun sendTyping(convId: String, active: Boolean) {
        val r = router ?: return
        val t = transport ?: return
        outbound.sendTyping(scope, r, t, convId, active)
    }

    fun sendReadReceipts(convId: String, hashes: List<String>) {
        val r = router ?: return
        val t = transport ?: return
        outbound.sendReadReceipts(scope, r, t, convId, hashes)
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
