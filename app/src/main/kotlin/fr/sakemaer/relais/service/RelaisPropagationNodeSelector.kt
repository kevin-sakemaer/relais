package fr.sakemaer.relais.service

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.AnnounceRow
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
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
        val ifaceTypes = networkDao.listInterfaces().associateBy({ it.id }, { it.type })
        val seeded = networkDao.listAnnounces(500)
            .filter { it.aspect == "lxmf.delivery" }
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
                meta.stampCost?.let { transport.pathTable.rememberLxmfStampCost(ann.destinationHash, it) }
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
        val saved = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE)
        if (saved.length == 32) {
            val bytes = RelaisCryptoPrimitives.hexToBytes(saved)
            router.propagationNodeDestHash = bytes
            rememberAnnouncedKey(saved, bytes, transport)
            val limitKb = resolveLimitKb(saved, bytes, transport)
            RelaisRuntimeState.update {
                it.copy(
                    activePropagationHex = saved.lowercase(),
                    propagationLimitKb = limitKb,
                )
            }
            if (scope != null && (
                    transport.pathTable.recallPropagationTransferLimitKb(bytes) == null ||
                        transport.pathTable.recallPropagationStampCostExact(bytes) == null
                    )
            ) {
                scope.launch { runCatching { transport.requestPath(bytes) } }
            }
        }
    }

    fun maybeAutoSelect(router: LxmfRouter, transport: RnsTransport, scope: CoroutineScope? = null) {
        val mode = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_MODE, "auto")
        if (mode == "manual") {
            val manual = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE)
            if (manual.length == 32) {
                val bytes = RelaisCryptoPrimitives.hexToBytes(manual)
                router.propagationNodeDestHash = bytes
                rememberAnnouncedKey(manual, bytes, transport)
                val limitKb = resolveLimitKb(manual, bytes, transport)
                RelaisRuntimeState.update {
                    it.copy(
                        activePropagationHex = manual.lowercase(),
                        propagationLimitKb = limitKb,
                    )
                }
                if (scope != null && (
                        transport.pathTable.recallPropagationTransferLimitKb(bytes) == null ||
                            transport.pathTable.recallPropagationStampCostExact(bytes) == null
                        )
                ) {
                    scope.launch { runCatching { transport.requestPath(bytes) } }
                }
                return
            }
        }
        val best = networkDao.listAnnounces(100)
            .filter { it.aspect == "lxmf.propagation" }
            .minByOrNull { it.hops } ?: return
        val bytes = RelaisCryptoPrimitives.hexToBytes(best.destHash)
        router.propagationNodeDestHash = bytes
        rememberAnnouncedKey(best.destHash, bytes, transport, best.publicKeyHex)
        val limitKb = resolveLimitKb(best.destHash, bytes, transport)
        RelaisRuntimeState.update {
            it.copy(
                activePropagationHex = best.destHash.lowercase(),
                propagationLimitKb = limitKb,
            )
        }
    }

    private fun resolveLimitKb(
        destHex: String,
        destBytes: ByteArray,
        transport: RnsTransport,
    ): Int {
        transport.pathTable.recallPropagationTransferLimitKb(destBytes)?.let { return it }
        val savedManual = identityDao.getSetting(IdentityAndSettingsDao.KEY_PROPAGATION_NODE)
        if (destHex.equals(savedManual, ignoreCase = true)) {
            identityDao.getSetting(KEY_PROPAGATION_LIMIT_KB).toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        return OutboundDeliveryPolicy.DEFAULT_PROPAGATION_LIMIT_KB
    }

    companion object {
        private const val KEY_PROPAGATION_LIMIT_KB = "propagation_limit_kb"
    }

    fun resolveBackupNodes(router: LxmfRouter, transport: RnsTransport): List<ByteArray> {
        val primaryHex = router.propagationNodeDestHash?.let { RelaisCryptoPrimitives.toHexLower(it) }
        val announces = networkDao.listAnnounces(100).filter { it.aspect == "lxmf.propagation" }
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
