package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.rns.RnsStamps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class RnsStampCancellationTest {

    @Test
    fun generateStampCancelsPromptlyOnCoroutineCancellation() = runBlocking {
        val material = ByteArray(32) { 1 }
        val job = launch(Dispatchers.IO) {
            RnsStamps.generateStamp(material = material, targetCost = 36.0, timeoutMs = 30_000L)
        }
        delay(80L)
        val t0 = System.currentTimeMillis()
        job.cancel()
        job.join()
        val elapsedMs = System.currentTimeMillis() - t0
        assertTrue("Expected prompt stamp cancellation, took ${elapsedMs}ms", elapsedMs < 1_500L)
        assertTrue(job.isCancelled)
    }

    @Test
    fun generateStampedKeyCancelsPromptlyOnCoroutineCancellation() = runBlocking {
        val material = ByteArray(32) { 2 }
        val job = launch(Dispatchers.IO) {
            RnsStamps.generateStampedKey(material = material, targetCost = 24.0, timeoutMs = 30_000L)
        }
        delay(80L)
        val t0 = System.currentTimeMillis()
        job.cancel()
        job.join()
        val elapsedMs = System.currentTimeMillis() - t0
        assertTrue("Expected prompt key-stamp cancellation, took ${elapsedMs}ms", elapsedMs < 1_500L)
        assertTrue(job.isCancelled)
    }
}
