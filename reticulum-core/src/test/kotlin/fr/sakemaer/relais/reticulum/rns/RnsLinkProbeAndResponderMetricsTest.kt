package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class RnsLinkProbeAndResponderMetricsTest {

    private class MemoryCableInterface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 10_000_000L
        var peer: MemoryCableInterface? = null
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override val txBytes: Long get() = 0L
        override val rxBytes: Long get() = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = flow.asSharedFlow()
        override suspend fun start() = Unit
        override suspend fun stop() { online.set(false) }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!online.get()) return false
            return peer?.flow?.tryEmit(frame) == true
        }
    }

    @Test
    fun probeRecordsInitiatorAndResponderMetricsViaIdentifyAndUntrustedSkipsIdentify() = runBlocking {
        val a = MemoryCableInterface("tcp_a")
        val b = MemoryCableInterface("tcp_b")
        a.peer = b; b.peer = a
        val tA = RnsTransport(); val tB = RnsTransport()
        tA.registerInterface(a); tB.registerInterface(b)

        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val aliceDest = RnsDestination.destinationHash(alice, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val bobDest = RnsDestination.destinationHash(bob, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val aliceHex = RelaisCryptoPrimitives.toHexLower(aliceDest)
        val bobHex = RelaisCryptoPrimitives.toHexLower(bobDest)

        val dir = Files.createTempDirectory("relais_probe_rns_").toFile()
        val routerA = LxmfRouter(tA, alice, "Alice").apply { spoolDir = File(dir, "a").apply { mkdirs() }; start() }
        val routerB = LxmfRouter(tB, bob, "Bob").apply { spoolDir = File(dir, "b").apply { mkdirs() }; start() }
        try {
            val waitBob = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
            routerB.announce()
            withTimeout(3_000L) { waitBob.await() }

            val waitAlice = async(start = CoroutineStart.UNDISPATCHED) { tB.announces.first() }
            routerA.announce()
            withTimeout(3_000L) { waitAlice.await() }

            val coordinator = RnsLinkProbeCoordinator()
            // Concurrent probes deduplicate and record metrics on both initiator (tA) and responder (tB via LINKIDENTIFY)
            val d1 = async { coordinator.probePeerLink(tA, bobDest, localIdentityForIdentify = alice, timeoutMs = 4_000L) }
            val d2 = async { coordinator.probePeerLink(tA, bobDest, localIdentityForIdentify = alice, timeoutMs = 4_000L) }
            val m1 = d1.await()
            val m2 = d2.await()
            assertNotNull(m1)
            assertNotNull(m2)
            assertEquals(RnsConstants.MAX_LINK_MTU, m1!!.negotiatedMtu)
            withTimeout(3_000L) {
                while (tB.linkMetrics.get(aliceHex) == null) delay(20)
            }
            assertEquals(RnsConstants.MAX_LINK_MTU, tB.linkMetrics.get(aliceHex)!!.negotiatedMtu)
            assertTrue(coordinator.lastAttemptMs(bobHex) > 0L)

            // Untrusted probe (localIdentityForIdentify = null): initiator records metrics, responder does not receive LINKIDENTIFY
            tA.linkMetrics.clear()
            tB.linkMetrics.clear()
            val anon = coordinator.probePeerLink(tA, bobDest, localIdentityForIdentify = null, timeoutMs = 4_000L)
            assertNotNull(anon)
            delay(120L)
            assertNull(tB.linkMetrics.get(aliceHex))

            // Even without LINKIDENTIFY, sending a direct LXMF message (> 300B to use a RnsLink) records responder metrics
            val bigText = "Hello ".repeat(80)
            val waitMsg = async(start = CoroutineStart.UNDISPATCHED) { routerB.inboundMessages.first() }
            val sendRes = routerA.sendMessage(bobDest, content = bigText, preferDirectLink = true)
            assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, sendRes.outcome)
            withTimeout(5_000L) { waitMsg.await() }
            assertNotNull(tB.linkMetrics.get(aliceHex))
        } finally {
            routerA.stop(); routerB.stop()
            tA.shutdown(); tB.shutdown()
            dir.deleteRecursively()
        }
    }
}
