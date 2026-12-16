package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy.PropagationNodeCandidate
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Configures Desktop LXMF Propagation Node selection (`auto` vs `manual`), seeds relay
 * public keys into [RnsTransport.pathTable], and applies cooldown failover in `auto` mode.
 */
internal class DesktopPropagationSelector(
    private val identityDao: DesktopIdentityNetworkDao,
) {
    private val lock = Any()
    private val consecutiveFailures = HashMap<String, Int>()
    private val failedCooldownUntilMs = HashMap<String, Long>()
    private val lastPathRequestedMs = HashMap<String, Long>()

    fun currentMode(): String =
        PropagationNodeSelectionPolicy.normalizeMode(identityDao.getSetting(KEY_PROPAGATION_MODE))

    fun configureAndSelect(
        router: LxmfRouter,
        transport: RnsTransport,
        scope: CoroutineScope? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        val mode = currentMode()
        val manualHex = identityDao.getSetting(KEY_PROPAGATION_NODE)
        val currentAutoHex = router.propagationNodeDestHash?.let(RelaisCryptoPrimitives::toHexLower)
        val announces = identityDao.listAnnouncesByAspect("lxmf.propagation", 500)
        val candidates = announces.map {
            PropagationNodeCandidate(it.destHash, it.hops, it.lastSeenMs)
        }
        val cooldownSnapshot = synchronized(lock) { HashMap(failedCooldownUntilMs) }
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
                ?: identityDao.findAnnounce(chosen)?.publicKeyHex
            rememberAnnouncedIdentity(chosen, bytes, transport, pkHex)
            if (scope != null &&
                transport.getRegisteredInterfaces().any { it.isOnline } && (
                    transport.pathTable.recallPropagationTransferLimitKb(bytes) == null ||
                        transport.pathTable.recallPropagationStampCostExact(bytes) == null
                    )
            ) {
                val shouldRequest = synchronized(lock) {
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
        }
        return chosen
    }

    fun setModeAndNode(
        mode: String,
        manualHex: String,
        router: LxmfRouter?,
        transport: RnsTransport?,
        scope: CoroutineScope?,
    ): String? {
        val normalizedMode = PropagationNodeSelectionPolicy.normalizeMode(mode)
        identityDao.putSetting(KEY_PROPAGATION_MODE, normalizedMode)
        PropagationNodeSelectionPolicy.normalizeNodeHex(manualHex)?.let { clean ->
            identityDao.putSetting(KEY_PROPAGATION_NODE, clean)
        }
        resetFailoverState()
        return if (router != null && transport != null) {
            configureAndSelect(router, transport, scope)
        } else {
            null
        }
    }

    fun onPropagationAnnounce(
        router: LxmfRouter,
        transport: RnsTransport,
        scope: CoroutineScope?,
    ) {
        if (currentMode() == PropagationNodeSelectionPolicy.MODE_AUTO) {
            configureAndSelect(router, transport, scope)
        }
    }

    fun resetFailoverState() = synchronized(lock) {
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
            synchronized(lock) {
                consecutiveFailures.remove(clean)
                failedCooldownUntilMs.remove(clean)
            }
            return false
        }
        val mode = currentMode()
        val shouldSwitch = synchronized(lock) {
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
        val next = configureAndSelect(router, transport, scope, nowMs)
        return next != null && next != clean
    }

    fun resolveTransferLimitKb(destBytes: ByteArray, transport: RnsTransport): Int {
        transport.pathTable.recallPropagationTransferLimitKb(destBytes)?.takeIf { it > 0 }?.let { return it }
        val hex = RelaisCryptoPrimitives.toHexLower(destBytes)
        identityDao.getSetting(transferLimitKey(hex))?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        return OutboundDeliveryPolicy.DEFAULT_PROPAGATION_LIMIT_KB
    }

    fun activePropagationLimitKb(router: LxmfRouter, transport: RnsTransport): Int? =
        router.propagationNodeDestHash?.let { resolveTransferLimitKb(it, transport) }

    suspend fun syncWithAutoFailover(
        router: LxmfRouter,
        transport: RnsTransport,
        scope: CoroutineScope,
    ): PropagationSyncClient.SyncOutcome? {
        if (router.propagationNodeDestHash == null) configureAndSelect(router, transport, scope)
        val initialPn = router.propagationNodeDestHash ?: return null
        val client = PropagationSyncClient(router)
        val firstHex = RelaisCryptoPrimitives.toHexLower(initialPn)
        val firstRes = runCatching {
            client.syncMessages(initialPn, maxTransferKb = resolveTransferLimitKb(initialPn, transport))
        }.getOrElse { PropagationSyncClient.SyncOutcome(false, 0, it.message ?: "Sync error") }
        if (!scope.isActive) return firstRes
        val switched = recordSyncOutcome(firstHex, firstRes.success, router, transport, scope)
        if (!firstRes.success && switched && scope.isActive) {
            val nextPn = router.propagationNodeDestHash ?: return firstRes
            val nextHex = RelaisCryptoPrimitives.toHexLower(nextPn)
            val retryRes = runCatching {
                client.syncMessages(nextPn, maxTransferKb = resolveTransferLimitKb(nextPn, transport))
            }.getOrElse { PropagationSyncClient.SyncOutcome(false, 0, it.message ?: "Sync error") }
            if (scope.isActive) recordSyncOutcome(nextHex, retryRes.success, router, transport, scope)
            return retryRes
        }
        return firstRes
    }

    fun resolveBackupNodes(router: LxmfRouter, transport: RnsTransport): List<ByteArray> {
        if (!PropagationNodeSelectionPolicy.shouldUseBackupNodes(currentMode())) return emptyList()
        val primaryHex = router.propagationNodeDestHash?.let(RelaisCryptoPrimitives::toHexLower)
        val announces = identityDao.listAnnouncesByAspect("lxmf.propagation", 200)
        val chosen = NodeMaintenancePolicy.selectBackupPropagationHexes(primaryHex, announces.map { it.destHash to it.hops })
        val pkByHex = announces.associateBy({ it.destHash.lowercase() }, { it.publicKeyHex })
        return chosen.map { hex ->
            RelaisCryptoPrimitives.hexToBytes(hex).also { rememberAnnouncedIdentity(hex, it, transport, pkByHex[hex]) }
        }
    }

    fun activePropagationHex(router: LxmfRouter?): String {
        val active = router?.propagationNodeDestHash?.let(RelaisCryptoPrimitives::toHexLower).orEmpty()
        if (active.isNotBlank()) return active
        return if (currentMode() == PropagationNodeSelectionPolicy.MODE_MANUAL) {
            PropagationNodeSelectionPolicy.normalizeNodeHex(identityDao.getSetting(KEY_PROPAGATION_NODE)).orEmpty()
        } else {
            ""
        }
    }

    private fun rememberAnnouncedIdentity(
        destHex: String,
        destBytes: ByteArray,
        transport: RnsTransport,
        knownPkHex: String? = identityDao.findAnnounce(destHex)?.publicKeyHex,
    ) {
        val pk = knownPkHex?.takeIf { it.length == 128 } ?: return
        runCatching {
            transport.pathTable.rememberIdentity(destBytes, RnsIdentity.fromPublicKey(RelaisCryptoPrimitives.hexToBytes(pk)))
        }
    }

    companion object {
        const val KEY_PROPAGATION_MODE = "propagation_mode"
        const val KEY_PROPAGATION_NODE = "selected_propagation_node"
        private const val PATH_REQUEST_COOLDOWN_MS = 60_000L

        fun transferLimitKey(destHex: String): String = "propagation_limit_kb_${destHex.lowercase()}"
    }
}
