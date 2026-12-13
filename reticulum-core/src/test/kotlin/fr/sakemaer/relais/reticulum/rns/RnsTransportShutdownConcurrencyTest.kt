package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class RnsTransportShutdownConcurrencyTest {

    private class DummyInterface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 1_000_000L
        override val isOnline: Boolean = true
        override val txBytes: Long = 0L
        override val rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>()
        override val incomingFrames: Flow<ByteArray> = flow.asSharedFlow()
        override suspend fun start() {}
        override suspend fun stop() {}
        override suspend fun sendFrame(frame: ByteArray): Boolean = true
    }

    @Test
    fun shutdownAndGetRegisteredInterfacesDoNotThrowUnderConcurrentMutation() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            repeat(25) { round ->
                val transport = RnsTransport()
                val iface = DummyInterface("dummy-$round")
                transport.registerInterface(iface)

                val peerId = RnsIdentity.generate()
                val destHash = RnsDestination.destinationHash(peerId, "lxst", "telephony")
                transport.pathTable.rememberIdentity(destHash, peerId)
                repeat(12) {
                    val link = RnsLink.createOutbound(transport, destHash, peerId)
                    transport.registerLink(link)
                }

                val stopFlag = AtomicBoolean(false)
                val ready = CountDownLatch(2)
                val done = CountDownLatch(2)

                pool.execute {
                    ready.countDown()
                    while (!stopFlag.get()) {
                        val extra = RnsLink.createOutbound(transport, destHash, peerId)
                        transport.registerLink(extra)
                        transport.unregisterLink(extra.linkId)
                    }
                    done.countDown()
                }
                pool.execute {
                    ready.countDown()
                    while (!stopFlag.get()) {
                        assertTrue(transport.getRegisteredInterfaces().size <= 1)
                    }
                    done.countDown()
                }

                assertTrue(ready.await(5, TimeUnit.SECONDS))
                transport.shutdown()
                stopFlag.set(true)
                assertTrue(done.await(5, TimeUnit.SECONDS))
                peerId.wipe()
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
