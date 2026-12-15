package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsResourceConstants
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class PropagationLargePayloadSyncTest {

    private class MemCable(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 10_000_000L
        override val isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        var peer: MemCable? = null
        override suspend fun start() {}
        override suspend fun stop() {}
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            txBytes += frame.size
            val p = peer ?: return true
            p.rxBytes += frame.size
            p._incoming.tryEmit(frame.copyOf())
            return true
        }
    }

    @Test
    fun syncClientFetchesMultiSegmentVideoAlongsideSmallMessagesAgainstStrictLxmf132TransferLimit() = runBlocking {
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

        // Small text (~250 B) + Large multi-segment video (> 1.1 MB, > MAX_SEGMENT_BYTES and > 512 KB!)
        val smallMsg = LxmfMessage(bobDestHash, aliceDestHash, 1_700_000_001.0, "", "small-hello")
        val packedSmall = LxmfCodec.packDirect(smallMsg, aliceId)
        val blobSmall = bobDestHash + bobId.encrypt(packedSmall.opportunisticBytes)
        val tidSmall = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256(blobSmall))

        val largeVideoBytes = ByteArray(1_150_000) { ((it * 17 + 3) % 251).toByte() }
        val videoMsg = LxmfMessage(
            bobDestHash,
            aliceDestHash,
            1_700_000_002.0,
            "",
            "",
            LxmfAttachmentsCodec.encodeFields(
                files = listOf(LxmfAttachmentsCodec.FileAttachment("clip.mp4", largeVideoBytes)),
            ),
        )
        val packedVideo = LxmfCodec.packDirect(videoMsg, aliceId)
        val blobVideo = bobDestHash + bobId.encrypt(packedVideo.opportunisticBytes)
        val tidVideo = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256(blobVideo))

        val stored = ConcurrentHashMap<String, ByteArray>()
        stored[tidSmall] = blobSmall
        stored[tidVideo] = blobVideo

        // Strict LXMF 1.3.2 mock PN enforcing client_transfer_limit = float(data[2]) * 1000
        pnTransport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = pnDestHash,
                identity = pnId,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(pnTransport, reqPkt, pnId, ifaceId) { link ->
                        link.onRequest = { _, _, reqData ->
                            val reqList = reqData as? List<*>
                            val wants = reqList?.getOrNull(0) as? List<*>
                            val haves = reqList?.getOrNull(1) as? List<*>
                            when {
                                wants == null && haves == null -> stored.entries
                                    .sortedBy { it.value.size }
                                    .map { listOf<Any>(RelaisCryptoPrimitives.hexToBytes(it.key), it.value.size) }
                                wants == null && haves != null -> {
                                    haves.mapNotNull { it as? ByteArray }.forEach { stored.remove(RelaisCryptoPrimitives.toHexLower(it)) }
                                    0
                                }
                                wants != null -> {
                                    val limitKb = (reqList.getOrNull(2) as? Number)?.toDouble() ?: Double.MAX_VALUE
                                    val limitBytes = limitKb * 1000.0
                                    var cumulative = 24L
                                    val resp = ArrayList<ByteArray>()
                                    for (w in wants) {
                                        val blob = (w as? ByteArray)?.let { stored[RelaisCryptoPrimitives.toHexLower(it)] } ?: continue
                                        val nextSize = cumulative + blob.size + 16L
                                        if (nextSize <= limitBytes) {
                                            cumulative = nextSize
                                            resp.add(blob)
                                        }
                                    }
                                    resp
                                }
                                else -> 0
                            }
                        }
                    }
                },
            ),
        )

        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply { start() }
        val inbox = Channel<LxmfMessage>(Channel.UNLIMITED)
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) { bobRouter.inboundMessages.collect { inbox.trySend(it) } }
        bobTransport.pathTable.rememberIdentity(pnDestHash, pnId)
        bobTransport.pathTable.rememberIdentity(aliceDestHash, aliceId)

        try {
            // Simulate cold boot fallback where pathTable had no PN transfer limit yet -> 512 KB default passed
            val outcome = PropagationSyncClient(bobRouter).syncMessages(pnDestHash, maxTransferKb = 512)
            assertTrue("Expected large cold-boot sync to succeed: ${outcome.error}", outcome.success)
            assertEquals(2, outcome.fetchedCount)
            assertTrue("Expected all stored messages including 1.1MB video to be ACK/purged", stored.isEmpty())

            val rxMsgs = withTimeout(15_000L) { listOf(inbox.receive(), inbox.receive()) }
            val rxVideo = rxMsgs.first { it.content.isEmpty() }
            val rxSmall = rxMsgs.first { it.content == "small-hello" }
            assertEquals("small-hello", rxSmall.content)
            assertArrayEquals(largeVideoBytes, LxmfAttachmentsCodec.decodeFields(rxVideo.fields).files.single().bytes)
        } finally {
            collectJob.cancel()
            bobRouter.stop()
            pnTransport.shutdown()
            bobTransport.shutdown()
        }
    }

    @Test
    fun resourceReceiverHandlesDuplicateSegmentWithoutCorruption() = runBlocking {
        val a = MemCable("dup_a")
        val b = MemCable("dup_b")
        a.peer = b; b.peer = a
        val tA = RnsTransport().apply { registerInterface(a) }
        val tB = RnsTransport().apply { registerInterface(b) }

        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, "lxmf", "delivery")
        val completed = CompletableDeferred<ByteArray>()
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    val inboundLink = RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId)
                    val receiver = RnsResourceReceiver(inboundLink) { _, data -> completed.complete(data) }
                    inboundLink.onResourcePacket = { ctx, plain -> receiver.handlePacket(ctx, plain) }
                },
            ),
        )
        tB.sendPacket(RnsDestination.buildAnnouncePacket(idB, "lxmf", "delivery"))
        withTimeout(3_000L) { tA.announces.first() }
        val link = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(link.establish(5_000L))

        val seg1 = ByteArray(400) { (it + 1).toByte() }
        val seg2 = ByteArray(400) { (it + 9).toByte() }
        val s1 = RnsResourceSender(link, seg1, partSize = 200, segmentIndex = 1, totalSegments = 2)
        val s1Dup = RnsResourceSender(link, seg1, partSize = 200, segmentIndex = 1, totalSegments = 2, originalHashOverride = s1.resourceHash)
        val s2 = RnsResourceSender(link, seg2, partSize = 200, segmentIndex = 2, totalSegments = 2, originalHashOverride = s1.resourceHash)

        assertTrue(s1.send(5_000L))
        assertTrue(s1Dup.send(5_000L))
        assertTrue(s2.send(5_000L))
        val reassembled = withTimeout(5_000L) { completed.await() }
        assertArrayEquals(seg1 + seg2, reassembled)

        link.close()
        tA.shutdown()
        tB.shutdown()
    }
}
