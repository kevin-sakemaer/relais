package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfAnnounceMetadataIndexer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Core Reticulum Transport coordinator:
 * - Registers active [RnsInterface]s and collects inbound raw wire frames.
 * - Verifies incoming Announces, populates [PathTable], dispatches Proofs, LinkRequests, and Data packets.
 * - Routes outbound packets over cached next-hop interfaces or broadcasts across all online interfaces.
 */
class RnsTransport(
    val pathTable: PathTable = PathTable(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    val stampConfig: RnsStampConfig = RnsStampConfig.DISABLED,
    val stampStore: DestinationStampStore? = null,
    val linkMetrics: PeerLinkMetricsStore = PeerLinkMetricsStore(),
    private val localTransportIdHash: ByteArray = RelaisCryptoPrimitives.randomBytes(RnsConstants.TRUNCATED_HASH_BYTES),
    private val destinationStampTimeoutMs: Long = 90_000L,
) {
    data class InboundDataPacket(
        val packet: RnsPacket,
        val interfaceId: String,
        val receivedAtMs: Long,
    )

    data class InboundAnnounceEvent(
        val announce: RnsDestination.AnnounceInfo,
        val interfaceId: String,
    )

    data class InboundProofEvent(
        val packet: RnsPacket,
        val interfaceId: String,
    )

    data class LocalDestinationHandler(
        val destHash: ByteArray,
        val identity: RnsIdentity,
        val onData: suspend (InboundDataPacket) -> Unit,
        val onLinkRequest: (suspend (RnsPacket, String) -> Unit)? = null,
        val onPathRequest: (suspend (interfaceId: String) -> Unit)? = null,
    )

    private val transportJob = SupervisorJob(scope.coroutineContext[Job])
    private val transportScope = CoroutineScope(scope.coroutineContext + transportJob)

    private val interfaces = ConcurrentHashMap<String, RnsInterface>()
    private val interfaceJobs = ConcurrentHashMap<String, Job>()
    private val localDestinations = ConcurrentHashMap<String, LocalDestinationHandler>()
    private val activeLinks = ConcurrentHashMap<String, RnsLink>()
    private val packetProofListeners = CopyOnWriteArrayList<(ByteArray) -> Unit>()
    private val destinationStamps = ConcurrentHashMap<String, ByteArray>()
    private val stampGenMutexes = ConcurrentHashMap<String, Mutex>()

    @Volatile
    var onLog: ((String) -> Unit)? = null

    @Volatile
    var onLocalPathRequest: (suspend (destHash16: ByteArray, interfaceId: String) -> Unit)? = null

    private fun log(msg: String) { onLog?.invoke(msg) }

    internal fun isDirectLocalInterface(interfaceId: String): Boolean =
        interfaces[interfaceId]?.kind == RnsInterface.Kind.AUTO_LAN

    fun getInterfaceKind(interfaceId: String): RnsInterface.Kind? = interfaces[interfaceId]?.kind

    fun interfaceHwMtu(interfaceId: String?): Int =
        interfaceId?.let { interfaces[it]?.hwMtu } ?: RnsConstants.MTU

    fun resolvePreferredLinkMtu(destHash: ByteArray, preferredInterfaceId: String? = null): Int {
        val ifaceId = preferredInterfaceId ?: pathTable.getPath(destHash)?.interfaceId ?: return RnsConstants.MTU
        return (interfaces[ifaceId]?.preferredLinkMtu ?: RnsConstants.MTU).coerceIn(RnsConstants.MTU, RnsConstants.MAX_LINK_MTU)
    }

    private val _announces = MutableSharedFlow<InboundAnnounceEvent>(extraBufferCapacity = 128)
    val announces: SharedFlow<InboundAnnounceEvent> = _announces.asSharedFlow()

    private val _proofs = MutableSharedFlow<InboundProofEvent>(extraBufferCapacity = 64)
    val proofs: SharedFlow<InboundProofEvent> = _proofs.asSharedFlow()

    private fun detachInterface(interfaceId: String) {
        interfaceJobs.remove(interfaceId)?.cancel()
        interfaces.remove(interfaceId)
    }

    fun registerInterface(iface: RnsInterface) {
        detachInterface(iface.id)
        interfaces[iface.id] = iface
        interfaceJobs[iface.id] = transportScope.launch(start = CoroutineStart.UNDISPATCHED) {
            iface.incomingFrames.collect { raw ->
                runCatching {
                    handleRawInbound(raw, iface.id)
                }.onFailure { err ->
                    log("Inbound error on ${iface.id}: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun unregisterInterface(interfaceId: String) {
        detachInterface(interfaceId)
        pathTable.invalidatePathsForInterface(interfaceId)
    }

    fun getRegisteredInterfaces(): List<RnsInterface> =
        ArrayList<RnsInterface>().apply { interfaces.values.forEach { add(it) } }

    fun launchLinkTask(block: suspend CoroutineScope.() -> Unit): Job =
        transportScope.launch(block = block)

    fun registerLocalDestination(handler: LocalDestinationHandler) {
        val hex = RelaisCryptoPrimitives.toHexLower(handler.destHash)
        localDestinations[hex] = handler
        pathTable.rememberIdentity(handler.destHash, handler.identity)
    }

    fun unregisterLocalDestination(destHash: ByteArray) {
        localDestinations.remove(RelaisCryptoPrimitives.toHexLower(destHash))
    }

    fun registerLink(link: RnsLink) { activeLinks[RelaisCryptoPrimitives.toHexLower(link.linkId)] = link }
    fun tryRegisterLink(link: RnsLink): Boolean = activeLinks.putIfAbsent(RelaisCryptoPrimitives.toHexLower(link.linkId), link) == null
    fun unregisterLink(linkId: ByteArray, expectedLink: RnsLink? = null) {
        val hex = RelaisCryptoPrimitives.toHexLower(linkId)
        if (expectedLink == null) activeLinks.remove(hex) else activeLinks.remove(hex, expectedLink)
    }

    fun addProofListener(listener: (ByteArray) -> Unit) {
        packetProofListeners.add(listener)
    }

    fun removeProofListener(listener: (ByteArray) -> Unit) {
        packetProofListeners.remove(listener)
    }

    internal fun notifyProofPacket(provedHash: ByteArray) {
        for (listener in packetProofListeners) {
            listener(provedHash)
        }
    }

    suspend fun getOrCreateDestinationStamp(
        destinationHash16: ByteArray,
        publicKey64: ByteArray,
        nameHash10: ByteArray,
    ): ByteArray? {
        if (!stampConfig.stampDestinations) return null
        val destHex = RelaisCryptoPrimitives.toHexLower(destinationHash16)
        destinationStamps[destHex]?.let { return it }

        val mutex = stampGenMutexes.getOrPut(destHex) { Mutex() }
        return mutex.withLock {
            destinationStamps[destHex]?.let { return@withLock it }
            val material = RnsDestination.destinationStampMaterial(destinationHash16, publicKey64, nameHash10)
            val persisted = stampStore?.loadStamp(destHex)
            if (persisted != null && persisted.size == RnsConstants.STAMP_LENGTH &&
                RnsStamps.stampValid(persisted, stampConfig.destinationTargetValue, material)
            ) {
                destinationStamps[destHex] = persisted
                log("Loaded cached destination stamp for ${destHex.take(8)} (v=${RnsStamps.stampValue(material, persisted)})")
                return@withLock persisted
            }
            val startMs = System.currentTimeMillis()
            val generated = RnsStamps.generateStamp(
                material = material,
                targetCost = stampConfig.destinationTargetValue,
                stampSize = RnsConstants.STAMP_LENGTH,
                timeoutMs = destinationStampTimeoutMs,
            ) ?: return@withLock null
            val elapsedMs = System.currentTimeMillis() - startMs
            destinationStamps[destHex] = generated.stamp
            stampStore?.saveStamp(destHex, generated.stamp, generated.value)
            log("Generated destination stamp for ${destHex.take(8)} v=${generated.value} in ${elapsedMs}ms")
            generated.stamp
        }
    }

    suspend fun requestPath(destHash: ByteArray) {
        val fullReqDest = PATH_REQUEST_DEST_HASH
        val tag = RelaisCryptoPrimitives.randomBytes(16)
        val payload = if (stampConfig.stampPathRequests) {
            val material = ByteArray(32).apply {
                System.arraycopy(destHash, 0, this, 0, 16)
                System.arraycopy(tag, 0, this, 16, 16)
            }
            val prStamp = RnsStamps.generateStamp(
                material = material,
                targetCost = stampConfig.pathRequestValue,
                stampSize = RnsConstants.STAMP_LENGTH,
                timeoutMs = 15_000L,
            )?.stamp
            if (prStamp != null) {
                ByteArray(RnsConstants.PR_STAMPED_LENGTH).apply {
                    System.arraycopy(destHash, 0, this, 0, 16)
                    System.arraycopy(localTransportIdHash, 0, this, 16, 16)
                    System.arraycopy(tag, 0, this, 32, 16)
                    this[48] = RnsConstants.EXT_PAYLOAD_MARKER.toByte()
                    this[49] = 0x00
                    System.arraycopy(prStamp, 0, this, 50, RnsConstants.STAMP_LENGTH)
                }
            } else {
                ByteArray(RnsConstants.PR_LENGTH).apply {
                    System.arraycopy(destHash, 0, this, 0, 16)
                    System.arraycopy(localTransportIdHash, 0, this, 16, 16)
                    System.arraycopy(tag, 0, this, 32, 16)
                }
            }
        } else {
            ByteArray(32).apply {
                System.arraycopy(destHash, 0, this, 0, 16)
                System.arraycopy(tag, 0, this, 16, 16)
            }
        }
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_PLAIN,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = fullReqDest,
            context = RnsConstants.CONTEXT_NONE,
            data = payload,
        )
        sendPacket(pkt)
    }

    suspend fun sendPacket(packet: RnsPacket, preferredInterfaceId: String? = null): Boolean {
        val path = pathTable.getPath(packet.destinationHash)
        val broadcastAll = packet.packetType == RnsConstants.PKT_ANNOUNCE ||
            packet.destinationType == RnsConstants.DEST_PLAIN
        val targetIfaceId = preferredInterfaceId ?: if (broadcastAll) null else path?.interfaceId

        val usePathNextHop = packet.headerType == RnsConstants.HEADER_1 &&
            packet.packetType != RnsConstants.PKT_ANNOUNCE &&
            path != null &&
            path.nextHop != null &&
            path.hops > 1 &&
            targetIfaceId == path.interfaceId
        val primaryPacket = if (usePathNextHop) {
            packet.copy(
                headerType = RnsConstants.HEADER_2,
                propagationType = RnsConstants.PROPAGATION_TRANSPORT,
                transportId = path!!.nextHop,
            )
        } else {
            packet
        }
        val primaryRaw = primaryPacket.pack()
        if (primaryRaw.size > RnsConstants.MAX_PACKET_SIZE) return false

        val primaryIface = targetIfaceId?.let { interfaces[it] }
        var lanMirrored = false
        if (primaryIface != null && primaryIface.isOnline) {
            if (packet.packetType == RnsConstants.PKT_LINKREQUEST &&
                preferredInterfaceId == null &&
                path != null &&
                (path.hops > 1 || !isDirectLocalInterface(path.interfaceId))
            ) {
                for (iface in interfaces.values) {
                    if (iface.id != targetIfaceId &&
                        iface.kind == RnsInterface.Kind.AUTO_LAN &&
                        iface.isOnline &&
                        iface.sendFrame(RnsLinkWireCodec.clampLinkRequestMtu(packet, iface.hwMtu).pack())
                    ) {
                        lanMirrored = true
                    }
                }
            }
            if (primaryIface.sendFrame(primaryRaw)) {
                return true
            }
        }

        val fallbackRaw = if (primaryIface != null && primaryPacket !== packet) packet.pack() else primaryRaw
        if (fallbackRaw.size > RnsConstants.MAX_PACKET_SIZE) return lanMirrored

        var anySent = lanMirrored
        for (iface in interfaces.values) {
            if (iface.id == targetIfaceId) continue
            if (lanMirrored && iface.kind == RnsInterface.Kind.AUTO_LAN) continue
            if (iface.isOnline && iface.sendFrame(fallbackRaw)) {
                anySent = true
            }
        }
        return anySent
    }

    suspend fun handleRawInbound(raw: ByteArray, interfaceId: String) {
        val unpacked = RnsPacket.unpack(raw) ?: return
        val decision = RnsTransportPacketFilter.evaluateInbound(
            unpacked, localTransportIdHash, pathTable, interfaceId, isDirectLocalInterface(interfaceId),
        )
        if (decision == RnsTransportPacketFilter.InboundDecision.DROP) return
        val isNewPacket = decision == RnsTransportPacketFilter.InboundDecision.PROCESS_NEW
        // Increment hop count on reception matching RNS/Transport.py
        val packet = unpacked.withIncrementedHop()
        val nowMs = System.currentTimeMillis()
        when (packet.packetType) {
            RnsConstants.PKT_ANNOUNCE -> {
                val info = RnsDestination.parseAndVerifyAnnounce(
                    packet = packet,
                    nowMs = nowMs,
                    enforceStamp = stampConfig.enforceInboundStamps,
                    requiredStampCost = stampConfig.inboundDestinationMinCost,
                ) ?: return
                pathTable.rememberIdentity(info.destinationHash, info.identity, info.ratchetPublicKey)
                info.linkRequestCost?.let { pathTable.rememberLinkCost(info.destinationHash, it) }
                LxmfAnnounceMetadataIndexer.recordIntoPathTable(info, pathTable)
                pathTable.updatePath(
                    destHash = info.destinationHash,
                    nextHop = packet.transportId,
                    hops = info.hops.coerceAtLeast(1),
                    interfaceId = interfaceId,
                    nowMs = nowMs,
                    preferDirectLocal = isDirectLocalInterface(interfaceId),
                    randomBlob = info.randomHash,
                    isPathResponse = packet.context == RnsConstants.CONTEXT_PATH_RESPONSE,
                )
                if (isNewPacket) {
                    _announces.tryEmit(InboundAnnounceEvent(info, interfaceId))
                }
            }
            RnsConstants.PKT_LINKREQUEST -> {
                if (activeLinks.containsKey(RelaisCryptoPrimitives.toHexLower(RnsLink.computeLinkIdFromRequest(packet)))) return
                val handler = localDestinations[RelaisCryptoPrimitives.toHexLower(packet.destinationHash)] ?: return
                handler.onLinkRequest?.invoke(packet, interfaceId)
            }
            RnsConstants.PKT_PROOF -> {
                val destHex = RelaisCryptoPrimitives.toHexLower(packet.destinationHash)
                when (packet.context) {
                    RnsConstants.CONTEXT_LRPROOF -> activeLinks[destHex]?.onLrProof(packet, interfaceId)
                    RnsConstants.CONTEXT_RESOURCE_PRF -> activeLinks[destHex]?.onInboundProofPacket(packet, interfaceId)
                    else -> {
                        notifyProofPacket(packet.destinationHash.copyOf())
                        if (packet.data.size >= 32 + RnsConstants.SIGNATURE_BYTES) {
                            val provedHash = packet.data.copyOfRange(0, 32)
                            notifyProofPacket(provedHash)
                        }
                        _proofs.tryEmit(InboundProofEvent(packet, interfaceId))
                    }
                }
            }
            RnsConstants.PKT_DATA -> {
                val destHex = RelaisCryptoPrimitives.toHexLower(packet.destinationHash)
                if (packet.destinationType == RnsConstants.DEST_LINK) {
                    activeLinks[destHex]?.onInboundDataPacket(packet, interfaceId)
                } else if (
                    packet.destinationType == RnsConstants.DEST_PLAIN &&
                    packet.destinationHash.contentEquals(PATH_REQUEST_DEST_HASH) &&
                    packet.data.size >= RnsConstants.TRUNCATED_HASH_BYTES
                ) {
                    val reqDest = packet.data.copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
                    val reqHandler = localDestinations[RelaisCryptoPrimitives.toHexLower(reqDest)] ?: return
                    transportScope.launch {
                        runCatching {
                            reqHandler.onPathRequest?.invoke(interfaceId) ?: onLocalPathRequest?.invoke(reqDest, interfaceId)
                        }
                    }
                } else {
                    val handler = localDestinations[destHex] ?: return
                    handler.onData(InboundDataPacket(packet, interfaceId, nowMs))
                }
            }
        }
    }

    fun shutdown() {
        interfaceJobs.values.forEach { it.cancel() }
        interfaceJobs.clear()
        interfaces.clear()
        ArrayList<RnsLink>().apply { activeLinks.values.forEach { add(it) } }
            .forEach { runCatching { it.closeLocalOnly() } }
        activeLinks.clear()
        transportJob.cancel()
    }

    companion object {
        val PATH_REQUEST_DEST_HASH: ByteArray = RelaisCryptoPrimitives
            .sha256(RnsDestination.nameHash("rnstransport", "path", "request"))
            .copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
    }
}
