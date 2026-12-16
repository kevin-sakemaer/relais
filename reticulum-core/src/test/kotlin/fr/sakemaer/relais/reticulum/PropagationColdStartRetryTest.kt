package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class PropagationColdStartRetryTest {

    private class GatedPathCable(
        override val id: String,
    ) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 10_000_000L
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = inbound.asSharedFlow()
        var peer: GatedPathCable? = null
        val pathResolved = AtomicBoolean(true)
        val droppedLinkRequests = AtomicInteger(0)
        var onFrameSent: ((RnsPacket) -> Unit)? = null

        override suspend fun start() { online.set(true) }
        override suspend fun stop() { online.set(false) }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            val pkt = RnsPacket.unpack(frame)
            if (pkt != null) onFrameSent?.invoke(pkt)
            // Drop outbound LINKREQUESTs while simulating an uncached path until PATH_REQUEST warms the route
            if (pkt?.packetType == RnsConstants.PKT_LINKREQUEST && !pathResolved.get()) {
                droppedLinkRequests.incrementAndGet()
                return true
            }
            txBytes += frame.size
            val p = peer ?: return true
            if (!p.isOnline) return true
            p.rxBytes += frame.size
            return p.inbound.tryEmit(frame.copyOf())
        }
    }

    @Test
    fun syncRequestsPathAndRetriesEvenWithoutCachedPathWhenPnIdentityPreseeded() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val pnId = RnsIdentity.generate()
        val clientTransport = RnsTransport()
        val pnTransport = RnsTransport()

        val cableClient = GatedPathCable("client-tcp").apply { pathResolved.set(false) }
        val cablePn = GatedPathCable("pn-tcp")
        cableClient.peer = cablePn
        cablePn.peer = cableClient
        clientTransport.registerInterface(cableClient)
        pnTransport.registerInterface(cablePn)

        val clientRouter = LxmfRouter(clientTransport, bobId, "Bob").apply { start() }
        val received = Channel<LxmfMessage>(Channel.UNLIMITED)
        val rxJob = launch(start = CoroutineStart.UNDISPATCHED) {
            clientRouter.inboundMessages.collect { received.trySend(it) }
        }

        val pnDest = RnsDestination.destinationHash(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        val pnDestHex = RelaisCryptoPrimitives.toHexLower(pnDest)
        val aliceDest = RnsDestination.destinationHash(aliceId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val bobDest = clientRouter.deliveryDestHash
        val bobDestHex = clientRouter.deliveryDestHex

        val packedDirect = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = bobDest,
                sourceHash = aliceDest,
                timestampSeconds = System.currentTimeMillis() / 1000.0,
                title = "",
                content = "hello cold-start relay",
            ),
            aliceId,
        )
        val encrypted = bobId.encrypt(packedDirect.fullBytes.copyOfRange(16, packedDirect.fullBytes.size))
        val blob = ByteArray(16 + encrypted.size).apply {
            System.arraycopy(bobDest, 0, this, 0, 16)
            System.arraycopy(encrypted, 0, this, 16, encrypted.size)
        }
        val tidHex = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256(blob))
        val stored = ConcurrentHashMap<String, Pair<String, ByteArray>>().apply { put(tidHex, bobDestHex to blob) }

        val pathRequestedSeen = CompletableDeferred<Boolean>()
        cableClient.onFrameSent = { pkt ->
            if (pkt.destinationType == RnsConstants.DEST_PLAIN &&
                pkt.destinationHash.contentEquals(RnsTransport.PATH_REQUEST_DEST_HASH)
            ) {
                cableClient.pathResolved.set(true)
                pathRequestedSeen.complete(true)
            }
        }

        pnTransport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = pnDest,
                identity = pnId,
                onData = {},
                onPathRequest = { ifaceId ->
                    val annPkt = RnsDestination.buildAnnouncePacket(
                        pnId,
                        LxmfConstants.APP_NAME,
                        LxmfConstants.ASPECT_PROPAGATION,
                        context = RnsConstants.CONTEXT_PATH_RESPONSE,
                    )
                    pnTransport.sendPacket(annPkt, ifaceId)
                },
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(pnTransport, reqPkt, pnId, ifaceId) { link ->
                        var requesterHex: String? = null
                        link.onRemoteIdentified = { id ->
                            requesterHex = RelaisCryptoPrimitives.toHexLower(
                                RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
                            )
                        }
                        link.onRequest = { _, _, reqData ->
                            val reqList = reqData as? List<*>
                            val wants = reqList?.getOrNull(0) as? List<*>
                            val haves = reqList?.getOrNull(1) as? List<*>
                            when {
                                wants == null && haves == null -> {
                                    val dst = requesterHex.orEmpty()
                                    stored.entries.filter { it.value.first == dst }
                                        .map { listOf<Any>(RelaisCryptoPrimitives.hexToBytes(it.key), it.value.second.size) }
                                }
                                wants == null && haves != null -> {
                                    haves.mapNotNull { it as? ByteArray }.forEach {
                                        stored.remove(RelaisCryptoPrimitives.toHexLower(it))
                                    }
                                    0
                                }
                                wants != null -> wants.mapNotNull { w ->
                                    (w as? ByteArray)?.let { stored[RelaisCryptoPrimitives.toHexLower(it)]?.second }
                                }
                                else -> 0
                            }
                        }
                    }
                },
            ),
        )

        try {
            // Simulate cold boot: PN identity pre-seeded from SQLite, sender recalled, but NO path cached in RAM!
            clientTransport.pathTable.rememberIdentity(pnDest, pnId)
            clientTransport.pathTable.rememberIdentity(aliceDest, aliceId)
            assertFalse(clientTransport.pathTable.hasPath(pnDest))

            val outcome = PropagationSyncClient(clientRouter).syncMessages(
                propagationDestHash = pnDest,
                pathTimeoutMs = 2_000L,
                linkTimeoutMs = 1_500L,
            )

            assertTrue("Expected PATH_REQUEST after cold-start link timeout", withTimeout(2_000L) { pathRequestedSeen.await() })
            assertTrue("Initial blind LINKREQUEST should have been attempted first", cableClient.droppedLinkRequests.get() >= 1)
            assertTrue("Retry after PATH_REQUEST should succeed for $pnDestHex: $outcome", outcome.success)
            assertEquals(1, outcome.fetchedCount)
            val msg = withTimeout(2_000L) { received.receive() }
            assertEquals("hello cold-start relay", msg.content)
        } finally {
            rxJob.cancel()
            clientRouter.stop()
            clientTransport.shutdown()
            pnTransport.shutdown()
        }
    }
}
