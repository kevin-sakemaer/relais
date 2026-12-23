package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReadReceiptPropagationCatchUpTest {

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
    fun piggybackedTextMessagesStayWithinOpportunisticMtuBudgetAndRoundTrip() {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val aliceDest = RnsDestination.destinationHash(alice, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val bobDest = RnsDestination.destinationHash(bob, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val candidates = (1..5).map { idx -> "$idx".repeat(64) }
        val replyHash = "aa".repeat(32)

        val cases = listOf(
            Triple("ok", "", ""),
            Triple("Merci pour la reponse rapide!", "", ""),
            Triple("Reponse courte", replyHash, "Citation"),
            Triple("x".repeat(160), "", ""),
        )
        for ((body, rHash, rQuote) in cases) {
            val replyExtra = if (rHash.length == 64) 36 + rQuote.toByteArray(Charsets.UTF_8).size else 0
            val estBase = 108 + body.toByteArray(Charsets.UTF_8).size + replyExtra
            val chosen = ReadReceiptDeliveryPolicy.selectPiggybackHashes(estBase, hasAttachment = false, candidates)
            val fields = LinkedHashMap<Int, Any?>()
            fields.putAll(LxmfReadReceiptCodec.encodeCapabilityFields(LxmfConstants.CAP_DEFAULT_MASK))
            if (rHash.length == 64) fields.putAll(LxmfInteractionCodec.encodeReplyFields(rHash, rQuote))
            if (chosen.isNotEmpty()) {
                fields.putAll(LxmfReadReceiptCodec.encodeReadReceiptFields(chosen, 1_734_500_000_000L))
            }
            val packed = LxmfCodec.packDirect(
                LxmfMessage(bobDest, aliceDest, 1_734_500_000.0, "", body, fields),
                alice,
            )
            assertTrue(
                "bodyLen=${body.length} piggy=${chosen.size} opportunisticSize=${packed.opportunisticSize}B must be <= 300B",
                packed.opportunisticSize <= 300,
            )
            val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { alice }
            assertNotNull(unpacked)
            assertEquals(body, unpacked!!.content)
            if (chosen.isNotEmpty()) {
                assertEquals(chosen, LxmfReadReceiptCodec.decodeReadReceipt(unpacked.fields)?.targetMessageHashes)
            }
        }
    }

    @Test
    fun androidGuardsEnforceDirectConfirmCatchUpPiggybackAndDeliveredOnlyCascade() {
        val root = findRepoRoot()
        val main = File(root, "app/src/main/kotlin/fr/sakemaer/relais")
        val queriesSrc = File(main, "data/db/MessagesReadReceiptQueries.kt").readText()
        val daoSrc = File(main, "data/db/MessagesAndQueueDao.kt").readText()
        val rrDispSrc = File(main, "service/RelaisReadReceiptDispatcher.kt").readText()
        val fieldSrc = File(main, "service/RelaisOutboundFieldBuilder.kt").readText()
        val outDispSrc = File(main, "service/RelaisOutboundDispatcher.kt").readText()
        val coordSrc = File(main, "service/RelaisNodeEngineCoordinator.kt").readText()

        assertTrue(queriesSrc.contains("delivery_state IN ('DELIVERED', 'SENT_DIRECT')"))
        assertFalse(queriesSrc.contains("'SENT_RELAY'"))
        assertTrue(daoSrc.contains("REASON_READ_RECEIPT_DIRECT_CONFIRM"))
        assertTrue(daoSrc.contains("cascadeEarlierDeliveredRead"))
        assertTrue(rrDispSrc.contains("buildReceiptTargetsWithCatchUp"))
        assertTrue(rrDispSrc.contains("shouldEnqueueDirectConfirmAfterPropagation"))
        assertTrue(rrDispSrc.contains("reconcilePiggybackedReceipts"))
        assertTrue(rrDispSrc.contains("DIRECT_CONFIRM_OFFLINE_DEFER_MS"))
        assertTrue(fieldSrc.contains("selectPiggybackHashes"))
        assertTrue(outDispSrc.contains("reconcilePiggybackedReceipts"))
        assertTrue(outDispSrc.contains("flushPendingReadReceiptsIfAny"))
        assertTrue(coordSrc.contains("flushPendingReadReceiptsIfAny"))
    }
}
