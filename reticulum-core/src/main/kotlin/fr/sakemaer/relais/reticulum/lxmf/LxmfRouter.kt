package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsStamps
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * LXMF Delivery & Propagation Router on top of [RnsTransport].
 */
class LxmfRouter(
    val transport: RnsTransport,
    val identity: RnsIdentity,
    private var displayName: String = "Relais Node",
    private var stampCost: Int? = null,
) {
    enum class DeliveryOutcome {
        DELIVERED_OPPORTUNISTIC,
        DELIVERED_DIRECT,
        DELIVERED_PROPAGATED,
        FAILED_NO_PATH,
        FAILED_REJECTED,
    }

    data class SendResult(
        val messageHashHex: String,
        val outcome: DeliveryOutcome,
    )

    val deliveryDestHash: ByteArray = RnsDestination.destinationHash(
        identity,
        LxmfConstants.APP_NAME,
        LxmfConstants.ASPECT_DELIVERY,
    )
    val deliveryDestHex: String = RelaisCryptoPrimitives.toHexLower(deliveryDestHash)

    private val _inboundMessages = MutableSharedFlow<LxmfMessage>(extraBufferCapacity = 128)
    val inboundMessages: SharedFlow<LxmfMessage> = _inboundMessages.asSharedFlow()

    @Volatile var onLog: ((String) -> Unit)? = null
    @Volatile var propagationNodeDestHash: ByteArray? = null
    @Volatile var backupPropagationNodesProvider: (() -> List<ByteArray>)? = null
    @Volatile var onPropagationDeliveryResult: ((destHash: ByteArray, success: Boolean) -> Unit)? = null
    @Volatile private var lastLocalPathReplyMs: Long = 0L
    private val lastPeerActivityMs = ConcurrentHashMap<String, Long>()

    private fun log(msg: String) { onLog?.invoke(msg) }

    internal fun cachedPathDirectLinkTimeoutMs(hops: Int, directLinkTimeoutMs: Long): Long =
        minOf(directLinkTimeoutMs, maxOf(5_000L, hops.coerceAtLeast(1) * 2_000L))

    fun setDisplayName(name: String, newStampCost: Int? = stampCost) {
        displayName = name.trim().ifBlank { "Relais Node" }
        stampCost = newStampCost
    }

    fun start() {
        transport.onLocalPathRequest = { reqDest, ifaceId ->
            val now = System.currentTimeMillis()
            if (reqDest.contentEquals(deliveryDestHash) && now - lastLocalPathReplyMs >= 3_000L) {
                lastLocalPathReplyMs = now
                announce(preferredInterfaceId = ifaceId)
            }
        }
        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = deliveryDestHash,
                identity = identity,
                onData = { inbound -> handleSinglePacketData(inbound.packet, inbound.interfaceId) },
                onLinkRequest = { reqPkt, ifaceId -> handleIncomingLink(reqPkt, ifaceId) },
            ),
        )
    }

    fun stop() { transport.onLocalPathRequest = null; transport.unregisterLocalDestination(deliveryDestHash) }

    suspend fun announce(preferredInterfaceId: String? = null): Boolean {
        val appData = LxmaUriCodec.encodeAnnounceAppData(displayName, stampCost)
        val nameHash = RnsDestination.nameHash(LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val dstStamp = transport.getOrCreateDestinationStamp(deliveryDestHash, identity.publicKey, nameHash)
        if (transport.stampConfig.stampDestinations && dstStamp == null) {
            log("Skipping announce: destination stamp unavailable")
            return false
        }
        val pkt = RnsDestination.buildAnnouncePacket(
            identity = identity,
            appName = LxmfConstants.APP_NAME,
            LxmfConstants.ASPECT_DELIVERY,
            appData = appData,
            destinationStamp14 = dstStamp,
            linkRequestCost = transport.stampConfig.destinationLinkCost,
        )
        return transport.sendPacket(pkt, preferredInterfaceId)
    }

    suspend fun sendMessage(
        destinationHash16: ByteArray,
        title: String = "",
        content: String = "",
        fields: Map<Int, Any?> = emptyMap(),
        recipientIdentityHint: RnsIdentity? = null,
        preferDirectLink: Boolean = false,
        allowPropagatedFallback: Boolean = true,
        onMessageHashComputed: ((String) -> Unit)? = null,
        opportunisticTimeoutMs: Long = 4_000L,
        directLinkTimeoutMs: Long = 10_000L,
        onProgress: ((Float) -> Unit)? = null,
    ): SendResult {
        val recipientId = recipientIdentityHint ?: transport.pathTable.recallIdentity(destinationHash16)
        val msg = LxmfMessage(
            destinationHash = destinationHash16.copyOf(),
            sourceHash = deliveryDestHash.copyOf(),
            timestampSeconds = System.currentTimeMillis() / 1000.0,
            title = title,
            content = content,
            fields = fields,
        )
        val initialPacked = LxmfCodec.packDirect(msg, identity)
        val peerLxmfStampCost = transport.pathTable.recallLxmfStampCost(destinationHash16)
        val packed = if (peerLxmfStampCost != null && peerLxmfStampCost > 0) {
            val stamped = RnsStamps.generateStamp(
                material = initialPacked.messageHash,
                targetCost = peerLxmfStampCost.toDouble(),
                stampSize = RnsConstants.LXMF_STAMP_LENGTH,
                timeoutMs = 15_000L,
            )
            if (stamped != null) {
                log("Generated LXMF stamp cost=$peerLxmfStampCost v=${stamped.value}")
                LxmfCodec.packDirect(msg.copy(stamp = stamped.stamp), identity)
            } else {
                initialPacked
            }
        } else {
            initialPacked
        }
        val msgHashHex = RelaisCryptoPrimitives.toHexLower(packed.messageHash)
        onMessageHashComputed?.invoke(msgHashHex)
        val destHex = RelaisCryptoPrimitives.toHexLower(destinationHash16)
        val sendStartedMs = System.currentTimeMillis()

        // 1. Opportunistic single packet when fits inside encrypted SINGLE MTU
        var pathRequested = false
        if (!preferDirectLink && recipientId != null && packed.opportunisticSize <= 300) {
            val ratchet = transport.pathTable.recallRatchet(destinationHash16)
            val encrypted = recipientId.encrypt(packed.opportunisticBytes, ratchet)
            if (encrypted.size + RnsConstants.HEADER_MINSIZE <= RnsConstants.MTU) {
                val pkt = RnsPacket(
                    headerType = RnsConstants.HEADER_1,
                    destinationType = RnsConstants.DEST_SINGLE,
                    packetType = RnsConstants.PKT_DATA,
                    destinationHash = destinationHash16,
                    context = RnsConstants.CONTEXT_NONE,
                    data = encrypted,
                )
                val proofHash = pkt.packetHash()
                val proofHash16 = proofHash.copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
                val proofWait = CompletableDeferred<Boolean>()
                val listener: (ByteArray) -> Unit = { proved ->
                    if (proved.contentEquals(proofHash) || proved.contentEquals(proofHash16)) {
                        proofWait.complete(true)
                    }
                }
                transport.addProofListener(listener)
                var opportunisticProved = false
                try {
                    if (transport.sendPacket(pkt)) {
                        opportunisticProved = withTimeoutOrNull(opportunisticTimeoutMs) { proofWait.await() } == true
                        if (opportunisticProved) {
                            lastPeerActivityMs[destHex] = System.currentTimeMillis()
                            onProgress?.invoke(1f)
                            return SendResult(msgHashHex, DeliveryOutcome.DELIVERED_OPPORTUNISTIC)
                        }
                    }
                } finally {
                    transport.removeProofListener(listener)
                }
                val provedAfterSend = (lastPeerActivityMs[destHex] ?: 0L) >= sendStartedMs
                if (!opportunisticProved && !provedAfterSend) {
                    val stale = transport.pathTable.getPath(destinationHash16)
                    if (stale != null) {
                        log("Opportunistic unproved; invalidating cached path via ${stale.interfaceId} before Direct Link")
                        transport.pathTable.invalidatePath(destinationHash16)
                        refreshPathAfterInvalidate(destinationHash16, minOf(directLinkTimeoutMs, 2_500L))
                        pathRequested = true
                    }
                }
            }
        }

        // 2. Direct Link + Packet / Resource
        if (recipientId != null) {
            suspend fun attemptDirectDelivery(establishTimeoutMs: Long): Boolean {
                val link = RnsLink.createOutbound(transport, destinationHash16, recipientId)
                try {
                    log("Direct link -> ${msgHashHex.take(8)} (${packed.fullBytes.size}B)")
                    val established = link.establish(timeoutMs = establishTimeoutMs)
                    log("Direct link established=$established")
                    if (established) {
                        val sentDirect = if (packed.fullBytes.size <= 380) {
                            LxmfLinkInlineSender.sendAndAwaitProof(transport, link, packed.fullBytes, establishTimeoutMs, onProgress = onProgress)
                        } else {
                            RnsResourceSender.sendAll(link, packed.fullBytes, onProgress = onProgress)
                        }
                        log("Direct send outcome=$sentDirect")
                        if (sentDirect) {
                            lastPeerActivityMs[destHex] = System.currentTimeMillis()
                            return true
                        }
                    }
                    return false
                } finally {
                    link.close()
                }
            }

            val cachedPath = transport.pathTable.getPath(destinationHash16)
            if (cachedPath != null) {
                val firstTimeout = cachedPathDirectLinkTimeoutMs(cachedPath.hops, directLinkTimeoutMs)
                if (attemptDirectDelivery(firstTimeout)) {
                    return SendResult(msgHashHex, DeliveryOutcome.DELIVERED_DIRECT)
                }
                log("Direct link failed via cached path ${cachedPath.interfaceId}; invalidating path and retrying broadcast")
                transport.pathTable.invalidatePath(destinationHash16)
                refreshPathAfterInvalidate(destinationHash16, minOf(directLinkTimeoutMs, 2_500L))
                onProgress?.invoke(0f)
                if (attemptDirectDelivery(directLinkTimeoutMs)) {
                    return SendResult(msgHashHex, DeliveryOutcome.DELIVERED_DIRECT)
                }
            } else {
                if (!pathRequested) {
                    refreshPathAfterInvalidate(destinationHash16, minOf(directLinkTimeoutMs, 2_500L))
                }
                if (attemptDirectDelivery(directLinkTimeoutMs)) {
                    return SendResult(msgHashHex, DeliveryOutcome.DELIVERED_DIRECT)
                }
            }
        } else {
            log("No recipientId for ${RelaisCryptoPrimitives.toHexLower(destinationHash16).take(8)}")
        }

        // 3. Propagated fallback via configured Propagation Node (+ up to 2 backup nodes)
        val candidatePnDests = ArrayList<ByteArray>(3)
        propagationNodeDestHash
            ?.takeIf { it.size == RnsConstants.TRUNCATED_HASH_BYTES }
            ?.let { candidatePnDests.add(it) }
        for (backup in backupPropagationNodesProvider?.invoke().orEmpty()) {
            if (backup.size != RnsConstants.TRUNCATED_HASH_BYTES) continue
            if (candidatePnDests.none { it.contentEquals(backup) }) {
                candidatePnDests.add(backup)
                if (candidatePnDests.size >= 3) break
            }
        }
        if (allowPropagatedFallback && candidatePnDests.isNotEmpty() && recipientId != null) {
            val delivered = LxmfPropagationSender.deliverPropagated(
                transport = transport,
                candidatePnDests = candidatePnDests,
                packed = packed,
                msgHashHex = msgHashHex,
                recipientId = recipientId,
                ratchet = transport.pathTable.recallRatchet(destinationHash16),
                directLinkTimeoutMs = directLinkTimeoutMs,
                onProgress = onProgress,
                onPropagationDeliveryResult = onPropagationDeliveryResult,
                log = ::log,
            )
            if (delivered) {
                return SendResult(msgHashHex, DeliveryOutcome.DELIVERED_PROPAGATED)
            }
        }

        return SendResult(msgHashHex, DeliveryOutcome.FAILED_NO_PATH)
    }

    suspend fun sendOpportunisticEphemeral(
        destinationHash16: ByteArray,
        fields: Map<Int, Any?>,
        recipientIdentityHint: RnsIdentity? = null,
    ): Boolean {
        if (!transport.pathTable.hasPath(destinationHash16)) return false
        val recipientId = recipientIdentityHint ?: transport.pathTable.recallIdentity(destinationHash16) ?: return false
        val msg = LxmfMessage(
            destinationHash = destinationHash16.copyOf(),
            sourceHash = deliveryDestHash.copyOf(),
            timestampSeconds = System.currentTimeMillis() / 1000.0,
            title = "",
            content = "",
            fields = fields,
        )
        val packed = LxmfCodec.packDirect(msg, identity)
        if (packed.opportunisticSize > 300) return false
        val encrypted = recipientId.encrypt(packed.opportunisticBytes, transport.pathTable.recallRatchet(destinationHash16))
        if (encrypted.size + RnsConstants.HEADER_MINSIZE > RnsConstants.MTU) return false
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = destinationHash16,
            context = RnsConstants.CONTEXT_NONE,
            data = encrypted,
        )
        return transport.sendPacket(pkt)
    }

    private suspend fun refreshPathAfterInvalidate(destHash: ByteArray, waitCapMs: Long) {
        transport.requestPath(destHash)
        var waitedMs = 0L
        while (waitedMs < waitCapMs && !transport.pathTable.hasPath(destHash)) {
            delay(100L)
            waitedMs += 100L
        }
    }

    internal suspend fun handleSinglePacketData(packet: RnsPacket, interfaceId: String? = null) {
        val plain = identity.decrypt(packet.data)
        if (plain == null) {
            log("Opportunistic decrypt failed (${packet.data.size}B) via ${interfaceId ?: "?"}")
            return
        }
        val decoded = LxmfCodec.unpackOpportunistic(
            destinationHash16 = deliveryDestHash,
            opportunisticBytes = plain,
            senderIdentityResolver = { srcHash -> transport.pathTable.recallIdentity(srcHash) },
        )
        if (decoded == null) {
            log("Opportunistic unpack failed (${plain.size}B) via ${interfaceId ?: "?"}")
            return
        }
        log("RX opportunistic msg=${decoded.messageHashHex.take(8)} src=${decoded.sourceHex.take(8)} sigOk=${decoded.signatureValid} fields=${decoded.fields.keys}")

        // Send canonical RNS ProofDestination packet receipt proof back to sender
        val pktHash = packet.packetHash()
        val proofDestHash = pktHash.copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
        val sig = identity.sign(pktHash)
        val proofData = ByteArray(pktHash.size + sig.size).apply {
            System.arraycopy(pktHash, 0, this, 0, pktHash.size)
            System.arraycopy(sig, 0, this, pktHash.size, sig.size)
        }
        transport.sendPacket(
            RnsPacket(
                headerType = RnsConstants.HEADER_1,
                destinationType = RnsConstants.DEST_SINGLE,
                packetType = RnsConstants.PKT_PROOF,
                destinationHash = proofDestHash,
                data = proofData,
            ),
            preferredInterfaceId = interfaceId,
        )
        lastPeerActivityMs[decoded.sourceHex.lowercase()] = System.currentTimeMillis()
        _inboundMessages.tryEmit(decoded)
    }

    private suspend fun handleIncomingLink(requestPacket: RnsPacket, interfaceId: String) {
        RnsLink.acceptInbound(transport, requestPacket, identity, interfaceId) { link ->
            val resourceReceiver = RnsResourceReceiver(link) { _, data ->
                val msg = LxmfCodec.unpackDirect(data) { src -> transport.pathTable.recallIdentity(src) }
                if (msg != null) {
                    log("RX resource msg=${msg.messageHashHex.take(8)} src=${msg.sourceHex.take(8)} sigOk=${msg.signatureValid} fields=${msg.fields.keys}")
                    lastPeerActivityMs[msg.sourceHex.lowercase()] = System.currentTimeMillis()
                    _inboundMessages.tryEmit(msg)
                } else {
                    log("RX resource unpackDirect returned null (${data.size}B)")
                }
            }.apply { onLog = { log(it) } }
            val prevClosed = link.onClosed
            link.onClosed = { resourceReceiver.cancel(); prevClosed?.invoke() }
            link.onPacketWithRaw = { packet, plaintext ->
                runCatching { link.provePacket(packet) }
                val msg = LxmfCodec.unpackDirect(plaintext) { src -> transport.pathTable.recallIdentity(src) }
                if (msg != null) {
                    log("RX direct msg=${msg.messageHashHex.take(8)} src=${msg.sourceHex.lowercase().take(8)} sigOk=${msg.signatureValid} fields=${msg.fields.keys}")
                    lastPeerActivityMs[msg.sourceHex.lowercase()] = System.currentTimeMillis()
                    _inboundMessages.tryEmit(msg)
                }
            }
            link.onResourcePacket = { ctx, payload -> resourceReceiver.handlePacket(ctx, payload) }
        }
    }

    internal fun emitUnpackedPropagatedMessage(lxmBytes: ByteArray) {
        val msg = LxmfCodec.unpackDirect(lxmBytes) { src -> transport.pathTable.recallIdentity(src) } ?: return
        _inboundMessages.tryEmit(msg)
    }
}
