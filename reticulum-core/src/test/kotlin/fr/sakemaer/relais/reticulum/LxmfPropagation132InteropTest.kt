package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsStamps
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class LxmfPropagation132InteropTest {

    private class Cable(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 10_000_000L
        override val isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 128)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        var peer: Cable? = null
        var onTx: ((ByteArray) -> Unit)? = null

        override suspend fun start() {}
        override suspend fun stop() {}

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            txBytes += frame.size
            onTx?.invoke(frame.copyOf())
            peer?.let { p ->
                p.rxBytes += frame.size
                p._incoming.tryEmit(frame.copyOf())
            }
            return true
        }
    }

    private fun pairCables(aId: String, bId: String): Pair<Cable, Cable> {
        val a = Cable(aId)
        val b = Cable(bId)
        a.peer = b
        b.peer = a
        return a to b
    }

    @Test
    fun packPropagatedStamped_generatesNonExpandedLxmf132StampEvenWhenCostNullOrZero() = runBlocking {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val aliceDest = RnsDestination.destinationHash(alice, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val bobDest = RnsDestination.destinationHash(bob, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val direct = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = bobDest,
                sourceHash = aliceDest,
                timestampSeconds = 1_760_000_000.0,
                title = "",
                content = "stamp-check",
            ),
            alice,
        )

        for (cost in listOf<Double?>(null, 0.0, 6.5)) {
            val packedProp = LxmfCodec.packPropagatedStamped(
                packedDirect = direct,
                recipientIdentity = bob,
                propagationStampCost = cost,
            )
            assertNotNull("Expected non-null propagated payload for cost=$cost", packedProp)
            val envelope = MinimalMsgPack.unpack(packedProp!!) as List<*>
            val inner = (envelope[1] as List<*>)[0] as ByteArray
            assertTrue(inner.size > 16 + 32 + LxmfConstants.STAMP_SIZE)
            val lxmData = inner.copyOfRange(0, inner.size - LxmfConstants.STAMP_SIZE)
            val stamp = inner.copyOfRange(inner.size - LxmfConstants.STAMP_SIZE, inner.size)
            val transientId = RelaisCryptoPrimitives.sha256(lxmData)

            val expectedMinCost = (cost ?: LxmfCodec.DEFAULT_PROPAGATION_STAMP_COST)
                .coerceAtLeast(LxmfCodec.MIN_PROPAGATION_STAMP_COST)
            assertTrue(RnsStamps.stampValid(stamp, expectedMinCost, transientId))
            assertTrue(RnsStamps.stampValue(transientId, stamp) >= expectedMinCost)
        }
    }

    @Test
    fun decodePropagationAnnounceAppData_extractsIndex7FractionalCosts() {
        val appData132 = MinimalMsgPack.pack(
            listOf<Any?>(
                false,
                1765555555L,
                true,
                153600,
                307200,
                listOf(23, 3, 24),
                mapOf(1 to "TEST_RELAY".toByteArray(Charsets.UTF_8)),
                listOf(22.5, 3.0, 23.2),
            ),
        )
        val parsed = LxmaUriCodec.decodePropagationAnnounceAppData(appData132)
        assertEquals("TEST_RELAY", parsed.displayName)
        assertEquals(23, parsed.stampCost)
        assertEquals(22.5, parsed.stampCostExact!!, 0.001)
        assertEquals(3.0, parsed.stampCostFlexibility!!, 0.001)
        assertEquals(153600, parsed.perTransferLimitKb)

        val relay13 = MinimalMsgPack.pack(
            listOf<Any?>(
                false,
                1765555556L,
                true,
                153600,
                307200,
                listOf(13, 3, 64),
                mapOf(1 to "TEST_RELAY".toByteArray(Charsets.UTF_8)),
                listOf(13.0, 3.0, 64.0),
            ),
        )
        val parsed13 = LxmaUriCodec.decodePropagationAnnounceAppData(relay13)
        assertEquals(13, parsed13.stampCost)
        assertEquals(13.0, parsed13.stampCostExact!!, 0.001)
        assertEquals(3.0, parsed13.stampCostFlexibility!!, 0.001)
    }

    @Test
    fun sendMessage_returnsFailedNoPath_whenPnRejectsInvalidStampAndClosesLinkWithoutProof() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val pnId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val pnTransport = RnsTransport()
        val (aCable, pCable) = pairCables("a-pn", "pn-a")
        aliceTransport.registerInterface(aCable)
        pnTransport.registerInterface(pCable)

        val pnDestHash = RnsDestination.destinationHash(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        pnTransport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = pnDestHash,
                identity = pnId,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(pnTransport, reqPkt, pnId, ifaceId) { link ->
                        link.onPacketWithRaw = { _, _ ->
                            link.sendEncrypted(RnsConstants.CONTEXT_NONE, MinimalMsgPack.pack(listOf(0xF4)))
                            link.close()
                        }
                    }
                },
            ),
        )

        val pnResults = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply {
            propagationNodeDestHash = pnDestHash
            onPropagationDeliveryResult = { dest, ok ->
                pnResults.add(RelaisCryptoPrimitives.toHexLower(dest) to ok)
            }
            start()
        }

        val bobDest = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        aliceTransport.pathTable.rememberIdentity(bobDest, bobId)
        aliceTransport.pathTable.rememberIdentity(pnDestHash, pnId)
        aliceTransport.pathTable.rememberPropagationStampCostExact(pnDestHash, 4.0)

        val res = aliceRouter.sendMessage(
            destinationHash16 = bobDest,
            content = "must not report false propagated",
            preferDirectLink = true,
            directLinkTimeoutMs = 400L,
        )

        assertEquals(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, res.outcome)
        assertEquals(listOf(RelaisCryptoPrimitives.toHexLower(pnDestHash) to false), pnResults.toList())

        aliceRouter.stop()
        pnTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun sendMessage_succeedsPropagated_whenPnValidatesLxmf132StampAndProvesPacket() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val pnId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val pnTransport = RnsTransport()
        val (aCable, pCable) = pairCables("a-pn", "pn-a")
        aliceTransport.registerInterface(aCable)
        pnTransport.registerInterface(pCable)

        val pnDestHash = RnsDestination.destinationHash(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        var verifiedValue = 0.0
        pnTransport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = pnDestHash,
                identity = pnId,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(pnTransport, reqPkt, pnId, ifaceId) { link ->
                        link.onPacketWithRaw = { packet, plaintext ->
                            val unpacked = MinimalMsgPack.unpack(plaintext) as List<*>
                            val inner = (unpacked[1] as List<*>)[0] as ByteArray
                            val body = inner.copyOfRange(0, inner.size - LxmfConstants.STAMP_SIZE)
                            val stamp = inner.copyOfRange(inner.size - LxmfConstants.STAMP_SIZE, inner.size)
                            val tid = RelaisCryptoPrimitives.sha256(body)
                            verifiedValue = RnsStamps.stampValue(tid, stamp)
                            if (verifiedValue >= 4.0) {
                                link.provePacket(packet)
                            }
                        }
                    }
                },
            ),
        )

        val pnResults = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply {
            propagationNodeDestHash = pnDestHash
            onPropagationDeliveryResult = { dest, ok ->
                pnResults.add(RelaisCryptoPrimitives.toHexLower(dest) to ok)
            }
            start()
        }

        val bobDest = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        aliceTransport.pathTable.rememberIdentity(bobDest, bobId)
        aliceTransport.pathTable.rememberIdentity(pnDestHash, pnId)
        aliceTransport.pathTable.rememberPropagationStampCostExact(pnDestHash, 4.0)

        val res = aliceRouter.sendMessage(
            destinationHash16 = bobDest,
            content = "lxmf-132-proved",
            preferDirectLink = true,
            directLinkTimeoutMs = 500L,
        )

        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED, res.outcome)
        assertTrue(verifiedValue >= 4.0)
        assertEquals(listOf(RelaisCryptoPrimitives.toHexLower(pnDestHash) to true), pnResults.toList())

        aliceRouter.stop()
        pnTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun sendMessage_requestsPathAfterInvalidatingStaleCachedPathBeforeDirectRetry() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()

        val aliceTransport = RnsTransport()
        val cable = Cable("stale-link")
        val pathRequestsSent = AtomicInteger(0)
        cable.onTx = { raw ->
            val pkt = RnsPacket.unpack(raw)
            if (pkt != null && pkt.destinationHash.contentEquals(RnsTransport.PATH_REQUEST_DEST_HASH)) {
                pathRequestsSent.incrementAndGet()
            }
        }
        aliceTransport.registerInterface(cable)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply { start() }
        val bobDest = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        aliceTransport.pathTable.rememberIdentity(bobDest, bobId)
        aliceTransport.pathTable.updatePath(bobDest, nextHop = null, hops = 1, interfaceId = "stale-link")

        val res = aliceRouter.sendMessage(
            destinationHash16 = bobDest,
            content = "stale-path-retry",
            preferDirectLink = true,
            allowPropagatedFallback = false,
            directLinkTimeoutMs = 250L,
        )

        assertEquals(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, res.outcome)
        assertTrue("Expected requestPath to be sent after invalidating stale path", pathRequestsSent.get() >= 1)

        aliceRouter.stop()
        aliceTransport.shutdown()
    }
}
