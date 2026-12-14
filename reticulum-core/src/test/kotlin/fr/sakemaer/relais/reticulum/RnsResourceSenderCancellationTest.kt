package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class RnsResourceSenderCancellationTest {

    private class PipeInterface(
        override val id: String,
        override val name: String,
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT,
        override val bitrateBps: Long = 10_000_000L,
    ) : RnsInterface {
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
        override val incomingFrames: Flow<ByteArray> = _inbound.asSharedFlow()
        val observedTxContexts = CopyOnWriteArrayList<Int>()
        var peer: PipeInterface? = null

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            RnsPacket.unpack(frame)?.let { observedTxContexts.add(it.context) }
            val dst = peer ?: return false
            txBytes += frame.size
            dst.rxBytes += frame.size
            dst._inbound.tryEmit(frame.copyOf())
            return true
        }
    }

    @Test
    fun cancellingResourceSendEmitsInitiatorCancelAndClosesLink() = runBlocking {
        val aliceT = RnsTransport(scope = this)
        val bobT = RnsTransport(scope = this)
        val pipeA = PipeInterface("a", "pipeA")
        val pipeB = PipeInterface("b", "pipeB")
        pipeA.peer = pipeB
        pipeB.peer = pipeA
        aliceT.registerInterface(pipeA)
        bobT.registerInterface(pipeB)

        val bobId = RnsIdentity.generate()
        val bobDest = RnsDestination.destinationHash(bobId, "lxmf", "delivery")
        aliceT.pathTable.rememberIdentity(bobDest, bobId)
        aliceT.pathTable.updatePath(bobDest, null, hops = 1, interfaceId = "a", preferDirectLocal = false)

        val bobReceiverReady = CompletableDeferred<RnsResourceReceiver>()
        val bobIclLogged = CompletableDeferred<String>()
        val receivedPayloads = Channel<ByteArray>(Channel.UNLIMITED)
        bobT.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = bobDest,
                identity = bobId,
                onData = {},
                onLinkRequest = { req, iface ->
                    RnsLink.acceptInbound(bobT, req, bobId, iface) { link ->
                        val rx = RnsResourceReceiver(link) { _, data -> receivedPayloads.trySend(data) }
                        rx.onLog = { msg ->
                            if (msg.contains("Initiator cancelled resource") && !bobIclLogged.isCompleted) {
                                bobIclLogged.complete(msg)
                            }
                        }
                        link.onResourcePacket = { ctx, payload -> rx.handlePacket(ctx, payload) }
                        bobReceiverReady.complete(rx)
                    }
                },
            ),
        )

        val outboundLink = RnsLink.createOutbound(aliceT, bobDest, bobId)
        assertTrue(outboundLink.establish(timeoutMs = 5_000L))
        bobReceiverReady.await()

        val largePayload = ByteArray(180 * 1024) { (it * 31).toByte() }
        val sender = RnsResourceSender(outboundLink, largePayload)
        val progressSeen = CompletableDeferred<Float>()

        val job = async(start = CoroutineStart.UNDISPATCHED) {
            try {
                sender.send(timeoutMs = 15_000L, inactivityTimeoutMs = 5_000L) { p ->
                    if (p > 0f && !progressSeen.isCompleted) progressSeen.complete(p)
                }
            } finally {
                outboundLink.close()
            }
        }

        withTimeout(5_000L) { progressSeen.await() }
        job.cancel(CancellationException("User cancelled upload"))
        var caughtCancel = false
        try {
            job.await()
        } catch (_: CancellationException) {
            caughtCancel = true
        }

        assertTrue("Expected CancellationException from sender.send()", caughtCancel)
        val iclLog = withTimeout(5_000L) { bobIclLogged.await() }
        assertTrue(iclLog.contains("Initiator cancelled resource"))
        assertEquals(RnsLink.State.CLOSED, outboundLink.state)
        assertTrue(
            "RNS 1.6.2 requires encrypted CONTEXT_RESOURCE_ICL (0x06) on initiator cancel",
            RnsConstants.CONTEXT_RESOURCE_ICL in pipeA.observedTxContexts,
        )
        assertTrue(
            "Link.close() must transmit CONTEXT_LINKCLOSE (0xFC) under NonCancellable",
            RnsConstants.CONTEXT_LINKCLOSE in pipeA.observedTxContexts,
        )
        assertTrue(receivedPayloads.isEmpty)

        aliceT.shutdown()
        bobT.shutdown()
    }
}
