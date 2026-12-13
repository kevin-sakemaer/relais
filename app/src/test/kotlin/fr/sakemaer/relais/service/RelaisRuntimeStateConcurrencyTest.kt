package fr.sakemaer.relais.service

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RelaisRuntimeStateConcurrencyTest {

    @Test
    fun concurrentUpdatesNeverLoseStateTransitions() {
        val initialSeq = RelaisRuntimeState.snapshot.value.inboundMessageSeq
        val threads = 8
        val iterationsPerThread = 500
        val startGate = CountDownLatch(1)
        val doneLatch = CountDownLatch(threads)
        val pool = Executors.newFixedThreadPool(threads)

        try {
            repeat(threads) {
                pool.execute {
                    startGate.await()
                    repeat(iterationsPerThread) {
                        RelaisRuntimeState.recordInboundMessagePulse()
                    }
                    doneLatch.countDown()
                }
            }
            startGate.countDown()
            assertEquals(true, doneLatch.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        val finalSeq = RelaisRuntimeState.snapshot.value.inboundMessageSeq
        assertEquals(threads * iterationsPerThread.toLong(), finalSeq - initialSeq)
    }
}
