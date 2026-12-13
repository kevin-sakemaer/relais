package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxmfReadReceiptCodecTest {

    @Test
    fun capabilityEncodingAndDecodingDistinguishesRelaisAndThirdPartyClients() {
        val emptyFields = emptyMap<Int, Any?>()
        assertFalse(LxmfReadReceiptCodec.hasReadReceiptCapability(emptyFields))
        assertEquals(0, LxmfReadReceiptCodec.decodeCapabilitiesMask(emptyFields))

        val capFields = LxmfReadReceiptCodec.encodeCapabilityFields()
        assertTrue(LxmfReadReceiptCodec.hasReadReceiptCapability(capFields))
        assertEquals(LxmfConstants.CAP_READ_RECEIPTS, LxmfReadReceiptCodec.decodeCapabilitiesMask(capFields))
    }

    @Test
    fun encodeAndDecodeDeduplicatesAndEnforcesMaxBatchSize() {
        val h1 = "01".repeat(32)
        val hashes = listOf(h1, h1.uppercase(), "invalid", "02".repeat(32), "03".repeat(32), "04".repeat(32), "05".repeat(32), "06".repeat(32), "07".repeat(32))
        val encoded = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, 1_733_000_123_456L)
        assertTrue(LxmfReadReceiptCodec.hasReadReceiptCapability(encoded))

        val decoded = LxmfReadReceiptCodec.decodeReadReceipt(encoded)
        assertNotNull(decoded)
        assertEquals(LxmfReadReceiptCodec.MAX_BATCH_HASHES, decoded!!.targetMessageHashes.size)
        assertEquals(h1, decoded.targetMessageHashes.first())
        assertEquals(1_733_000_123_456L, decoded.readAtMs)

        assertTrue(LxmfReadReceiptCodec.encodeReadReceiptFields(listOf("bad"), 1_733_000_000_000L).isEmpty())
    }

    @Test
    fun fullLxmfWireRoundTripPreservesReadReceiptAndCapability() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val senderDest = RnsDestination.destinationHash(sender, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val recipientDest = RnsDestination.destinationHash(recipient, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val targetA = "ab".repeat(32)
        val targetB = "cd".repeat(32)
        val readAt = 1_733_999_888_777L

        val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(targetA, targetB), readAt)
        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = recipientDest,
                sourceHash = senderDest,
                timestampSeconds = 1_733_999_889.0,
                title = "",
                content = "",
                fields = fields,
            ),
            sender,
        )
        val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { sender }
        assertNotNull(unpacked)
        assertTrue(unpacked!!.signatureValid)
        assertTrue(LxmfReadReceiptCodec.hasReadReceiptCapability(unpacked.fields))

        val decoded = LxmfReadReceiptCodec.decodeReadReceipt(unpacked.fields)
        assertNotNull(decoded)
        assertEquals(listOf(targetA, targetB), decoded!!.targetMessageHashes)
        assertEquals(readAt, decoded.readAtMs)

        // Plain third-party LXMF message without extension fields
        val plainPacked = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = recipientDest,
                sourceHash = senderDest,
                timestampSeconds = 1_733_999_890.0,
                title = "",
                content = "Hello from Sideband",
                fields = emptyMap(),
            ),
            sender,
        )
        val plainUnpacked = LxmfCodec.unpackDirect(plainPacked.fullBytes) { sender }!!
        assertFalse(LxmfReadReceiptCodec.hasReadReceiptCapability(plainUnpacked.fields))
        assertNull(LxmfReadReceiptCodec.decodeReadReceipt(plainUnpacked.fields))
    }
}
