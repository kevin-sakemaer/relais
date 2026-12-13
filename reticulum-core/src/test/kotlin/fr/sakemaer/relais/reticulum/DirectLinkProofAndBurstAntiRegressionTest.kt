package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DirectLinkProofAndBurstAntiRegressionTest {

    private class InterceptingInterface(
        override val id: String,
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT,
        private val shouldDrop: (RnsPacket) -> Boolean = { false },
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 1_000_000L
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L

        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

        val sentPackets = CopyOnWriteArrayList<RnsPacket>()
        var peer: InterceptingInterface? = null

        override suspend fun start() {
            online.set(true)
        }

        override suspend fun stop() {
            online.set(false)
        }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            val unpacked = RnsPacket.unpack(frame)
            if (unpacked != null) {
                sentPackets += unpacked
                if (shouldDrop(unpacked)) {
                    return true
                }
            }
            val p = peer
            if (p != null) {
                p.rxBytes += frame.size
                p._incoming.tryEmit(frame.copyOf())
            }
            return true
        }
    }

    private fun pair(
        aId: String,
        bId: String,
        dropFromA: (RnsPacket) -> Boolean = { false },
        dropFromB: (RnsPacket) -> Boolean = { false },
    ): Pair<InterceptingInterface, InterceptingInterface> {
        val a = InterceptingInterface(aId, shouldDrop = dropFromA)
        val b = InterceptingInterface(bId, shouldDrop = dropFromB)
        a.peer = b
        b.peer = a
        return a to b
    }

    private fun CoroutineScope.openInbox(router: LxmfRouter): Pair<Channel<LxmfMessage>, Job> {
        val ch = Channel<LxmfMessage>(Channel.UNLIMITED)
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            router.inboundMessages.collect { ch.trySend(it) }
        }
        return ch to job
    }

    @Test
    fun directLinkInline_doesNotReportDeliveredWhenDataPacketDroppedBeforeProof() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()

        val (ifA, ifB) = pair(
            aId = "a-drop-link-data",
            bId = "b-recv",
            dropFromA = { pkt ->
                pkt.packetType == RnsConstants.PKT_DATA &&
                    pkt.destinationType == RnsConstants.DEST_LINK &&
                    pkt.context == RnsConstants.CONTEXT_NONE
            },
        )
        aliceTransport.registerInterface(ifA)
        bobTransport.registerInterface(ifB)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply { start() }
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply { start() }
        val (bobInbox, inboxJob) = openInbox(bobRouter)

        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

        val res = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "short-direct",
            preferDirectLink = true,
            directLinkTimeoutMs = 700L,
            allowPropagatedFallback = false,
        )

        assertEquals(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, res.outcome)
        assertTrue("Dropped link packet must never reach Bob", bobInbox.tryReceive().isFailure)

        inboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun directLinkInline_succeedsWithExplicitProof_evenWhenLrrttDropped() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()

        val (ifA, ifB) = pair(
            aId = "a-drop-lrrtt",
            bId = "b-recv",
            dropFromA = { pkt ->
                pkt.packetType == RnsConstants.PKT_DATA &&
                    pkt.destinationType == RnsConstants.DEST_LINK &&
                    pkt.context == RnsConstants.CONTEXT_LRRTT
            },
        )
        aliceTransport.registerInterface(ifA)
        bobTransport.registerInterface(ifB)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply { start() }
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply { start() }
        val (bobInbox, inboxJob) = openInbox(bobRouter)

        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)

        val res = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "no-lrrtt-still-proved",
            preferDirectLink = true,
            directLinkTimeoutMs = 2_000L,
        )

        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, res.outcome)
        val rx = withTimeout(2_000L) { bobInbox.receive() }
        assertEquals("no-lrrtt-still-proved", rx.content)

        inboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
    }

    @Test
    fun directLinkInline_acceptsValidImplicit64ByteRnsProof_andRejectsForgedSignature() = runBlocking {
        suspend fun runImplicitProofScenario(forgeSignature: Boolean): LxmfRouter.SendResult {
            val aliceId = RnsIdentity.generate()
            val bobId = RnsIdentity.generate()
            val aliceTransport = RnsTransport()
            val bobTransport = RnsTransport()
            val (ifA, ifB) = pair("a-imp", "b-imp")
            aliceTransport.registerInterface(ifA)
            bobTransport.registerInterface(ifB)

            val bobDest = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            bobTransport.registerLocalDestination(
                RnsTransport.LocalDestinationHandler(
                    destHash = bobDest,
                    identity = bobId,
                    onData = {},
                    onLinkRequest = { reqPkt, ifaceId ->
                        RnsLink.acceptInbound(bobTransport, reqPkt, bobId, ifaceId) { link ->
                            link.onPacketWithRaw = { packet, _ ->
                                val sig = bobId.sign(packet.packetHash())
                                val proofData = if (forgeSignature) {
                                    sig.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
                                } else {
                                    sig
                                }
                                assertEquals(RnsConstants.SIGNATURE_BYTES, proofData.size)
                                link.sendProof(RnsConstants.CONTEXT_NONE, proofData, ifaceId)
                            }
                        }
                    },
                ),
            )

            val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply { start() }
            aliceTransport.pathTable.rememberIdentity(bobDest, bobId)
            try {
                return aliceRouter.sendMessage(
                    destinationHash16 = bobDest,
                    content = "implicit-proof-check",
                    preferDirectLink = true,
                    directLinkTimeoutMs = if (forgeSignature) 600L else 2_000L,
                    allowPropagatedFallback = false,
                )
            } finally {
                aliceRouter.stop()
                bobTransport.shutdown()
                aliceTransport.shutdown()
            }
        }

        val validRes = runImplicitProofScenario(forgeSignature = false)
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, validRes.outcome)

        val forgedRes = runImplicitProofScenario(forgeSignature = true)
        assertEquals(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, forgedRes.outcome)
    }

    @Test
    fun opportunisticBurst_doesNotInvalidateHealthyPathWhenSiblingProvedAfterSend() = runBlocking {
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val aliceTransport = RnsTransport()
        val bobTransport = RnsTransport()
        val droppedFirstOpportunistic = AtomicInteger(0)

        val (ifA, ifB) = pair(
            aId = "a-burst",
            bId = "b-burst",
            dropFromA = { pkt ->
                pkt.packetType == RnsConstants.PKT_DATA &&
                    pkt.destinationType == RnsConstants.DEST_SINGLE &&
                    pkt.context == RnsConstants.CONTEXT_NONE &&
                    droppedFirstOpportunistic.getAndIncrement() == 0
            },
        )
        aliceTransport.registerInterface(ifA)
        bobTransport.registerInterface(ifB)

        val aliceRouter = LxmfRouter(aliceTransport, aliceId, "Alice").apply { start() }
        val bobRouter = LxmfRouter(bobTransport, bobId, "Bob").apply { start() }
        val (bobInbox, inboxJob) = openInbox(bobRouter)

        aliceTransport.pathTable.rememberIdentity(bobRouter.deliveryDestHash, bobId)
        bobTransport.pathTable.rememberIdentity(aliceRouter.deliveryDestHash, aliceId)
        aliceTransport.pathTable.updatePath(bobRouter.deliveryDestHash, nextHop = null, hops = 1, interfaceId = "a-burst")

        val msg1Deferred = async {
            aliceRouter.sendMessage(
                destinationHash16 = bobRouter.deliveryDestHash,
                content = "burst-msg-1",
                opportunisticTimeoutMs = 500L,
                directLinkTimeoutMs = 2_000L,
            )
        }
        delay(80L)
        val msg2Res = aliceRouter.sendMessage(
            destinationHash16 = bobRouter.deliveryDestHash,
            content = "burst-msg-2",
            opportunisticTimeoutMs = 500L,
            directLinkTimeoutMs = 2_000L,
        )
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, msg2Res.outcome)

        val msg1Res = msg1Deferred.await()
        assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, msg1Res.outcome)
        assertNotNull(
            "Healthy cached path must NOT be invalidated after msg2 proved it",
            aliceTransport.pathTable.getPath(bobRouter.deliveryDestHash),
        )

        val receivedContents = ArrayList<String>()
        withTimeout(3_000L) {
            repeat(2) {
                receivedContents += bobInbox.receive().content
            }
        }
        assertTrue(receivedContents.contains("burst-msg-1"))
        assertTrue(receivedContents.contains("burst-msg-2"))

        inboxJob.cancel()
        bobRouter.stop()
        aliceRouter.stop()
        bobTransport.shutdown()
        aliceTransport.shutdown()
    }
}
