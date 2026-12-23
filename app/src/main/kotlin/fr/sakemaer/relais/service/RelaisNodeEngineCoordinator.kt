package fr.sakemaer.relais.service

import android.app.Service
import android.content.Context
import android.util.Log
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfStreamingCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.R
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationPrefsAndMediaDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.features.advanced.domain.classifyAnnounceAspect
import fr.sakemaer.relais.features.calls.data.RelaisCallCoordinator
import fr.sakemaer.relais.features.location.data.LiveLocationCoordinator
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.policy.NotificationVisibilityPolicy
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RelaisNodeEngineCoordinator(
    private val appContext: Context,
    private val identityDao: IdentityAndSettingsDao,
    private val contactsDao: ContactsAndGroupsDao,
    private val networkDao: NetworkAndCallsDao,
    private val driversManager: RelaisDriversManager,
    private val outboundDispatcher: RelaisOutboundDispatcher,
    private val processInboundLxmf: ProcessInboundLxmfUseCase,
    val callCoordinator: RelaisCallCoordinator,
    val liveLocationCoordinator: LiveLocationCoordinator,
    private val notificationPresenter: RelaisNotificationPresenter,
    private val foregroundTracker: RelaisAppForegroundTracker,
    private val prefsDao: ConversationPrefsAndMediaDao,
) {
    private val uncaughtHandler = CoroutineExceptionHandler { _, t ->
        Log.e(TAG, "Uncaught node coroutine error", t)
    }
    val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + uncaughtHandler)
    private val lifecycleMutex = Mutex()
    private val propSyncMutex = Mutex()
    private val propagationSelector = RelaisPropagationNodeSelector(identityDao, networkDao)

    @Volatile var transport: RnsTransport? = null; private set
    @Volatile var lxmfRouter: LxmfRouter? = null; private set
    @Volatile var localIdentity: RnsIdentity? = null; private set
    val isForegroundUi: Boolean get() = foregroundTracker.isAppInForeground
    @Volatile private var micActiveForCall: Boolean = false; @Volatile private var cameraActiveForCall: Boolean = false
    @Volatile private var locationActiveForLive: Boolean = false
    @Volatile private var lastNotifiedReady: Boolean? = null
    @Volatile private var lastAnnounceMs: Long = 0L
    @Volatile private var lastLanPeerAnnounceMs: Long = 0L
    @Volatile private var lastPropSyncAttemptMs: Long = 0L
    @Volatile private var lastReconnectRefreshMs: Long = 0L

    init {
        foregroundTracker.addListener { inForeground ->
            callCoordinator.onAppForegroundChanged(inForeground)
            if (inForeground) onAppEnteredForeground()
        }
    }

    private var nodeJob: Job? = null
    private var nodeScope: CoroutineScope? = null
    private var inboundJob: Job? = null
    private var announceJob: Job? = null
    private var tickerJob: Job? = null
    private var serviceRef: Service? = null

    fun isRunning(): Boolean = transport != null && lxmfRouter != null

    fun activeScope(): CoroutineScope = nodeScope ?: serviceScope

    suspend fun ensureStarted(service: Service) = lifecycleMutex.withLock {
        serviceRef = service
        if (transport != null && lxmfRouter != null) {
            refreshForegroundNotification()
            return@withLock
        }
        val row = identityDao.getLocalIdentityRow()
        if (row == null || !row.onboardingDone) return@withLock
        val id = identityDao.resolveOrCreateIdentity(row.displayName) ?: return@withLock

        val job = SupervisorJob(serviceScope.coroutineContext[Job])
        val nScope = CoroutineScope(serviceScope.coroutineContext + job)
        nodeJob = job
        nodeScope = nScope

        val t = RnsTransport(
            scope = nScope,
            stampConfig = RnsStampConfig.RETICULUM_1_6_2,
            stampStore = propagationSelector.createStampStore(),
            localTransportIdHash = id.identityHash,
        ).apply {
            onLog = { msg -> Log.i("RelaisRns", msg) }
            linkMetrics.onRecorded = { hex, metric -> RelaisRuntimeState.setPeerLinkMetric(hex, metric) }
        }
        propagationSelector.attachPeerRouteTracking(t)
        val router = LxmfRouter(t, id, row.displayName).apply {
            onLog = { msg -> Log.i("RelaisLxmf", msg) }
            RelaisStreamingOutboundHelper.configureRouter(this, appContext, contactsDao)
            propagationSelector.configure(this, t, nScope)
            backupPropagationNodesProvider = { propagationSelector.resolveBackupNodes(this, t) }
        }
        router.start()
        outboundDispatcher.recoverOrphanedSending(router.deliveryDestHex)

        localIdentity = id
        transport = t
        lxmfRouter = router

        callCoordinator.start(t, id, nScope) { micNeeded, cameraNeeded ->
            micActiveForCall = micNeeded; cameraActiveForCall = cameraNeeded; refreshForegroundNotification()
        }

        liveLocationCoordinator.attach(
            scope = nScope,
            isForegroundUi = { isForegroundUi },
            onForegroundNeedsUpdate = { locNeeded ->
                locationActiveForLive = locNeeded
                refreshForegroundNotification()
            },
            onSendTelemetry = { session, tel -> outboundDispatcher.sendLiveTelemetry(router, t, session.conversationId, session.isGroup, tel) },
        )

        announceJob?.cancel()
        announceJob = nScope.launch {
            t.announces.collect { evt ->
                val ann = evt.announce
                val aspect = classifyAnnounceAspect(ann.identity, ann.destinationHash)
                val name = propagationSelector.recordAnnounce(evt, aspect, t)
                if (aspect == "lxmf.delivery" && name.isNotBlank()) {
                    contactsDao.updateAnnouncedNameIfKnown(ann.destHashHex, name)
                }
                if (aspect == "lxmf.propagation") maybeAutoSelectPropagationNode()
                outboundDispatcher.flushQueue(router, t, RelaisRuntimeState.snapshot.value.propagationLimitKb, ann.destHashHex)
            }
        }

        inboundJob?.cancel()
        inboundJob = nScope.launch {
            router.inboundMessages.collect { msg ->
                try {
                    runCatching {
                        if (LxmfTelemetryCodec.isTelemeterRequest(msg.fields)) liveLocationCoordinator.sendImmediateFixIfSharing(msg.sourceHex.lowercase())
                        if (msg.fields.containsKey(LxmfConstants.FIELD_TELEMETRY) || msg.fields.containsKey(LxmfConstants.FIELD_TELEMETRY_STREAM)) {
                            val decoded = LxmfTelemetryCodec.decodeTelemetryFromFields(msg.fields)
                            Log.i(TAG, "Inbound LXMF telemetry from ${msg.sourceHex.take(8)} decoded=${decoded.size}")
                        }
                        processInboundLxmf.execute(msg)?.let { notif ->
                            RelaisRuntimeState.recordInboundMessagePulse()
                            val muted = prefsDao.isMuted(notif.conversationId)
                            if (NotificationVisibilityPolicy.shouldShowMessageNotification(foregroundTracker.isAppInForeground, muted, foregroundTracker.visibleConversationId, notif.conversationId)) {
                                notificationPresenter.postMessageNotification(notif.title, notif.conversationId, notif.preview)
                            }
                        }
                        outboundDispatcher.flushPendingReadReceiptsIfAny(router, t, msg.sourceHex.lowercase(), nScope)
                    }.onFailure { Log.e(TAG, "Inbound LXMF error", it) }
                } finally { LxmfStreamingCodec.cleanupSpooledFiles(msg.fields) }
            }
        }

        driversManager.onTcpConnected = { ifaceId -> onTcpInterfaceConnected(ifaceId) }
        driversManager.onLanPeerDiscovered = { ifaceId -> onLanPeerDiscovered(ifaceId) }
        driversManager.onInterfaceStatusChanged = { publishSnapshot() }
        driversManager.reloadInterfaces(t, id, nScope)
        nScope.launch {
            delay(1_200L)
            refreshNodeTraffic(router, t, announce = true)
        }

        tickerJob?.cancel()
        tickerJob = nScope.launch {
            while (isActive) {
                publishSnapshot()
                if (driversManager.hasAnyOnline()) {
                    val now = System.currentTimeMillis()
                    if (NodeMaintenancePolicy.shouldPeriodicReannounce(now, lastAnnounceMs)) {
                        announceAllDestinations()
                    }
                    outboundDispatcher.flushQueue(router, t, RelaisRuntimeState.snapshot.value.propagationLimitKb)
                    if (NodeMaintenancePolicy.shouldSyncPropagation(now, lastPropSyncAttemptMs, isForegroundUi)) {
                        syncPropagationNow()
                    }
                } else {
                    outboundDispatcher.flushQueue(router, t, RelaisRuntimeState.snapshot.value.propagationLimitKb)
                }
                delay(if (isForegroundUi) 3_000L else 20_000L)
            }
        }
        publishSnapshot()
    }

    suspend fun reloadInterfaces() {
        val t = transport ?: return
        val id = localIdentity ?: return
        driversManager.reloadInterfaces(t, id, activeScope())
        refreshForegroundNotification()
        publishSnapshot()
    }

    fun onConnectivityChanged(networkSwitched: Boolean = false) {
        driversManager.notifyNetworkChanged(forceTcpReconnect = networkSwitched)
        if (networkSwitched || !driversManager.hasAnyOnline()) return
        val r = lxmfRouter ?: return
        val t = transport ?: return
        activeScope().launch {
            delay(800L)
            triggerDebouncedRefresh(r, t, announce = true)
        }
    }

    fun onConnectivityLost() {
        driversManager.notifyNetworkLost()
        publishSnapshot()
    }

    fun onTcpInterfaceConnected(ifaceId: String) {
        val r = lxmfRouter ?: return
        val t = transport ?: return
        activeScope().launch {
            delay(300L)
            val announced = runCatching { r.announce(preferredInterfaceId = ifaceId) }.getOrDefault(false)
            if (announced) {
                lastAnnounceMs = System.currentTimeMillis()
                runCatching { callCoordinator.announceTelephony() }
            }
            refreshNodeTraffic(r, t, announce = false)
            Log.i(TAG, "TCP connected ($ifaceId); announced=$announced, refreshed queue & propagation")
        }
    }

    private fun onLanPeerDiscovered(ifaceId: String) {
        val r = lxmfRouter ?: return
        val t = transport ?: return
        val now = System.currentTimeMillis()
        if (now - lastLanPeerAnnounceMs < 5_000L) return
        lastLanPeerAnnounceMs = now
        activeScope().launch {
            runCatching { r.announce(preferredInterfaceId = ifaceId) }
            runCatching { callCoordinator.announceTelephony() }
            outboundDispatcher.flushQueue(r, t, RelaisRuntimeState.snapshot.value.propagationLimitKb)
            publishSnapshot()
            Log.i(TAG, "LAN peer discovered ($ifaceId); sent direct Wi-Fi announce")
        }
    }

    private fun onAppEnteredForeground() {
        val r = lxmfRouter ?: return
        val t = transport ?: return
        if (!driversManager.hasAnyOnline()) return
        activeScope().launch {
            val needAnnounce = NodeMaintenancePolicy.shouldPeriodicReannounce(System.currentTimeMillis(), lastAnnounceMs)
            triggerDebouncedRefresh(r, t, announce = needAnnounce)
        }
    }

    private suspend fun triggerDebouncedRefresh(router: LxmfRouter, transport: RnsTransport, announce: Boolean): Boolean {
        val now = System.currentTimeMillis()
        if (!NodeMaintenancePolicy.shouldTriggerReconnectRefresh(now, lastReconnectRefreshMs)) return false
        lastReconnectRefreshMs = now
        refreshNodeTraffic(router, transport, announce = announce)
        return true
    }

    private suspend fun refreshNodeTraffic(router: LxmfRouter, transport: RnsTransport, announce: Boolean) {
        if (announce) announceAllDestinations()
        outboundDispatcher.flushQueue(router, transport, RelaisRuntimeState.snapshot.value.propagationLimitKb)
        syncPropagationNow()
    }

    suspend fun announceAllDestinations() {
        val r = lxmfRouter ?: return
        identityDao.getLocalIdentityRow()?.displayName?.let { r.setDisplayName(it) }
        val sent = runCatching { r.announce() }.getOrDefault(false)
        if (sent) lastAnnounceMs = System.currentTimeMillis()
        runCatching { callCoordinator.announceTelephony() }
    }

    suspend fun syncPropagationNow() {
        val r = lxmfRouter ?: return
        val t = transport ?: return
        if (!driversManager.hasAnyOnline()) return
        lastPropSyncAttemptMs = System.currentTimeMillis()
        propSyncMutex.withLock {
            val res = propagationSelector.syncWithAutoFailover(
                r, t, activeScope(), { RelaisRuntimeState.snapshot.value.propagationLimitKb }, { Log.i(TAG, it) },
            )
            if (res?.success == true) RelaisRuntimeState.update { it.copy(lastSyncMs = System.currentTimeMillis()) }
        }
    }

    fun onPropagationConfigChanged() {
        propagationSelector.resetFailoverState()
        maybeAutoSelectPropagationNode()
        activeScope().launch { syncPropagationNow() }
    }

    fun maybeAutoSelectPropagationNode() {
        val r = lxmfRouter ?: return
        val t = transport ?: return
        propagationSelector.maybeAutoSelect(r, t, serviceScope)
    }

    fun refreshForegroundNotification() {
        val srv = serviceRef ?: return
        val online = RelaisRuntimeState.snapshot.value.isReadyForDelivery || driversManager.hasAnyOnline()
        lastNotifiedReady = online
        val subtitle = appContext.getString(if (online) R.string.service_notif_ready else R.string.service_notif_offline)
        notificationPresenter.startOrUpdateForeground(
            service = srv, subtitle = subtitle,
            includeConnectedDevice = driversManager.hasConnectedDeviceInterfacesEnabled(),
            includeLocation = locationActiveForLive, includeMicrophone = micActiveForCall, includeCamera = cameraActiveForCall,
        )
    }

    fun publishSnapshot() {
        val row = identityDao.getLocalIdentityRow()
        val statuses = driversManager.collectStatuses()
        val tcpStatuses = statuses.filter { it.type == "TCP_CLIENT" }
        RelaisRuntimeState.update { prev ->
            prev.copy(
                running = isRunning(),
                displayName = row?.displayName.orEmpty(),
                identityHash = row?.identityHash.orEmpty(),
                lxmfDestHex = row?.lxmfDestHash.orEmpty(),
                publicKeyHex = row?.publicKeyHex.orEmpty(),
                tcpOnlineCount = tcpStatuses.count { it.online },
                tcpTotalCount = tcpStatuses.size,
                lanPeerCount = driversManager.lanPeerCount(),
                bleEnabled = driversManager.isBleEnabled(),
                bleOnline = driversManager.bleOnline(),
                loraOnline = driversManager.loraOnline(),
                activePropagationHex = lxmfRouter?.propagationNodeDestHash?.let { RelaisCryptoPrimitives.toHexLower(it) } ?: prev.activePropagationHex,
                interfaceStatuses = statuses,
            )
        }
        val ready = RelaisRuntimeState.snapshot.value.isReadyForDelivery
        if (serviceRef != null && ready != lastNotifiedReady) {
            lastNotifiedReady = ready
            notificationPresenter.updateForegroundSubtitle(
                appContext.getString(if (ready) R.string.service_notif_ready else R.string.service_notif_offline),
            )
        }
    }

    suspend fun restartForIdentityChange(service: Service) {
        lifecycleMutex.withLock { teardownEngine() }
        ensureStarted(service)
    }

    fun shutdown() {
        teardownEngine()
        serviceScope.cancel()
    }

    private fun teardownEngine() {
        driversManager.onTcpConnected = null
        driversManager.onLanPeerDiscovered = null
        driversManager.onInterfaceStatusChanged = null
        liveLocationCoordinator.detach()
        callCoordinator.stopImmediate()
        announceJob?.cancel()
        inboundJob?.cancel()
        tickerJob?.cancel()
        runCatching {
            transport?.pathTable?.onPathUpdated = null
            lxmfRouter?.stop()
            transport?.shutdown()
        }
        nodeJob?.cancel()
        nodeJob = null
        nodeScope = null
        lxmfRouter = null
        transport = null
        localIdentity?.wipe()
        localIdentity = null
        lastNotifiedReady = null
        RelaisRuntimeState.clearAllPeerRoutes()
        RelaisRuntimeState.clearAllPeerLinkMetrics()
        RelaisRuntimeState.update { it.copy(running = false) }
    }

    companion object { private const val TAG = "RelaisNodeEngine" }
}
