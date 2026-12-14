package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the breaking LXMF 1.3.2 field alignment in Relais 0.4.0:
 * - Official LXMF 1.3.2 constants (`0x0D..0x0E`, `0x41..0x42`, `0xFB..0xFF`) are preserved.
 * - Relais extension fields live strictly in `0x5201..0x5206` (> 0x80).
 * - Legacy 0x41..0x46 Relais payloads are rejected cleanly (zero legacy fallback).
 * - Opportunistic read receipts & typing indicators still fit inside MTU bounds (`<= 300B` payload / `<= 500B` wire).
 */
class LxmfFieldAlignmentBreakingMigrationTest {

    @Test
    fun officialLxmf132ConstantsMatchUpstreamAndRelaisFieldsStayOutsideReservedRange() {
        assertEquals(0x0D, LxmfConstants.FIELD_EVENT)
        assertEquals(0x0E, LxmfConstants.FIELD_RNR_REFS)
        assertEquals(0x41, LxmfConstants.FIELD_COMMENT)
        assertEquals(0x00, LxmfConstants.COMMENT_FOR)
        assertEquals(0x42, LxmfConstants.FIELD_CONTINUATION)
        assertEquals(0x00, LxmfConstants.CONTINUATION_OF)
        assertEquals(0xFB, LxmfConstants.FIELD_CUSTOM_TYPE)
        assertEquals(0xFC, LxmfConstants.FIELD_CUSTOM_DATA)
        assertEquals(0xFD, LxmfConstants.FIELD_CUSTOM_META)
        assertEquals(0xFE, LxmfConstants.FIELD_NON_SPECIFIC)
        assertEquals(0xFF, LxmfConstants.FIELD_DEBUG)

        val relaisFields = listOf(
            LxmfConstants.FIELD_READ_RECEIPT,
            LxmfConstants.FIELD_CONTACT_CARD,
            LxmfConstants.FIELD_CLIENT_CAPABILITIES,
            LxmfConstants.FIELD_LOCATION_PIN,
            LxmfConstants.FIELD_REACTION_REMOVE,
            LxmfConstants.FIELD_TYPING_INDICATOR,
        )
        assertEquals(listOf(0x5201, 0x5202, 0x5203, 0x5204, 0x5205, 0x5206), relaisFields)
        assertEquals(6, relaisFields.distinct().size)
        for (k in relaisFields) {
            assertTrue("Relais field 0x${k.toString(16)} must stay strictly > 0x80", k > 0x80)
        }
    }

    @Test
    fun codecsEmitOnly0x5201PlusAndRejectLegacy0x41To0x46Payloads() {
        val targetHex = "ab".repeat(32)
        val peerHex = "cd".repeat(16)

        val rrFields = LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(targetHex), 1_750_000_000_000L)
        assertTrue(rrFields.containsKey(0x5201))
        assertTrue(rrFields.containsKey(0x5203))
        assertTrue((0x41..0x46).none { rrFields.containsKey(it) })

        val cardFields = LxmfContactCardCodec.encodeFields(
            LxmfContactCardCodec.ContactCardPayload(peerHex, "Colibri", null, "hi"),
        )
        assertTrue(cardFields.containsKey(0x5202))
        assertTrue((0x41..0x46).none { cardFields.containsKey(it) })

        val pinFields = mapOf<Int, Any?>(LxmfConstants.FIELD_LOCATION_PIN to 1)
        assertTrue(pinFields.containsKey(0x5204))
        assertTrue((0x41..0x46).none { pinFields.containsKey(it) })
        assertTrue(LxmfTelemetryCodec.isExplicitLocationPin(pinFields))

        val rmFields = LxmfInteractionCodec.encodeReactionFields(targetHex, "👍", remove = true)
        assertTrue(rmFields.containsKey(0x5205))
        assertTrue((0x41..0x46).none { rmFields.containsKey(it) })

        val typFields = LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT)
        assertTrue(typFields.containsKey(0x5206))
        assertTrue(typFields.containsKey(0x5203))
        assertTrue((0x41..0x46).none { typFields.containsKey(it) })

        // Strict breaking migration: legacy 0x41..0x46 keys are NOT decoded as Relais extensions
        val legacyPayloadMap = mapOf<Int, Any?>(
            0x41 to rrFields[0x5201],
            0x42 to cardFields[0x5202],
            0x43 to LxmfConstants.CAP_DEFAULT_MASK,
            0x44 to pinFields[0x5204],
            0x45 to rmFields[0x5205],
            0x46 to typFields[0x5206],
        )
        assertNull(LxmfReadReceiptCodec.decodeReadReceipt(legacyPayloadMap))
        assertNull(LxmfContactCardCodec.decode(legacyPayloadMap, ""))
        assertEquals(0, LxmfReadReceiptCodec.decodeCapabilitiesMask(legacyPayloadMap))
        assertTrue(!LxmfTelemetryCodec.isExplicitLocationPin(legacyPayloadMap))
        assertNull(LxmfInteractionCodec.decodeReaction(legacyPayloadMap))
        assertNull(LxmfTypingCodec.decodeTypingIndicator(legacyPayloadMap))
    }

    @Test
    fun officialCommentAndContinuationDecodeBinaryAndHexHashes() {
        val hashHex = "0123456789abcdef".repeat(4)
        val hashBytes = RelaisCryptoPrimitives.hexToBytes(hashHex)

        val commentBinary = LxmfInteractionCodec.decodeComment(
            mapOf(LxmfConstants.FIELD_COMMENT to mapOf(LxmfConstants.COMMENT_FOR to hashBytes)),
        )
        assertNotNull(commentBinary)
        assertEquals(hashHex, commentBinary!!.targetMessageHashHex)

        val contHex = LxmfInteractionCodec.decodeContinuation(
            mapOf(LxmfConstants.FIELD_CONTINUATION to mapOf("of" to hashHex)),
        )
        assertNotNull(contHex)
        assertEquals(hashHex, contHex!!.parentMessageHashHex)
    }

    @Test
    fun fiveReadReceiptsAndTypingIndicatorStayWithinOpportunisticMtuBudget() {
        val sender = RnsIdentity.generate()
        val recipient = RnsIdentity.generate()
        val srcHash = RnsDestination.destinationHash(sender, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val dstHash = RnsDestination.destinationHash(recipient, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val fiveHashes = (1..5).map { idx -> "%02x".format(idx).repeat(32) }
        val rrMsg = LxmfMessage(
            destinationHash = dstHash,
            sourceHash = srcHash,
            timestampSeconds = 1_750_000_000.0,
            title = "",
            content = "",
            fields = LxmfReadReceiptCodec.encodeReadReceiptFields(fiveHashes, 1_750_000_000_000L),
        )
        val packedRr = LxmfCodec.packDirect(rrMsg, sender)
        assertTrue("5 read receipts opportunistic size=${packedRr.opportunisticSize} must fit <= 300B", packedRr.opportunisticSize <= 300)
        val encRr = recipient.encrypt(packedRr.opportunisticBytes)
        assertTrue("Encrypted packet=${encRr.size + RnsConstants.HEADER_MINSIZE} must fit MTU=500", encRr.size + RnsConstants.HEADER_MINSIZE <= RnsConstants.MTU)

        val typMsg = LxmfMessage(
            destinationHash = dstHash,
            sourceHash = srcHash,
            timestampSeconds = 1_750_000_000.0,
            title = "",
            content = "",
            fields = LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.VOICE),
        )
        val packedTyp = LxmfCodec.packDirect(typMsg, sender)
        assertTrue("Typing opportunistic size=${packedTyp.opportunisticSize} must fit <= 300B", packedTyp.opportunisticSize <= 300)
        val encTyp = recipient.encrypt(packedTyp.opportunisticBytes)
        assertTrue("Encrypted typing packet must fit MTU=500", encTyp.size + RnsConstants.HEADER_MINSIZE <= RnsConstants.MTU)
    }
}
