package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.JvmAutoInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfStreamingCodec
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.nomad.NomadNetClient
import fr.sakemaer.relais.reticulum.rns.DestinationStampStore
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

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
    private val interfacesManager = DesktopInterfacesManager(
        identityDao = identityDao,
        onLanPeerDiscovered = { id -> onLanPeerDiscovered(id) },
        onTcpConnected = { id -> onTcpInterfaceConnected(id) },
        onStatusChanged = { onStateUpdated?.invoke() },
    )
    private val propagationSelector = DesktopPropagationSelector(identityDao)
    private val outbound = DesktopOutboundDispatcher(identityDao, contactsDao, messagesDao, vault, propagationSelector)
    private val routeTracker = DesktopRouteTracker()

    @Volatile var transport: RnsTransport? = null; private set
    @Volatile var router: LxmfRouter? = null; private set
    @Volatile var callEngine: LxstCallEngine? = null; private set
    @Volatile var localIdentity: RnsIdentity? = null; private set
    @Volatile var isSyncingPropagation: Boolean = false; private set
    @Volatile var lastSyncSummary: String = ""; private set

    private var tickerJob: Job? = null
    private var announceJob: Job? = null
    private var inboundJob: Job? = null
    private val propSyncMutex = Mutex()
    @Volatile private var lastAnnounceMs: Long = 0L
    @Volatile private var lastPropSyncAttemptMs: Long = 0L
    @Volatile private var lastLanPeerAnnounceMs: Long = 0L

    var onStateUpdated: (() -> Unit)? = null

    private fun createStampStore(): DestinationStampStore = object : DestinationStampStore {
        override fun loadStamp(destHashHex: String): ByteArray? {
            val raw = identityDao.getSetting("rns_dst_stamp_${destHashHex.lowercase()}").orEmpty()
            return if (raw.length == 28) runCatching { RelaisCryptoPrimitives.hexToBytes(raw) }.getOrNull() else null
        }

        override fun saveStamp(destHashHex: String, stamp14: ByteArray, value: Double) {
            identityDao.putSetting("rns_dst_stamp_${destHashHex.lowercase()}", RelaisCryptoPrimitives.toHexLower(stamp14))
        }
    }

    suspend fun startIfReady() = startMutex.withLock {
        if (transport != null && router != null) return@withLock
        val row = identityDao.getLocalIdentityRow()
        if (row == null || !row.onboardingDone) return@withLock
        val id = identityDao.resolveOrCreateIdentity(row.displayName, true)
        localIdentity = id

        val t = RnsTransport(
            scope = scope,
            stampConfig = RnsStampConfig.RETICULUM_1_6_2,
            stampStore = createStampStore(),
            localTransportIdHash = id.identityHash,
        ).apply {
            pathTable.onPathUpdated = { destHex, entry ->
                if (entry != null) { runCatching { identityDao.updateAnnounceRoute(destHex, entry.hops, entry.interfaceId, entry.timestampMs) }; runCatching { onStateUpdated?.invoke() } }
            }
            linkMetrics.onRecorded = { _, _ -> runCatching { onStateUpdated?.invoke() } }
        }
        val r = LxmfRouter(t, id, row.displayName).apply {
            isKnownTransientId = { messagesDao.hasKnownTransientId(it) }
            onTransientIdDelivered = { messagesDao.recordKnownTransientId(it) }
            DesktopStreamingOutboundHelper.configureRouter(this, vault, contactsDao)
            propagationSelector.configureAndSelect(this, t, scope)
            backupPropagationNodesProvider = { propagationSelector.resolveBackupNodes(this, t) }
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
                identityDao.insertCall(dest, done.peerIdentityHex, lbl, dir, done.startedAtMs, durSec, done.reason, isRead, done.hasVideo)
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
                onPathRequest = { ifaceId -> c.handleLocalPathRequest(ifaceId) },
            ),
        )

        transport = t; router = r; callEngine = c
        seedKnownContactsIntoPathTable(t)
        announceJob?.cancel()
        announceJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            t.announces.collect { evt ->
                val (aspect, _) = inboundHandler.handleAnnounce(evt, t)
                if (aspect == "lxmf.propagation") {
                    propagationSelector.onPropagationAnnounce(r, t, scope)
                }
                if (!isActive) return@collect
                flushOutboundQueue(evt.announce.destHashHex)
                if (isActive) onStateUpdated?.invoke()
            }
        }
        inboundJob?.cancel()
        inboundJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            r.inboundMessages.collect { msg ->
                try {
                    inboundHandler.handleInboundLxmf(msg, r) { senderHex ->
                        scope.launch {
                            r.sendMessage(RelaisCryptoPrimitives.hexToBytes(senderHex), content = "", fields = mapOf(LxmfConstants.FIELD_TELEMETRY to ByteArray(0)))
                        }
                    }
                    outbound.flushPendingReadReceiptsIfAny(scope, r, t, msg.sourceHex.lowercase())
                } finally { LxmfStreamingCodec.cleanupSpooledFiles(msg.fields) }
            }
        }
        reloadInterfacesLocked()
        scope.launch {
            runCatching { vault.migrateLegacyAttachments() }
            val backfilled = runCatching {
                fr.sakemaer.relais.desktop.platform.DesktopMediaPreviewExtractor.backfillMissingVideoPreviews(messagesDao, vault)
            }.getOrDefault(0)
            if (backfilled > 0) onStateUpdated?.invoke()
        }
        tickerJob?.cancel()
        tickerJob = scope.launch {
            delay(1_200L)
            val pn = r.propagationNodeDestHash
            if (pn != null && t.pathTable.recallPropagationStampCostExact(pn) == null) {
                runCatching { t.requestPath(pn) }
            }
            while (isActive) {
                if (hasAnyOnlineInterface()) {
                    val now = System.currentTimeMillis()
                    if (NodeMaintenancePolicy.shouldPeriodicReannounce(now, lastAnnounceMs)) {
                        announceNow()
                    }
                    if (!isActive) break
                    flushOutboundQueue()
                    if (!isActive) break
                    if (hasReachableInterfaceForPropagation() && NodeMaintenancePolicy.shouldSyncPropagation(now, lastPropSyncAttemptMs, isForegroundUi = true)) {
                        syncPropagationNow()
                    }
                } else {
                    flushOutboundQueue()
                }
                if (!isActive) break
                onStateUpdated?.invoke()
                delay(10_000L)
            }
        }
        onStateUpdated?.invoke()
    }

    suspend fun reloadInterfaces() = startMutex.withLock { reloadInterfacesLocked() }

    private suspend fun reloadInterfacesLocked() {
        val t = transport ?: return
        interfacesManager.reloadInterfaces(t, scope, enableNetworkSockets)
        onStateUpdated?.invoke()
    }

    private fun hasAnyOnlineInterface(): Boolean =
        transport?.getRegisteredInterfaces()?.any { it.isOnline } == true

    private fun hasReachableInterfaceForPropagation(): Boolean =
        transport?.getRegisteredInterfaces()?.any { it.isOnline && (it !is JvmAutoInterface || it.activePeerCount() > 0) } == true

    private fun onLanPeerDiscovered(ifaceId: String) {
        val r = router ?: return
        val now = System.currentTimeMillis()
        if (now - lastLanPeerAnnounceMs < 5_000L) return
        lastLanPeerAnnounceMs = now
        scope.launch {
            runCatching { r.announce(preferredInterfaceId = ifaceId) }.onFailure { if (it is CancellationException) throw it }
            runCatching { callEngine?.announceTelephony(preferredInterfaceId = ifaceId) }.onFailure { if (it is CancellationException) throw it }
            if (!isActive) return@launch
            flushOutboundQueue()
            if (isActive) onStateUpdated?.invoke()
        }
    }

    private fun onTcpInterfaceConnected(ifaceId: String) {
        onStateUpdated?.invoke()
        val r = router ?: return; val t = transport ?: return
        scope.launch {
            val pn = r.propagationNodeDestHash
            if (pn != null && (!t.pathTable.hasPath(pn) || t.pathTable.recallPropagationStampCostExact(pn) == null)) {
                runCatching { t.requestPath(pn) }
            }
            delay(300L)
            val sent = runCatching { r.announce(preferredInterfaceId = ifaceId) }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
            if (sent) {
                lastAnnounceMs = System.currentTimeMillis()
                runCatching { callEngine?.announceTelephony(preferredInterfaceId = ifaceId) }.onFailure { if (it is CancellationException) throw it }
            }
            if (!isActive) return@launch
            onStateUpdated?.invoke()
            flushOutboundQueue()
            if (!isActive) return@launch
            syncPropagationNow(force = true)
            if (isActive) onStateUpdated?.invoke()
        }
    }

    fun activePropagationHex(): String = propagationSelector.activePropagationHex(router)

    fun setPropagationConfig(mode: String, manualHex: String) {
        lastSyncSummary = ""
        propagationSelector.setModeAndNode(mode, manualHex, router, transport, scope)
        onStateUpdated?.invoke()
        scope.launch { syncPropagationNow(force = true) }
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
        if (!scope.isActive) return
        currentCoroutineContext().ensureActive()
        val r = router ?: return
        identityDao.getLocalIdentityRow()?.displayName?.let { r.setDisplayName(it) }
        val sent = runCatching { r.announce() }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
        if (sent) lastAnnounceMs = System.currentTimeMillis()
        runCatching { callEngine?.announceTelephony() }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun syncPropagationNow(force: Boolean = false) {
        val r = router ?: return; val t = transport ?: return
        if (!hasReachableInterfaceForPropagation()) return
        if (!force && propSyncMutex.isLocked) return
        propSyncMutex.withLock {
            isSyncingPropagation = true
            onStateUpdated?.invoke()
            try {
                lastPropSyncAttemptMs = System.currentTimeMillis()
                val res = propagationSelector.syncWithAutoFailover(r, t, scope) ?: return@withLock
                val activeHex = propagationSelector.activePropagationHex(r)
                lastSyncSummary = if (res.success) "Synced ${res.fetchedCount} msgs" else {
                    val err = res.error ?: "Sync failed"
                    if (activeHex.isNotBlank()) "$err (${activeHex.take(8)}…)" else err
                }
            } finally {
                isSyncingPropagation = false
                if (scope.isActive) onStateUpdated?.invoke()
            }
        }
    }

    internal suspend fun sendPreparedAttachment(
        convId: String,
        isGroup: Boolean,
        att: DesktopMediaSendHelper.PreparedDesktopAttachment,
        caption: String = "",
        replyTo: SharedMessage? = null,
    ) {
        val r = router ?: return; val t = transport ?: return
        outbound.sendPreparedAttachment(r, t, convId, isGroup, att, onStateUpdated, caption, replyTo)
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
        val r = router ?: return; val t = transport ?: return
        outbound.sendTextOrMedia(
            r, t, convId, isGroup, body, kind, plainBytes, attName, attMime, mediaDurationMs, replyTo, onStateUpdated,
        )
    }

    val uploadProgressByMessage: Map<String, Float?> get() = outbound.currentUploadProgress()
    internal suspend fun forwardPrepared(sourceMessageHash: String, targets: List<Pair<String, Boolean>>): Int =
        DesktopMessageForwarder.forwardMessage(messagesDao, vault, outbound, identityDao.getLocalIdentityRow()?.lxmfDestHex.orEmpty(), router, transport, sourceMessageHash, targets, onStateUpdated)
    fun cancelUpload(messageHash: String) = outbound.cancelUpload(messageHash, onStateUpdated)
    fun retryFailedMessage(messageHash: String) { val r = router ?: return; val t = transport ?: return; scope.launch { outbound.retryFailedMessage(r, t, messageHash, onStateUpdated) } }
    suspend fun flushOutboundQueue(targetDestHash: String? = null) { if (!scope.isActive) return; val r = router ?: return; val t = transport ?: return; outbound.flushOutboundQueue(r, t, onStateUpdated, targetDestHash) }
    fun sendTyping(convId: String, active: Boolean) { val r = router ?: return; val t = transport ?: return; outbound.sendTyping(scope, r, t, convId, active) }
    fun sendReadReceipts(convId: String, hashes: List<String>) = outbound.sendReadReceipts(scope, router, transport, convId, hashes)
    fun resolvePeerRoute(destHash: String): PeerRouteInfo? = routeTracker.resolvePeerRoute(destHash, transport, identityDao)
    fun requestPeerRouteIfMissing(destHash: String) =
        routeTracker.requestPeerRouteIfMissing(destHash, transport, contactsDao, identityDao, { localIdentity }, scope)
    suspend fun ensurePeerLinkMetricsBeforeMedia(convId: String, isGroup: Boolean, timeoutMs: Long = 2_500L) =
        routeTracker.ensurePeerLinkMetricsBeforeMedia(convId, isGroup, transport, contactsDao, identityDao, localIdentity, timeoutMs)

    fun startCall(destHash: String) {
        val eng = callEngine ?: return
        val t = transport ?: return
        val contact = contactsDao.getContact(destHash) ?: return
        val idHex = contact.identityHash.takeIf { it.length == 32 } ?: return
        val idBytes = RelaisCryptoPrimitives.hexToBytes(idHex)
        val destBytes = RnsDestination.destinationHash(RnsDestination.nameHash("lxst", "telephony"), idBytes)
        if (!eng.prepareOutboundCall(idHex)) return
        scope.launch { eng.startOutboundCall(destBytes, t.pathTable.recallIdentity(RelaisCryptoPrimitives.hexToBytes(destHash))) }
        onStateUpdated?.invoke()
    }

    fun answerCall() { val eng = callEngine ?: return; scope.launch { eng.answerIncomingCall() } }
    fun hangupCall() { audio.stopCallAudio(); scope.launch { callEngine?.hangup() } }
    fun togglePttMode() { val e = callEngine ?: return; val next = if (e.snapshot.value.activeMode == LxstCallMode.HALF_DUPLEX) LxstCallMode.FULL_DUPLEX else LxstCallMode.HALF_DUPLEX; scope.launch { e.switchMode(next) } }
    fun setPttTalking(talking: Boolean) { callEngine?.setPttTalking(talking) }
    fun selectCallProfile(profile: LxstCallProfile) { scope.launch { callEngine?.switchProfile(profile) } }

    suspend fun fetchNomadPage(nodeHash: String, path: String): String { val t = transport ?: return "Node offline"; val res = NomadNetClient(t).fetchPage(nodeHash, path); return if (res.ok) res.markup else "Error: ${res.error}" }

    fun onlineInterfaceSummaries(): List<SharedInterfaceConfig> = interfacesManager.onlineInterfaceSummaries()

    fun shutdown() {
        onStateUpdated = null
        inboundHandler.onDataChanged = null
        tickerJob?.cancel(); announceJob?.cancel(); inboundJob?.cancel()
        audio.stopCallAudio(); audio.stopVoiceNotePlayback()
        runBlocking { interfacesManager.stopAll(transport) }
        router?.stop(); transport?.shutdown()
        val engineJob = scope.coroutineContext[Job]
        scope.cancel()
        runBlocking { withTimeoutOrNull(1_500L) { engineJob?.join() } }
    }
}
