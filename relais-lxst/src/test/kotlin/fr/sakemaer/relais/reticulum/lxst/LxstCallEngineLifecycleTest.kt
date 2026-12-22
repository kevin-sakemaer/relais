package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class LxstCallEngineLifecycleTest {

    @Test
    fun lxstCallEngine_computesTelephonyDestAndEnforcesCallState() = runBlocking {
        val alice = RnsIdentity.generate()
        val t = RnsTransport()
        val expectedDest = RnsDestination.destinationHash(alice, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)
        val engine = LxstCallEngine(t, alice) { false }
        assertArrayEquals(expectedDest, engine.telephonyDestHash)
        assertEquals(LxstCallEngine.CallState.IDLE, engine.snapshot.value.state)
        assertFalse(engine.answerIncomingCall())
        engine.hangup("TEST")
        assertEquals(LxstCallEngine.CallState.ENDED, engine.snapshot.value.state)
        engine.resetToIdle()
        assertEquals(LxstCallEngine.CallState.IDLE, engine.snapshot.value.state)
    }

    @Test
    fun lxstCallEngine_fullOutboundInboundHandshakeAndAudioTransfer() = runBlocking {
        val (ifaceA, ifaceB) = linkedTestCablePair("call")
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val tAlice = RnsTransport().apply { registerInterface(ifaceA) }
        val tBob = RnsTransport().apply { registerInterface(ifaceB) }

        val aliceEngine = LxstCallEngine(tAlice, aliceId) { false }
        val bobEngine = LxstCallEngine(tBob, bobId) { callerHex ->
            callerHex.equals(aliceId.hexHash, ignoreCase = true)
        }

        tBob.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = bobEngine.telephonyDestHash,
                identity = bobId,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(tBob, reqPkt, bobId, ifaceId) { link ->
                        bobEngine.attachIncomingLink(link)
                    }
                },
            ),
        )

        val bobRxFrame = CompletableDeferred<Pair<Int, ByteArray>>()
        val aliceRxFrame = CompletableDeferred<Pair<Int, ByteArray>>()
        bobEngine.onAudioFrameReceived = { codecId, frame -> bobRxFrame.complete(codecId to frame) }
        aliceEngine.onAudioFrameReceived = { codecId, frame -> aliceRxFrame.complete(codecId to frame) }

        assertTrue(aliceEngine.startOutboundCall(bobEngine.telephonyDestHash, bobId))
        withTimeout(5_000L) {
            bobEngine.snapshot.first { it.state == LxstCallEngine.CallState.INCOMING_RINGING }
            aliceEngine.snapshot.first { it.state == LxstCallEngine.CallState.OUTGOING_RINGING }
        }
        assertEquals(aliceId.hexHash, bobEngine.snapshot.value.peerIdentityHex)

        assertTrue(bobEngine.answerIncomingCall())
        withTimeout(5_000L) {
            bobEngine.snapshot.first { it.state == LxstCallEngine.CallState.ACTIVE }
            aliceEngine.snapshot.first { it.state == LxstCallEngine.CallState.ACTIVE }
        }

        val sampleOpusA = byteArrayOf(0x48, 0x11, 0x22, 0x33, 0x44)
        val sampleOpusB = byteArrayOf(0x48, 0x55, 0x66, 0x77, 0x88.toByte())
        assertTrue(aliceEngine.sendAudioFrame(LxstConstants.CODEC_OPUS, sampleOpusA))
        assertTrue(bobEngine.sendAudioFrame(LxstConstants.CODEC_OPUS, sampleOpusB))

        val gotBob = withTimeout(5_000L) { bobRxFrame.await() }
        val gotAlice = withTimeout(5_000L) { aliceRxFrame.await() }
        assertEquals(LxstConstants.CODEC_OPUS, gotBob.first)
        assertArrayEquals(sampleOpusA, gotBob.second)
        assertEquals(LxstConstants.CODEC_OPUS, gotAlice.first)
        assertArrayEquals(sampleOpusB, gotAlice.second)

        bobEngine.hangup()
        withTimeout(5_000L) {
            bobEngine.snapshot.first { it.state == LxstCallEngine.CallState.ENDED }
            aliceEngine.snapshot.first { it.state == LxstCallEngine.CallState.ENDED }
        }

        tAlice.shutdown()
        tBob.shutdown()
    }

    @Test
    fun lxstCallEngine_allowsRetryAfterEndedAndEnforcesFirewallBusy() = runBlocking {
        val (ifaceA, ifaceB) = linkedTestCablePair("retry")
        val aliceId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val tAlice = RnsTransport().apply { registerInterface(ifaceA) }
        val tBob = RnsTransport().apply { registerInterface(ifaceB) }

        val allowAlice = AtomicBoolean(false)
        val aliceEngine = LxstCallEngine(tAlice, aliceId) { false }
        val bobEngine = LxstCallEngine(tBob, bobId) { allowAlice.get() }

        tBob.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = bobEngine.telephonyDestHash,
                identity = bobId,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(tBob, reqPkt, bobId, ifaceId) { link ->
                        bobEngine.attachIncomingLink(link)
                    }
                },
            ),
        )

        // 1. Unreachable destination fails cleanly -> ENDED(UNREACHABLE), retry works without manual reset
        val deadDest = ByteArray(16) { 0x5A }
        assertFalse(aliceEngine.startOutboundCall(deadDest, establishTimeoutMs = 300L))
        assertEquals(LxstCallEngine.CallState.ENDED, aliceEngine.snapshot.value.state)
        assertEquals("UNREACHABLE", aliceEngine.snapshot.value.reason)

        // 2. Call blocked by firewall -> BUSY on caller, Bob stays idle/ended
        assertTrue(aliceEngine.startOutboundCall(bobEngine.telephonyDestHash, bobId))
        withTimeout(5_000L) {
            aliceEngine.snapshot.first { it.state == LxstCallEngine.CallState.ENDED && it.reason == "BUSY" }
        }

        // 3. Now allow Alice -> immediate retry from ENDED succeeds without resetToIdle()
        allowAlice.set(true)
        assertTrue(aliceEngine.startOutboundCall(bobEngine.telephonyDestHash, bobId))
        withTimeout(5_000L) {
            bobEngine.snapshot.first { it.state == LxstCallEngine.CallState.INCOMING_RINGING }
        }
        aliceEngine.hangup("CANCEL")
        tAlice.shutdown()
        tBob.shutdown()
    }

    @Test
    fun stampedTelephonyAnnounceAbortsInsteadOfSendingUnstampedWhenStampUnavailable() = runBlocking {
        val t = RnsTransport(
            stampConfig = RnsStampConfig(stampDestinations = true, destinationTargetValue = 40.0),
            destinationStampTimeoutMs = 50L,
        )
        val wire = LocalCableInterface("tcp_hub", RnsInterface.Kind.TCP_CLIENT)
        val sink = LocalCableInterface("sink", RnsInterface.Kind.TCP_CLIENT)
        wire.peer = sink
        sink.peer = wire
        t.registerInterface(wire)

        val id = RnsIdentity.generate()
        val callEngine = LxstCallEngine(t, id) { true }
        try {
            assertFalse(callEngine.announceTelephony())
            assertEquals(0L, wire.txBytes)
        } finally {
            t.shutdown()
        }
    }

    private fun linkedTestCablePair(prefix: String): Pair<LocalCableInterface, LocalCableInterface> {
        val a = LocalCableInterface("$prefix-a")
        val b = LocalCableInterface("$prefix-b")
        a.peer = b
        b.peer = a
        return a to b
    }

    private class LocalCableInterface(
        override val id: String,
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY,
    ) : RnsInterface {
        override val name: String = id
        override val bitrateBps: Long = 1_000_000L
        override val isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L

        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        lateinit var peer: LocalCableInterface

        override suspend fun start() = Unit
        override suspend fun stop() = Unit
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            txBytes += frame.size
            peer.rxBytes += frame.size
            peer._incoming.emit(frame)
            return true
        }
    }
}
