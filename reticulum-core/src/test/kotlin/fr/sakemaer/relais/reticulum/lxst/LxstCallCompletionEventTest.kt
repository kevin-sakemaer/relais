package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class LxstCallCompletionEventTest {

    private class MemoryPipeIface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = flow
        val peers = mutableListOf<MemoryPipeIface>()

        override suspend fun start() {}
        override suspend fun stop() {
            isOnline = false
        }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            for (p in peers) {
                p.rxBytes += frame.size
                p.flow.emit(frame.copyOf())
            }
            return true
        }
    }

    private fun connectHub(vararg pipes: MemoryPipeIface) {
        for (a in pipes) {
            for (b in pipes) {
                if (a !== b) a.peers += b
            }
        }
    }

    private fun bindTelephony(transport: RnsTransport, id: RnsIdentity, engine: LxstCallEngine) {
        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engine.telephonyDestHash,
                identity = id,
                onData = {},
                onLinkRequest = { req, ifaceId ->
                    RnsLink.acceptInbound(transport, req, id, ifaceId) { link ->
                        engine.attachIncomingLink(link)
                    }
                },
            ),
        )
    }

    private suspend fun awaitState(engine: LxstCallEngine, target: LxstCallEngine.CallState, timeoutMs: Long = 4_000L) {
        var waited = 0L
        while (engine.snapshot.value.state != target && waited < timeoutMs) {
            delay(40L)
            waited += 40L
        }
        assertEquals("Expected state $target but was ${engine.snapshot.value.state}", target, engine.snapshot.value.state)
    }

    @Test
    fun incomingAnsweredCallHungUpWithImmediateResetToIdleStillEmitsCompletedEvent() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tA = RnsTransport(scope = scope)
        val tB = RnsTransport(scope = scope)
        val pA = MemoryPipeIface("pipe_a")
        val pB = MemoryPipeIface("pipe_b")
        connectHub(pA, pB)
        tA.registerInterface(pA)
        tB.registerInterface(pB)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val completedA = Collections.synchronizedList(mutableListOf<LxstCompletedCall>())
        val completedB = Collections.synchronizedList(mutableListOf<LxstCompletedCall>())
        val engineA = LxstCallEngine(tA, idA) { true }.apply { onCallCompleted = { completedA += it } }
        val engineB = LxstCallEngine(tB, idB) { true }.apply { onCallCompleted = { completedB += it } }
        bindTelephony(tB, idB, engineB)
        tA.pathTable.rememberIdentity(engineB.telephonyDestHash, idB)

        try {
            val dialJob = scope.launch { engineA.startOutboundCall(engineB.telephonyDestHash, idB) }
            awaitState(engineB, LxstCallEngine.CallState.INCOMING_RINGING)
            delay(100L)
            assertTrue(engineB.answerIncomingCall())
            awaitState(engineA, LxstCallEngine.CallState.ACTIVE)
            delay(150L)

            // Regression: immediate hangup() + resetToIdle() conflates StateFlow ENDED -> IDLE
            engineB.hangup()
            engineB.resetToIdle()
            delay(250L)

            assertEquals("Receiver must still emit exactly 1 completed call", 1, completedB.size)
            val recB = completedB.single()
            assertEquals(idA.hexHash, recB.peerIdentityHex)
            assertTrue(recB.incoming)
            assertTrue(recB.answered)
            assertTrue(recB.answeredAtMs > 0L)
            assertTrue(recB.endedAtMs >= recB.answeredAtMs)
            assertEquals("HANGUP", recB.reason)

            assertEquals("Caller must also emit 1 completed call", 1, completedA.size)
            val recA = completedA.single()
            assertEquals(idB.hexHash, recA.peerIdentityHex)
            assertFalse(recA.incoming)
            assertTrue(recA.answered)
            assertEquals("REMOTE_HANGUP", recA.reason)

            dialJob.cancel()
        } finally {
            tA.shutdown()
            tB.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun incomingDeclinedAndCallerCancelledCallsEmitUnansweredMissedEvents() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tA = RnsTransport(scope = scope)
        val tB = RnsTransport(scope = scope)
        val pA = MemoryPipeIface("pipe_a")
        val pB = MemoryPipeIface("pipe_b")
        connectHub(pA, pB)
        tA.registerInterface(pA)
        tB.registerInterface(pB)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val completedB = Collections.synchronizedList(mutableListOf<LxstCompletedCall>())
        val engineA = LxstCallEngine(tA, idA) { true }
        val engineB = LxstCallEngine(tB, idB) { true }.apply { onCallCompleted = { completedB += it } }
        bindTelephony(tB, idB, engineB)
        tA.pathTable.rememberIdentity(engineB.telephonyDestHash, idB)

        try {
            // 1. Declined by receiver without answering
            val dial1 = scope.launch { engineA.startOutboundCall(engineB.telephonyDestHash, idB) }
            awaitState(engineB, LxstCallEngine.CallState.INCOMING_RINGING)
            engineB.hangup()
            engineB.resetToIdle()
            delay(200L)
            dial1.cancel()
            engineA.hangup()
            engineA.resetToIdle()

            assertEquals(1, completedB.size)
            assertTrue(completedB[0].incoming)
            assertFalse(completedB[0].answered)
            assertEquals(0L, completedB[0].answeredAtMs)
            assertEquals(idA.hexHash, completedB[0].peerIdentityHex)

            // 2. Cancelled by caller before receiver answers
            val dial2 = scope.launch { engineA.startOutboundCall(engineB.telephonyDestHash, idB) }
            awaitState(engineB, LxstCallEngine.CallState.INCOMING_RINGING)
            engineA.hangup()
            awaitState(engineB, LxstCallEngine.CallState.ENDED)
            delay(100L)
            dial2.cancel()

            assertEquals(2, completedB.size)
            assertTrue(completedB[1].incoming)
            assertFalse(completedB[1].answered)
            assertEquals("REMOTE_HANGUP", completedB[1].reason)
        } finally {
            tA.shutdown()
            tB.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun busyAllowedCallerEmitsMissedBusyEventWhileBlockedCallerEmitsNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tA = RnsTransport(scope = scope)
        val tB = RnsTransport(scope = scope)
        val tC = RnsTransport(scope = scope)
        val tD = RnsTransport(scope = scope)
        val pA = MemoryPipeIface("pipe_a")
        val pB = MemoryPipeIface("pipe_b")
        val pC = MemoryPipeIface("pipe_c")
        val pD = MemoryPipeIface("pipe_d")
        connectHub(pA, pB, pC, pD)
        tA.registerInterface(pA); tB.registerInterface(pB); tC.registerInterface(pC); tD.registerInterface(pD)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val idC = RnsIdentity.generate()
        val idD = RnsIdentity.generate()
        val completedB = Collections.synchronizedList(mutableListOf<LxstCompletedCall>())
        val engineA = LxstCallEngine(tA, idA) { true }
        val engineC = LxstCallEngine(tC, idC) { true }
        val engineD = LxstCallEngine(tD, idD) { true }
        val engineB = LxstCallEngine(tB, idB) { callerHex -> callerHex != idD.hexHash }.apply {
            onCallCompleted = { completedB += it }
        }
        bindTelephony(tB, idB, engineB)
        tA.pathTable.rememberIdentity(engineB.telephonyDestHash, idB)
        tC.pathTable.rememberIdentity(engineB.telephonyDestHash, idB)
        tD.pathTable.rememberIdentity(engineB.telephonyDestHash, idB)

        try {
            // 1. Blocked caller D dialing idle B -> rejected by firewall, NO history entry
            val dialD = scope.launch { engineD.startOutboundCall(engineB.telephonyDestHash, idB) }
            awaitState(engineD, LxstCallEngine.CallState.ENDED)
            delay(100L)
            assertEquals(0, completedB.size)

            // 2. Concurrent allowed callers A & C race: both links establish while B is still idle,
            // A claims incoming call first, then C's identification hits !tryClaimIncomingCall -> BUSY missed entry
            val linkA = RnsLink.createOutbound(tA, engineB.telephonyDestHash, idB)
            val linkC = RnsLink.createOutbound(tC, engineB.telephonyDestHash, idB)
            assertTrue(linkA.establish(timeoutMs = 3_000L))
            assertTrue(linkC.establish(timeoutMs = 3_000L))
            delay(100L)

            assertTrue(linkA.identify(idA))
            awaitState(engineB, LxstCallEngine.CallState.INCOMING_RINGING)
            assertTrue(linkC.identify(idC))
            delay(150L)

            assertEquals(1, completedB.size)
            assertEquals(idC.hexHash, completedB[0].peerIdentityHex)
            assertTrue(completedB[0].incoming)
            assertFalse(completedB[0].answered)
            assertEquals("BUSY", completedB[0].reason)

            engineB.hangup()
            engineB.resetToIdle()
            dialD.cancel()
        } finally {
            tA.shutdown(); tB.shutdown(); tC.shutdown(); tD.shutdown()
            scope.cancel()
        }
    }
}
