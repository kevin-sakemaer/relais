package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundRecoveryPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundRecoveryPolicy.RecoveryAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OutboundRecoveryPolicyTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun recoveryPolicyDecidesDeliveredRequeueOrFailedCorrectly() {
        val now = 2_000_000L
        assertEquals(3, RecoveryAction.entries.size)
        assertEquals(15 * 60_000L, OutboundRecoveryPolicy.MAX_AUTO_RETRY_AGE_MS)

        assertEquals(
            RecoveryAction.MARK_DELIVERED,
            OutboundRecoveryPolicy.decideOrphanSendingAction(
                timestampMs = now - 60_000L,
                nowMs = now,
                isSelfNote = true,
                hasAttachment = false,
                attachmentExists = false,
            ),
        )
        assertEquals(
            RecoveryAction.MARK_FAILED,
            OutboundRecoveryPolicy.decideOrphanSendingAction(
                timestampMs = now - 60_000L,
                nowMs = now,
                isSelfNote = false,
                hasAttachment = true,
                attachmentExists = false,
            ),
        )
        assertEquals(
            RecoveryAction.REQUEUE,
            OutboundRecoveryPolicy.decideOrphanSendingAction(
                timestampMs = now,
                nowMs = now,
                isSelfNote = false,
                hasAttachment = true,
                attachmentExists = true,
            ),
        )
        assertEquals(
            RecoveryAction.REQUEUE,
            OutboundRecoveryPolicy.decideOrphanSendingAction(
                timestampMs = now - OutboundRecoveryPolicy.MAX_AUTO_RETRY_AGE_MS,
                nowMs = now,
                isSelfNote = false,
                hasAttachment = false,
                attachmentExists = false,
            ),
        )
        assertEquals(
            RecoveryAction.MARK_FAILED,
            OutboundRecoveryPolicy.decideOrphanSendingAction(
                timestampMs = now - OutboundRecoveryPolicy.MAX_AUTO_RETRY_AGE_MS - 1L,
                nowMs = now,
                isSelfNote = false,
                hasAttachment = true,
                attachmentExists = true,
            ),
        )
        assertEquals(
            RecoveryAction.MARK_FAILED,
            OutboundRecoveryPolicy.decideOrphanSendingAction(
                timestampMs = now + 10_000L,
                nowMs = now,
                isSelfNote = false,
                hasAttachment = false,
                attachmentExists = false,
            ),
        )
    }

    @Test
    fun startupRecoveryWiringInvariantsHoldAcrossDaoServiceAndCoordinator() {
        val root = findRepoRoot()
        val daoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/db/MessagesAndQueueDao.kt").readText()
        val recSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundRecovery.kt").readText()
        val dispSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundDispatcher.kt").readText()
        val coordSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeEngineCoordinator.kt").readText()

        assertTrue(daoSrc.contains("fun listOrphanSendingMessages()"))
        assertTrue(recSrc.contains("OutboundRecoveryPolicy.decideOrphanSendingAction("))
        assertTrue(dispSrc.contains("fun recoverOrphanedSending("))
        assertTrue(coordSrc.contains("outboundDispatcher.recoverOrphanedSending("))
    }
}
