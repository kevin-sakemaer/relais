package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxmfTypingCodecTest {

    @Test
    fun encodeAndDecodeAllTypingActivitiesAndClampTtl() {
        for (activity in LxmfTypingCodec.TypingActivity.entries) {
            val encoded = LxmfTypingCodec.encodeTypingFields(activity, ttlMs = 500L)
            assertTrue(LxmfReadReceiptCodec.hasReadReceiptCapability(encoded))
            assertTrue(LxmfReadReceiptCodec.hasTypingIndicatorCapability(encoded))
            assertEquals(LxmfConstants.CAP_DEFAULT_MASK, LxmfReadReceiptCodec.decodeCapabilitiesMask(encoded))

            val decoded = LxmfTypingCodec.decodeTypingIndicator(encoded)
            assertNotNull(decoded)
            assertEquals(activity, decoded!!.activity)
            assertEquals(LxmfTypingCodec.MIN_TTL_MS, decoded.ttlMs)
        }

        val maxClamped = LxmfTypingCodec.decodeTypingIndicator(
            LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.VOICE, ttlMs = 99_000L),
        )
        assertEquals(LxmfTypingCodec.TypingActivity.VOICE, maxClamped!!.activity)
        assertEquals(LxmfTypingCodec.MAX_TTL_MS, maxClamped.ttlMs)

        // Malformed or absent typing fields fail closed
        assertNull(LxmfTypingCodec.decodeTypingIndicator(emptyMap()))
        assertNull(LxmfTypingCodec.decodeTypingIndicator(mapOf(LxmfConstants.FIELD_TYPING_INDICATOR to "invalid")))
        assertNull(
            LxmfTypingCodec.decodeTypingIndicator(
                mapOf(LxmfConstants.FIELD_TYPING_INDICATOR to mapOf(LxmfConstants.TYPING_ACTION to 99)),
            ),
        )
        // Missing TTL uses default
        val defaultTtl = LxmfTypingCodec.decodeTypingIndicator(
            mapOf(LxmfConstants.FIELD_TYPING_INDICATOR to mapOf(LxmfConstants.TYPING_ACTION.toString() to 1)),
        )
        assertEquals(LxmfTypingCodec.TypingActivity.TEXT, defaultTtl!!.activity)
        assertEquals(LxmfTypingCodec.DEFAULT_TTL_MS, defaultTtl.ttlMs)
    }

    @Test
    fun fullOpportunisticWireRoundTripFitsInSinglePacketAndCarriesTypingIndicator() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val senderDest = RnsDestination.destinationHash(sender, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val recipientDest = RnsDestination.destinationHash(recipient, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val fields = LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT)
        val packed = LxmfCodec.packDirect(
            LxmfMessage(
                destinationHash = recipientDest,
                sourceHash = senderDest,
                timestampSeconds = 1_734_200_000.0,
                title = "",
                content = "",
                fields = fields,
            ),
            sender,
        )
        assertTrue("Typing opportunisticSize=${packed.opportunisticSize}B must be <= 300B", packed.opportunisticSize <= 300)

        val unpacked = LxmfCodec.unpackOpportunistic(recipientDest, packed.opportunisticBytes) { sender }
        assertNotNull(unpacked)
        assertTrue(unpacked!!.signatureValid)
        assertTrue(LxmfReadReceiptCodec.hasTypingIndicatorCapability(unpacked.fields))
        assertTrue(LxmfReadReceiptCodec.hasReadReceiptCapability(unpacked.fields))
        val decoded = LxmfTypingCodec.decodeTypingIndicator(unpacked.fields)
        assertEquals(LxmfTypingCodec.TypingActivity.TEXT, decoded?.activity)
        assertEquals(LxmfTypingCodec.DEFAULT_TTL_MS, decoded?.ttlMs)

        // Third-party plain message has no typing capability
        val plain = LxmfCodec.unpackDirect(
            LxmfCodec.packDirect(
                LxmfMessage(recipientDest, senderDest, 1_734_200_001.0, "", "hi"),
                sender,
            ).fullBytes,
        ) { sender }!!
        assertFalse(LxmfReadReceiptCodec.hasTypingIndicatorCapability(plain.fields))
        assertNull(LxmfTypingCodec.decodeTypingIndicator(plain.fields))
    }
}
