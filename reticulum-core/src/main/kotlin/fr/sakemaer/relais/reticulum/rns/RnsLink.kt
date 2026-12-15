package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.crypto.X25519Curve
import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.crypto.RnsToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * End-to-end encrypted, PFS-capable Reticulum Link (`LINKREQUEST` -> `LRPROOF` -> `LRRTT`).
 */
class RnsLink private constructor(
    val transport: RnsTransport,
    val destinationHash: ByteArray,
    val isInitiator: Boolean,
    val peerIdentityHint: RnsIdentity?,
    initialLinkId: ByteArray,
    initialX25519Pair: X25519Curve.KeyPair,
    internal val initiatorEd25519Public32: ByteArray?,
    private val myEd25519Seed32: ByteArray?,
    private val localIdentity: RnsIdentity?,
    preferredInterfaceId: String? = null,
) {
    var linkId: ByteArray = initialLinkId
        private set

    internal var currentX25519Pair: X25519Curve.KeyPair = initialX25519Pair
        private set

    enum class State { PENDING, HANDSHAKE, ACTIVE, STALE, CLOSED }

    data class ChannelMessage(
        val msgType: Int,
        val sequence: Int,
        val payload: ByteArray,
    )

    @Volatile var state: State = State.PENDING
        private set
    @Volatile var remoteIdentity: RnsIdentity? = peerIdentityHint
        private set
    @Volatile var rttSeconds: Double = 0.0
        private set
    @Volatile var mtu: Int = RnsConstants.MTU
        private set
    val mdu: Int get() = ((mtu - RnsConstants.IFAC_MIN_SIZE - RnsConstants.HEADER_MINSIZE - RnsToken.IV_BYTES - RnsToken.HMAC_BYTES) / 16) * 16 - 1
    val resourceSdu: Int get() = (mtu - RnsConstants.HEADER_MAXSIZE - RnsConstants.IFAC_MIN_SIZE).coerceIn(32, RnsConstants.MAX_LINK_MTU - RnsConstants.HEADER_MAXSIZE - RnsConstants.IFAC_MIN_SIZE)
    @Volatile internal var currentAttachedInterfaceId: String? = preferredInterfaceId
        private set

    private var derivedSessionKey64: ByteArray? = null
    private var handshakeCreatedAtMs: Long = System.currentTimeMillis()
    private val handshakeCompleter = CompletableDeferred<Boolean>()
    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<Any?>>()
    private val channelTxSeq = AtomicInteger(0)
    private var keepaliveJob: Job? = null

    var onEstablished: (suspend () -> Unit)? = null
    var onPacket: (suspend (context: Int, plaintext: ByteArray) -> Unit)? = null
    var onPacketWithRaw: (suspend (packet: RnsPacket, plaintext: ByteArray) -> Unit)? = null
    var onRemoteIdentified: (suspend (RnsIdentity) -> Unit)? = null
    var onRequest: (suspend (path: String, pathHash: ByteArray, data: Any?) -> Any?)? = null
    var onChannelMessage: (suspend (ChannelMessage) -> Unit)? = null
    var onResourcePacket: (suspend (context: Int, plaintext: ByteArray) -> Unit)? = null
    var onClosed: (() -> Unit)? = null

    val linkIdHex: String get() = RelaisCryptoPrimitives.toHexLower(linkId)

    suspend fun establish(timeoutMs: Long = 15_000L): Boolean =
        RnsLinkHandshakeCoordinator.establish(this, timeoutMs)

    internal suspend fun onLrProof(packet: RnsPacket, interfaceId: String) =
        RnsLinkHandshakeCoordinator.onLrProof(this, packet, interfaceId)

    internal suspend fun acceptHandshakeAndSendProof(
        requestPacket: RnsPacket,
        responderIdentity: RnsIdentity,
        interfaceId: String,
    ) = RnsLinkHandshakeCoordinator.acceptHandshakeAndSendProof(this, requestPacket, responderIdentity, interfaceId)

    internal fun markHandshakeStarted() {
        state = State.HANDSHAKE
    }

    internal fun updateNegotiatedMtu(newMtu: Int) {
        mtu = newMtu.coerceIn(RnsConstants.MTU, RnsConstants.MAX_LINK_MTU)
    }

    internal fun replaceX25519Pair(newPair: X25519Curve.KeyPair) {
        currentX25519Pair.wipePrivate()
        currentX25519Pair = newPair
    }

    internal fun registerWithComputedId(computedId: ByteArray) {
        linkId = computedId
        handshakeCreatedAtMs = System.currentTimeMillis()
        transport.registerLink(this)
    }

    internal suspend fun awaitHandshakeCompletion(): Boolean = handshakeCompleter.await()

    internal fun activateInitiatorFromProof(
        derivedKey64: ByteArray,
        peerId: RnsIdentity,
        interfaceId: String,
    ): Double {
        derivedSessionKey64 = derivedKey64
        remoteIdentity = peerId
        currentAttachedInterfaceId = interfaceId
        rttSeconds = ((System.currentTimeMillis() - handshakeCreatedAtMs).coerceAtLeast(1L)) / 1000.0
        state = State.ACTIVE
        return rttSeconds
    }

    internal fun recordResponderSessionKey(derivedKey64: ByteArray): Boolean {
        derivedSessionKey64 = derivedKey64
        state = State.HANDSHAKE
        handshakeCreatedAtMs = System.currentTimeMillis()
        return transport.tryRegisterLink(this)
    }

    internal suspend fun notifyEstablishedFromHandshake() {
        handshakeCompleter.complete(true)
        onEstablished?.invoke()
    }

    internal fun startInitiatorKeepaliveLoop() {
        if (!isInitiator || keepaliveJob != null) return
        val sleepMs = RnsLinkWireCodec.computeInitiatorKeepaliveSleepMs(rttSeconds)
        keepaliveJob = transport.launchLinkTask {
            while (isActive && state == State.ACTIVE) {
                delay(sleepMs)
                if (state == State.ACTIVE) {
                    runCatching { sendKeepalive() }
                }
            }
        }
    }

    suspend fun identify(identity: RnsIdentity): Boolean {
        if (state != State.ACTIVE || !identity.hasPrivateKey) return false
        return sendEncrypted(RnsConstants.CONTEXT_LINKIDENTIFY, RnsLinkWireCodec.buildIdentifyPayload(linkId, identity))
    }

    fun encryptBytes(plaintext: ByteArray): ByteArray? = derivedSessionKey64?.let { RnsToken.encrypt(it, plaintext) }

    fun decryptBytes(ciphertext: ByteArray): ByteArray? = derivedSessionKey64?.let { RnsToken.decrypt(it, ciphertext) }

    suspend fun sendEncrypted(
        context: Int,
        plaintext: ByteArray,
        preferredIface: String? = currentAttachedInterfaceId,
    ): Boolean {
        val key = derivedSessionKey64 ?: return false
        if (state != State.ACTIVE && context != RnsConstants.CONTEXT_LRRTT) return false
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = linkId,
            context = context,
            data = RnsToken.encrypt(key, plaintext),
        )
        return transport.sendPacket(pkt, preferredIface)
    }

    suspend fun sendRaw(
        context: Int,
        data: ByteArray,
        preferredIface: String? = currentAttachedInterfaceId,
    ): Boolean {
        if (state != State.ACTIVE) return false
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = linkId,
            context = context,
            data = data,
        )
        return transport.sendPacket(pkt, preferredIface)
    }

    suspend fun sendProof(
        context: Int,
        data: ByteArray,
        preferredIface: String? = currentAttachedInterfaceId,
    ): Boolean {
        if (state != State.ACTIVE) return false
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_PROOF,
            destinationHash = linkId,
            context = context,
            data = data,
        )
        return transport.sendPacket(pkt, preferredIface)
    }

    suspend fun sendKeepalive(): Boolean {
        if (state != State.ACTIVE) return false
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = linkId,
            context = RnsConstants.CONTEXT_KEEPALIVE,
            data = byteArrayOf(0xFF.toByte()),
        )
        return transport.sendPacket(pkt, currentAttachedInterfaceId)
    }

    suspend fun sendChannelMessage(msgType: Int, payload: ByteArray): Boolean {
        if (state != State.ACTIVE) return false
        val seq = channelTxSeq.getAndIncrement() and 0xFFFF
        return sendEncrypted(RnsConstants.CONTEXT_CHANNEL, RnsLinkWireCodec.encodeChannelEnvelope(msgType, seq, payload))
    }

    suspend fun request(path: String, data: Any? = null, timeoutMs: Long = 20_000L): Any? {
        if (state != State.ACTIVE) return null
        val key = derivedSessionKey64 ?: return null
        val pathHash = RnsLinkWireCodec.computePathHash(path)
        val packedReq = MinimalMsgPack.pack(listOf(System.currentTimeMillis() / 1000.0, pathHash, data))
        val pkt = RnsPacket(
            headerType = RnsConstants.HEADER_1,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_LINK,
            packetType = RnsConstants.PKT_DATA,
            destinationHash = linkId,
            context = RnsConstants.CONTEXT_REQUEST,
            data = RnsToken.encrypt(key, packedReq),
        )
        val reqIdHex = RelaisCryptoPrimitives.toHexLower(pkt.truncatedHash())
        val deferred = CompletableDeferred<Any?>()
        pendingRequests[reqIdHex] = deferred
        if (!transport.sendPacket(pkt, currentAttachedInterfaceId)) {
            pendingRequests.remove(reqIdHex)
            return null
        }
        return withTimeoutOrNull(timeoutMs) { deferred.await() }.also {
            pendingRequests.remove(reqIdHex)
        }
    }

    internal fun completePendingRequestFromResource(unpackedPayload: Any?): Boolean {
        if (unpackedPayload !is List<*> || unpackedPayload.size < 2) return false
        val reqHex = (unpackedPayload[0] as? ByteArray)?.let { RelaisCryptoPrimitives.toHexLower(it) }
        val deferred = reqHex?.let { pendingRequests.remove(it) }
            ?: pendingRequests.values.firstOrNull()?.also { candidate ->
                pendingRequests.entries.removeIf { it.value === candidate }
            }
            ?: return false
        deferred.complete(unpackedPayload[1])
        return true
    }

    suspend fun provePacket(packet: RnsPacket, preferredIface: String? = currentAttachedInterfaceId): Boolean {
        val pktHash = packet.packetHash()
        val sig = when {
            localIdentity != null && localIdentity.hasPrivateKey -> localIdentity.sign(pktHash)
            myEd25519Seed32 != null -> Ed25519.sign(myEd25519Seed32, pktHash)
            else -> return false
        }
        val proofData = ByteArray(pktHash.size + sig.size).apply {
            System.arraycopy(pktHash, 0, this, 0, pktHash.size)
            System.arraycopy(sig, 0, this, pktHash.size, sig.size)
        }
        return sendProof(RnsConstants.CONTEXT_NONE, proofData, preferredIface)
    }

    internal suspend fun onInboundProofPacket(packet: RnsPacket, interfaceId: String) {
        if (state == State.CLOSED) return
        when (packet.context) {
            RnsConstants.CONTEXT_RESOURCE_PRF -> onResourcePacket?.invoke(RnsConstants.CONTEXT_RESOURCE_PRF, packet.data)
            else -> if (packet.data.size >= 32) transport.notifyProofPacket(packet.data.copyOfRange(0, 32))
        }
    }

    internal suspend fun activateResponderFromRtt(rttVal: Double, interfaceId: String) {
        rttSeconds = rttVal
        currentAttachedInterfaceId = interfaceId
        state = State.ACTIVE
        handshakeCompleter.complete(true)
        onEstablished?.invoke()
    }

    internal suspend fun setRemoteIdentityFromIdentify(id: RnsIdentity) {
        remoteIdentity = id
        onRemoteIdentified?.invoke(id)
    }

    internal suspend fun onInboundDataPacket(packet: RnsPacket, interfaceId: String) =
        RnsLinkInboundDispatcher.dispatchInboundDataPacket(this, packet, interfaceId)

    suspend fun close() {
        if (state == State.CLOSED) return
        try {
            if (state == State.ACTIVE) withContext(NonCancellable) { runCatching { sendEncrypted(RnsConstants.CONTEXT_LINKCLOSE, linkId) } }
        } finally { closeLocalOnly() }
    }

    internal fun closeLocalOnly() {
        state = State.CLOSED
        keepaliveJob?.cancel()
        keepaliveJob = null
        transport.unregisterLink(linkId, this)
        RelaisCryptoPrimitives.wipeBytes(derivedSessionKey64)
        derivedSessionKey64 = null
        currentX25519Pair.wipePrivate()
        RelaisCryptoPrimitives.wipeBytes(myEd25519Seed32)
        handshakeCompleter.complete(false)
        pendingRequests.values.forEach { it.complete(null) }
        pendingRequests.clear()
        onClosed?.invoke()
    }

    companion object {
        fun computeLinkIdFromRequest(packet: RnsPacket): ByteArray =
            RnsLinkWireCodec.computeLinkIdFromRequest(packet)

        fun createOutbound(
            transport: RnsTransport,
            destinationHash: ByteArray,
            peerIdentity: RnsIdentity? = null,
            preferredInterfaceId: String? = null,
        ): RnsLink {
            val xKp = X25519Curve.generateKeyPair()
            val edKp = Ed25519.generateKeyPair()
            val payload = RnsLinkWireCodec.buildLinkRequestPayload(xKp.publicKey, edKp.publicKey, RnsConstants.MTU)
            val edPub = edKp.publicKey.copyOf()
            val edSeed = edKp.seed.copyOf()
            edKp.wipeSeed()
            val probePkt = RnsPacket(
                headerType = RnsConstants.HEADER_1,
                destinationType = RnsConstants.DEST_SINGLE,
                packetType = RnsConstants.PKT_LINKREQUEST,
                destinationHash = destinationHash,
                data = payload,
            )
            return RnsLink(
                transport = transport,
                destinationHash = destinationHash.copyOf(),
                isInitiator = true,
                peerIdentityHint = peerIdentity,
                initialLinkId = computeLinkIdFromRequest(probePkt),
                initialX25519Pair = xKp,
                initiatorEd25519Public32 = edPub,
                myEd25519Seed32 = edSeed,
                localIdentity = null,
                preferredInterfaceId = preferredInterfaceId,
            )
        }

        suspend fun acceptInbound(
            transport: RnsTransport,
            requestPacket: RnsPacket,
            responderIdentity: RnsIdentity,
            interfaceId: String,
            onBeforeSendProof: (RnsLink) -> Unit = {},
        ): RnsLink {
            val linkId = computeLinkIdFromRequest(requestPacket)
            val xKp = X25519Curve.generateKeyPair()
            val link = RnsLink(
                transport = transport,
                destinationHash = requestPacket.destinationHash.copyOf(),
                isInitiator = false,
                peerIdentityHint = null,
                initialLinkId = linkId,
                initialX25519Pair = xKp,
                initiatorEd25519Public32 = null,
                myEd25519Seed32 = null,
                localIdentity = responderIdentity,
                preferredInterfaceId = interfaceId,
            )
            if (requestPacket.data.size >= 67) {
                RnsLinkWireCodec.decodeSignalling(requestPacket.data.copyOfRange(64, 67))?.let { (reqMtu, _) ->
                    link.updateNegotiatedMtu(minOf(reqMtu, transport.interfaceHwMtu(interfaceId)))
                }
            }
            onBeforeSendProof(link)
            link.acceptHandshakeAndSendProof(requestPacket, responderIdentity, interfaceId)
            return link
        }
    }
}
