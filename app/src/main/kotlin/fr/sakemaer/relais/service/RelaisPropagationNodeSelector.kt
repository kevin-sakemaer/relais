package fr.sakemaer.relais.service

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.AnnounceRow
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy.PropagationNodeCandidate
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.rns.DestinationStampStore
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Configures the active primary LXMF Propagation Node and resolves backup propagation nodes
 * from announced network peers while pre-seeding their identities into [RnsTransport.pathTable].
 */
internal class RelaisPropagationNodeSelector(
    private val identityDao: IdentityAndSettingsDao,
    private val networkDao: NetworkAndCallsDao,
) {
    private val failoverLock = Any()
    private val consecutiveFailures = HashMap<String, Int>()
    private val failedCooldownUntilMs = HashMap<String, Long>()
    private val lastPathRequestedMs = HashMap<String, Long>()
    fun createStampStore(): DestinationStampStore = object : DestinationStampStore {
        override fun loadStamp(destHashHex: String): ByteArray? {
            val raw = identityDao.getSetting("rns_dst_stamp_${destHashHex.lowercase()}")
            return if (raw.length == 28) runCatching { RelaisCryptoPrimitives.hexToBytes(raw) }.getOrNull() else null
        }

        override fun saveStamp(destHashHex: String, stamp14: ByteArray, value: Double) {
            identityDao.putSetting("rns_dst_stamp_${destHashHex.lowercase()}", RelaisCryptoPrimitives.toHexLower(stamp14))
        }
    }

    fun attachPeerRouteTracking(transport: RnsTransport) {
        val ifaces = networkDao.listInterfaces()
        val ifaceTypes = ifaces.associateBy({ it.id }, { it.type })
        val disabledIds = ifaces.asSequence().filter { !it.enabled }.map { it.id }.toSet()
        val seeded = networkDao.listAnnounces(500)
            .filter { it.aspect == "lxmf.delivery" && it.viaInterface !in disabledIds }
            .associate { row ->
                row.destHash to RelaisRuntimeState.PeerRouteSnapshot(
                    interfaceType = ifaceTypes[row.viaInterface].orEmpty(),
                    interfaceId = row.viaInterface,
                    hops = row.hops,
                )
            }
        RelaisRuntimeState.seedPeerRoutes(seeded)
        transport.pathTable.onPathUpdated = { destHex, entry ->
            if (entry != null) {
                RelaisRuntimeState.setPeerRoute(
                    destHex,
                    RelaisRuntimeState.PeerRouteSnapshot(
                        interfaceType = transport.getInterfaceKind(entry.interfaceId)?.name.orEmpty(),
                        interfaceId = entry.interfaceId,
                        hops = entry.hops,
                    ),
                )
                runCatching { networkDao.updateAnnounceRoute(destHex, entry.hops, entry.interfaceId, entry.timestampMs) }
            } else {
                RelaisRuntimeState.clearPeerRoute(destHex)
            }
        }
    }

    fun recordAnnounce(
        evt: RnsTransport.InboundAnnounceEvent,
        aspect: String,
        transport: RnsTransport,
    ): String {
        val ann = evt.announce
        val name = when (aspect) {
            "lxmf.propagation" -> {
                val meta = LxmaUriCodec.decodePropagationAnnounceAppData(ann.appData)
                meta.stampCost?.let { transport.pathTable.rememberPropagationStampCost(ann.destinationHash, it) }
                meta.stampCostExact?.let { transport.pathTable.rememberPropagationStampCostExact(ann.destinationHash, it) }
                meta.perTransferLimitKb?.takeIf { it > 0 }?.let { limitKb ->
                    transport.pathTable.rememberPropagationTransferLimitKb(ann.destinationHash, limitKb)
                    identityDao.putSetting(transferLimitKey(ann.destHashHex), limitKb.toString())
                    val activeHex = RelaisRuntimeState.snapshot.value.activePropagationHex
                    val manualHex = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE)
                    if (ann.destHashHex.equals(activeHex, ignoreCase = true) ||
                        ann.destHashHex.equals(manualHex, ignoreCase = true)
                    ) {
                        identityDao.putSetting(KEY_PROPAGATION_LIMIT_KB, limitKb.toString())
                        RelaisRuntimeState.update { it.copy(propagationLimitKb = limitKb) }
                    }
                }
                meta.displayName
            }
            "lxmf.delivery" -> {
                val meta = LxmaUriCodec.decodeAnnounceAppData(ann.appData)
                meta.stampCostExact?.let { transport.pathTable.rememberLxmfStampCostExact(ann.destinationHash, it) }
                    ?: meta.stampCost?.let { transport.pathTable.rememberLxmfStampCost(ann.destinationHash, it) }
                meta.displayName
            }
            else -> LxmaUriCodec.decodeAnnounceAppData(ann.appData).displayName
        }
        val activePath = transport.pathTable.getPath(ann.destinationHash)
        networkDao.upsertAnnounce(
            AnnounceRow(
                destHash = ann.destHashHex,
                identityHash = ann.identityHashHex,
                publicKeyHex = RelaisCryptoPrimitives.toHexLower(ann.identity.publicKey),
                displayName = name,
                aspect = aspect,
                hops = activePath?.hops ?: ann.hops,
                viaInterface = activePath?.interfaceId ?: evt.interfaceId,
                lastSeenMs = ann.receivedAtMs,
            ),
        )
        return name
    }

    fun configure(router: LxmfRouter, transport: RnsTransport, scope: CoroutineScope? = null) {
        maybeAutoSelect(router, transport, scope)
    }

    fun maybeAutoSelect(
        router: LxmfRouter,
        transport: RnsTransport,
        scope: CoroutineScope? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val mode = PropagationNodeSelectionPolicy.normalizeMode(
            identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_MODE, PropagationNodeSelectionPolicy.MODE_AUTO),
        )
        val manualHex = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE)
        val currentAutoHex = router.propagationNodeDestHash?.let { RelaisCryptoPrimitives.toHexLower(it) }
        val announces = networkDao.listAnnouncesByAspect("lxmf.propagation", 500)
        val candidates = announces.map { PropagationNodeCandidate(it.destHash, it.hops, it.lastSeenMs) }
        val cooldownSnapshot = synchronized(failoverLock) { HashMap(failedCooldownUntilMs) }
        val chosen = PropagationNodeSelectionPolicy.resolveActiveNodeHex(
            mode = mode,
            manualNodeHex = manualHex,
            currentAutoHex = currentAutoHex,
            candidates = candidates,
            failedCooldownUntilMs = cooldownSnapshot,
            nowMs = nowMs,
        )
        if (chosen != null) {
            val bytes = RelaisCryptoPrimitives.hexToBytes(chosen)
            router.propagationNodeDestHash = bytes
            val pkHex = announces.firstOrNull { it.destHash.equals(chosen, ignoreCase = true) }?.publicKeyHex
                ?: networkDao.findAnnounce(chosen)?.publicKeyHex
            rememberAnnouncedKey(chosen, bytes, transport, pkHex)
            val limitKb = resolveLimitKb(chosen, bytes, transport)
            RelaisRuntimeState.update {
                it.copy(
                    activePropagationHex = chosen,
                    propagationLimitKb = limitKb,
                )
            }
            if (scope != null &&
                transport.getRegisteredInterfaces().any { it.isOnline } && (
                    transport.pathTable.recallPropagationTransferLimitKb(bytes) == null ||
                        transport.pathTable.recallPropagationStampCostExact(bytes) == null
                    )
            ) {
                val shouldRequest = synchronized(failoverLock) {
                    val prev = lastPathRequestedMs[chosen] ?: 0L
                    if (nowMs - prev >= PATH_REQUEST_COOLDOWN_MS) {
                        lastPathRequestedMs[chosen] = nowMs
                        true
                    } else {
                        false
                    }
                }
                if (shouldRequest) {
                    scope.launch { runCatching { transport.requestPath(bytes) } }
                }
            }
        } else if (mode == PropagationNodeSelectionPolicy.MODE_MANUAL) {
            router.propagationNodeDestHash = null
            RelaisRuntimeState.update { it.copy(activePropagationHex = "") }
        }
    }

    fun resetFailoverState() = synchronized(failoverLock) {
        consecutiveFailures.clear()
        failedCooldownUntilMs.clear()
        lastPathRequestedMs.clear()
    }

    fun recordSyncOutcome(
        pnHex: String,
        success: Boolean,
        router: LxmfRouter,
        transport: RnsTransport,
        scope: CoroutineScope?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val clean = PropagationNodeSelectionPolicy.normalizeNodeHex(pnHex) ?: return false
        if (success) {
            synchronized(failoverLock) {
                consecutiveFailures.remove(clean)
                failedCooldownUntilMs.remove(clean)
            }
            return false
        }
        val mode = PropagationNodeSelectionPolicy.normalizeMode(
            identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_MODE, PropagationNodeSelectionPolicy.MODE_AUTO),
        )
        val shouldSwitch = synchronized(failoverLock) {
            val count = (consecutiveFailures[clean] ?: 0) + 1
            if (PropagationNodeSelectionPolicy.shouldFailoverAfterFailure(mode, count)) {
                failedCooldownUntilMs[clean] = PropagationNodeSelectionPolicy.nextCooldownUntilMs(nowMs)
                consecutiveFailures.remove(clean)
                true
            } else {
                consecutiveFailures[clean] = count
                false
            }
        }
        if (!shouldSwitch) return false
        maybeAutoSelect(router, transport, scope, nowMs)
        val next = router.propagationNodeDestHash?.let { RelaisCryptoPrimitives.toHexLower(it) }
        return next != null && next != clean
    }

    suspend fun syncWithAutoFailover(
        router: LxmfRouter,
        transport: RnsTransport,
        scope: CoroutineScope,
        resolveLimitKb: () -> Int,
        onLog: (String) -> Unit,
    ): PropagationSyncClient.SyncOutcome? {
        if (router.propagationNodeDestHash == null) {
            maybeAutoSelect(router, transport, scope)
        }
        val initialPn = router.propagationNodeDestHash ?: return null
        val client = PropagationSyncClient(router)
        val firstHex = RelaisCryptoPrimitives.toHexLower(initialPn)
        val firstRes = runCatching { client.syncMessages(initialPn, maxTransferKb = resolveLimitKb()) }.getOrNull()
        onLog("Propagation sync ok=${firstRes?.success} fetched=${firstRes?.fetchedCount ?: 0} err=${firstRes?.error}")
        val switched = recordSyncOutcome(firstHex, firstRes?.success == true, router, transport, scope)
        if (firstRes?.success != true && switched) {
            val nextPn = router.propagationNodeDestHash ?: return firstRes
            val nextHex = RelaisCryptoPrimitives.toHexLower(nextPn)
            val retryRes = runCatching { client.syncMessages(nextPn, maxTransferKb = resolveLimitKb()) }.getOrNull()
            onLog("Propagation failover sync ok=${retryRes?.success} fetched=${retryRes?.fetchedCount ?: 0} err=${retryRes?.error}")
            recordSyncOutcome(nextHex, retryRes?.success == true, router, transport, scope)
            return retryRes
        }
        return firstRes
    }

    private fun resolveLimitKb(
        destHex: String,
        destBytes: ByteArray,
        transport: RnsTransport,
    ): Int {
        transport.pathTable.recallPropagationTransferLimitKb(destBytes)?.takeIf { it > 0 }?.let { return it }
        identityDao.getSetting(transferLimitKey(destHex)).toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        val savedManual = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE)
        if (destHex.equals(savedManual, ignoreCase = true)) {
            identityDao.getSetting(KEY_PROPAGATION_LIMIT_KB).toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        return OutboundDeliveryPolicy.DEFAULT_PROPAGATION_LIMIT_KB
    }

    companion object {
        private const val KEY_PROPAGATION_LIMIT_KB = "propagation_limit_kb"
        private const val PATH_REQUEST_COOLDOWN_MS = 60_000L

        private fun transferLimitKey(destHex: String): String = "propagation_limit_kb_${destHex.lowercase()}"
    }

    fun resolveBackupNodes(router: LxmfRouter, transport: RnsTransport): List<ByteArray> {
        val mode = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_MODE, PropagationNodeSelectionPolicy.MODE_AUTO)
        if (!PropagationNodeSelectionPolicy.shouldUseBackupNodes(mode)) return emptyList()
        val primaryHex = router.propagationNodeDestHash?.let { RelaisCryptoPrimitives.toHexLower(it) }
        val announces = networkDao.listAnnouncesByAspect("lxmf.propagation", 200)
        val chosen = NodeMaintenancePolicy.selectBackupPropagationHexes(
            primaryHex = primaryHex,
            candidates = announces.map { it.destHash to it.hops },
        )
        val pkByHex = announces.associateBy({ it.destHash.lowercase() }, { it.publicKeyHex })
        return chosen.map { hex ->
            val bytes = RelaisCryptoPrimitives.hexToBytes(hex)
            rememberAnnouncedKey(hex, bytes, transport, pkByHex[hex])
            bytes
        }
    }

    private fun rememberAnnouncedKey(
        destHex: String,
        destBytes: ByteArray,
        transport: RnsTransport,
        knownPkHex: String? = networkDao.findAnnounce(destHex)?.publicKeyHex,
    ) {
        val pk = knownPkHex?.takeIf { it.length == 128 } ?: return
        runCatching {
            transport.pathTable.rememberIdentity(
                destBytes,
                RnsIdentity.fromPublicKey(RelaisCryptoPrimitives.hexToBytes(pk)),
            )
        }
    }
}
