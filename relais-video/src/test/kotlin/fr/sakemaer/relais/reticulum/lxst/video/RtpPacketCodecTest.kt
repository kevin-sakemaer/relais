package fr.sakemaer.relais.reticulum.lxst.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RtpPacketCodecTest {

    @Test
    fun roundTripPreservesHeaderAndPayload() {
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6)
        val pkt = RtpPacketCodec.RtpPacket(
            marker = true,
            payloadType = 97,
            sequenceNumber = 65_534,
            timestamp = 0x89AB_CDEFL,
            ssrc = 0x1234_5678,
            payload = payload,
        )
        val encoded = RtpPacketCodec.encode(pkt)
        assertEquals(RtpPacketCodec.HEADER_BYTES + payload.size, encoded.size)

        val decoded = RtpPacketCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(pkt, decoded)
        assertTrue(decoded!!.marker)
        assertEquals(97, decoded.payloadType)
        assertEquals(65_534, decoded.sequenceNumber)
        assertEquals(0x89AB_CDEFL, decoded.timestamp)
        assertEquals(0x1234_5678, decoded.ssrc)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun rejectsMalformedOrUnsupportedRtpPackets() {
        assertNull(RtpPacketCodec.decode(ByteArray(11)))
        val badVer = ByteArray(12).apply { this[0] = 0x40.toByte() } // V=1
        assertNull(RtpPacketCodec.decode(badVer))
        val badExt = ByteArray(12).apply { this[0] = 0x90.toByte() } // V=2, X=1
        assertNull(RtpPacketCodec.decode(badExt))
    }

    @Test
    fun sequenceWraparoundDetectsNewerPacketsAcrossBoundary() {
        assertTrue(RtpPacketCodec.isNewerSequence(0, 65_535))
        assertTrue(RtpPacketCodec.isNewerSequence(5, 65_534))
        assertFalse(RtpPacketCodec.isNewerSequence(65_534, 5))
        assertFalse(RtpPacketCodec.isNewerSequence(42, 42))
        assertEquals(2, RtpPacketCodec.seqDelta(0, 65_534))
    }
}
