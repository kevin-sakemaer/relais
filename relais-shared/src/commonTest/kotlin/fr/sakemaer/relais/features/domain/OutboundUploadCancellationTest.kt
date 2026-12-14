package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.MessageUploadPolicy
import fr.sakemaer.relais.features.messaging.domain.UploadProgressDisplay
import fr.sakemaer.relais.shared.core.OutboundTransferRegistry
import fr.sakemaer.relais.shared.core.UploadCancelledException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutboundUploadCancellationTest {

    @Test
    fun messageUploadPolicyCoversDisplayAndCancelEligibility() {
        assertNull(MessageUploadPolicy.resolveUploadDisplay(isOutgoing = false, hasAttachment = true, isTrackedActive = true, trackedFraction = 0.5f))
        assertNull(MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = false, isTrackedActive = true, trackedFraction = 0.5f))
        assertNull(MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = false, trackedFraction = 0.5f))

        assertEquals(
            UploadProgressDisplay(fraction = null, percent = null),
            MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = true, trackedFraction = null),
        )
        assertEquals(
            UploadProgressDisplay(fraction = 0.42f, percent = 42),
            MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = true, trackedFraction = 0.42f),
        )

        assertFalse(MessageUploadPolicy.canCancelUpload(isOutgoing = false, hasAttachment = true, isTrackedActive = true, isSendingOrQueued = true))
        assertFalse(MessageUploadPolicy.canCancelUpload(isOutgoing = true, hasAttachment = false, isTrackedActive = true, isSendingOrQueued = true))
        assertFalse(MessageUploadPolicy.canCancelUpload(isOutgoing = true, hasAttachment = true, isTrackedActive = false, isSendingOrQueued = false))
        assertTrue(MessageUploadPolicy.canCancelUpload(isOutgoing = true, hasAttachment = true, isTrackedActive = true, isSendingOrQueued = false))
        assertTrue(MessageUploadPolicy.canCancelUpload(isOutgoing = true, hasAttachment = true, isTrackedActive = false, isSendingOrQueued = true))

        assertFalse(MessageUploadPolicy.canRetryFailedMessage(isOutgoing = false, isFailed = true))
        assertFalse(MessageUploadPolicy.canRetryFailedMessage(isOutgoing = true, isFailed = false))
        assertFalse(MessageUploadPolicy.canRetryFailedMessage(isOutgoing = false, isFailed = false))
        assertTrue(MessageUploadPolicy.canRetryFailedMessage(isOutgoing = true, isFailed = true))
    }

    @Test
    fun registryCancelsInFlightWorkRejectsLateProgressAndPreCancelledRuns() = runBlocking {
        val registry = OutboundTransferRegistry()
        val normal = registry.runCancellable("msg-ok") { 42 }
        assertEquals(42, normal)

        val started = CompletableDeferred<Unit>()
        val deferred = async {
            registry.runCancellable("msg-cancel") {
                registry.setProgress("msg-cancel", 0.35f)
                started.complete(Unit)
                delay(10_000L)
            }
        }
        started.await()
        assertEquals(0.35f, registry.snapshotProgress()["msg-cancel"])
        assertTrue(registry.cancel("msg-cancel"))
        assertTrue(registry.isCancelled("msg-cancel"))
        assertNull(registry.snapshotProgress()["msg-cancel"])

        // Late progress callback after cancel must not reappear
        registry.setProgress("msg-cancel", 0.75f)
        assertNull(registry.snapshotProgress()["msg-cancel"])

        var cancelled = false
        try {
            deferred.await()
        } catch (_: UploadCancelledException) {
            cancelled = true
        }
        assertTrue(cancelled)

        // Running with an already cancelled hash fails fast
        var preCancelled = false
        try {
            registry.runCancellable("msg-cancel") { "never" }
        } catch (_: UploadCancelledException) {
            preCancelled = true
        }
        assertTrue(preCancelled)

        registry.clearCancelled("msg-cancel")
        assertFalse(registry.isCancelled("msg-cancel"))
        assertEquals("retried", registry.runCancellable("msg-cancel") { "retried" })

        registry.setProgress("msg-clear", 1.5f)
        assertEquals(1.0f, registry.snapshotProgress()["msg-clear"])
        registry.clearProgress("msg-clear")
        assertNull(registry.snapshotProgress()["msg-clear"])
    }
}
