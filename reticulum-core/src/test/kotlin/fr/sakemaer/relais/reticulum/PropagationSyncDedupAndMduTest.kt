package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class PropagationSyncDedupAndMduTest {

    private class MemCable(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        var peer: MemCable? = null
        override suspend fun start() { online.set(true) }
        override suspend fun stop() { online.set(false) }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            val p = peer ?: return true
            if (!p.isOnline) return true
            p.rxBytes += frame.size
            p._incoming.tryEmit(frame.copyOf())
            return true
        }
    }

    @Test
    fun syncClientChunksRequestsUnderMduAndDeduplicatesKnownTransientIds() = runBlocking {
        val pnId = RnsIdentity.generate()
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()

        val pnCable = MemCable("pn")
        val bobCable = MemCable("bob")
        pnCable.peer = bobCable
        bobCable.peer = pnCable

        val pnTransport = RnsTransport().apply { registerInterface(pnCable) }
        val bobTransport = RnsTransport().apply { registerInterface(bobCable) }
        val pnDestHash = RnsDestination.destinationHash(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        val bobDestHash = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val aliceDestHash = RnsDestination.destinationHash(aliceId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val stored = ConcurrentHashMap<String, ByteArray>()
        val getRequests = CopyOnWriteArrayList<Pair<Int, Int>>()
        repeat(10) { idx ->
            val msg = LxmfMessage(bobDestHash, aliceDestHash, 1_700_000_000.0 + idx, "", "prop-msg-$idx")
            val packed = LxmfCodec.packDirect(msg, aliceId)
            val blob = bobDestHash + bobId.encrypt(packed.opportunisticBytes)
            val tidHex = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256(blob))
            stored[tidHex] = blob
        }

        pnTransport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = pnDestHash,
                identity = pnId,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(pnTransport, reqPkt, pnId, ifaceId) { link ->
                        link.onRequest = { _, pathHash, reqData ->
                            val getHash = RelaisCryptoPrimitives.sha256("/get".toByteArray()).copyOfRange(0, 16)
                            if (!pathHash.contentEquals(getHash)) {
                                0xF0
                            } else {
                                val reqList = reqData as? List<*>
                                val wants = reqList?.getOrNull(0) as? List<*>
                                val haves = reqList?.getOrNull(1) as? List<*>
                                getRequests += (wants?.size ?: 0) to (haves?.size ?: 0)
                                when {
                                    wants == null && haves == null -> stored.entries.map {
                                        listOf<Any>(RelaisCryptoPrimitives.hexToBytes(it.key), it.value.size)
                                    }
                                    wants == null && haves != null -> {
                                        for (h in haves) {
                                            (h as? ByteArray)?.let { stored.remove(RelaisCryptoPrimitives.toHexLower(it)) }
                                        }
                                        0
                                    }
                                    wants != null -> wants.mapNotNull { w ->
                                        (w as? ByteArray)?.let { stored[RelaisCryptoPrimitives.toHexLower(it)] }
                                    }
                                    else -> 0
                                }
                            }
                        }
                    }
                },
            ),
        )

        val persistedTids = ConcurrentHashMap.newKeySet<String>()
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply {
            isKnownTransientId = { persistedTids.contains(it) }
            onTransientIdDelivered = { persistedTids.add(it) }
            start()
        }
        val inbox = Channel<LxmfMessage>(Channel.UNLIMITED)
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) { bobRouter.inboundMessages.collect { inbox.trySend(it) } }
        bobTransport.pathTable.rememberIdentity(pnDestHash, pnId)
        bobTransport.pathTable.rememberIdentity(aliceDestHash, aliceId)

        try {
            val client = PropagationSyncClient(bobRouter)
            val outcome1 = client.syncMessages(pnDestHash, maxTransferKb = 512)
            assertTrue("Sync must succeed: ${outcome1.error}", outcome1.success)
            assertEquals(10, outcome1.fetchedCount)
            assertTrue("Expected all wants/haves batches <= 8 hashes, got $getRequests", getRequests.all { it.first <= 8 && it.second <= 8 })
            assertTrue("Expected propagation node to purge all 10 blobs, remaining=${stored.size}", stored.isEmpty())

            val received = ArrayList<String>()
            withTimeout(5_000L) {
                repeat(10) { received += inbox.receive().content }
            }
            assertEquals(10, received.toSet().size)

            // Re-appearing transient ID already known to Bob is acknowledged/purged without re-fetching or emitting
            val extra = LxmfMessage(bobDestHash, aliceDestHash, 1_700_000_100.0, "", "retained")
            val packedExtra = LxmfCodec.packDirect(extra, aliceId)
            val blobExtra = bobDestHash + bobId.encrypt(packedExtra.opportunisticBytes)
            val extraTid = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256(blobExtra))
            persistedTids.add(extraTid)
            stored[extraTid] = blobExtra

            getRequests.clear()
            val outcome2 = client.syncMessages(pnDestHash, maxTransferKb = 512)
            assertTrue(outcome2.success)
            assertEquals(0, outcome2.fetchedCount)
            assertTrue("Expected already-known transient ID to be purged on server", stored.isEmpty())
            assertTrue("No new duplicate message should emit", inbox.tryReceive().isFailure)
        } finally {
            collectJob.cancel()
            bobRouter.stop()
            pnTransport.shutdown()
            bobTransport.shutdown()
        }
    }

    @Test
    fun routerDeduplicatesPropagatedAndOpportunisticDeliveries() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val transport = RnsTransport().apply { registerInterface(MemCable("loop")) }
        val known = ConcurrentHashMap.newKeySet<String>()
        val router = LxmfRouter(transport, bobId, "Bob").apply {
            isKnownTransientId = { known.contains(it) }
            onTransientIdDelivered = { known.add(it) }
            start()
        }
        val bobDest = router.deliveryDestHash
        val aliceDest = RnsDestination.destinationHash(aliceId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        transport.pathTable.rememberIdentity(aliceDest, aliceId)

        val inbox = Channel<LxmfMessage>(Channel.UNLIMITED)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { router.inboundMessages.collect { inbox.trySend(it) } }
        try {
            val msg = LxmfMessage(bobDest, aliceDest, 1_700_000_200.0, "", "hello-once")
            val packed = LxmfCodec.packDirect(msg, aliceId)

            assertTrue(router.emitUnpackedPropagatedMessage(packed.fullBytes))
            assertFalse(router.emitUnpackedPropagatedMessage(packed.fullBytes))
            delay(50L)
            assertEquals("hello-once", withTimeout(3_000L) { inbox.receive().content })
            assertTrue(inbox.tryReceive().isFailure)

            // Same message arriving opportunistically after propagated delivery is suppressed
            val pkt = RnsPacket(destinationHash = bobDest, data = bobId.encrypt(packed.opportunisticBytes))
            router.handleSinglePacketData(pkt, "loop")
            delay(50L)
            assertTrue(inbox.tryReceive().isFailure)
        } finally {
            job.cancel()
            router.stop()
            transport.shutdown()
        }
    }
}
