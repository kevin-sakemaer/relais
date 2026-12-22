package fr.sakemaer.relais.reticulum.lxst.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Vp8RtpPacketizerTest {

    @Test
    fun packetizesAndReassemblesAcrossDynamicMtuAndDetectsKeyframe() {
        // VP8 bit 0 == 0 indicates keyframe
        val keyFrame = ByteArray(2_600) { i -> ((i * 7) and 0xFF).toByte() }.apply {
            this[0] = 0x10 // bit 0 == 0
        }
        val fragments = Vp8RtpPacketizer.packetize(keyFrame, maxRtpPayloadBytes = 430)
        assertTrue(fragments.size >= 6)
        assertTrue(fragments.last().marker)
        assertFalse(fragments.first().marker)

        val depkt = Vp8RtpPacketizer.Depacketizer()
        var seq = 100
        var assembled: EncodedVideoFrame? = null
        for (frag in fragments) {
            val rtp = RtpPacketCodec.RtpPacket(
                marker = frag.marker,
                payloadType = VideoCodec.VP8.rtpPayloadType,
                sequenceNumber = seq++,
                timestamp = 90_000L,
                ssrc = 1,
                payload = frag.payload,
            )
            val res = depkt.push(rtp)
            assertFalse(res.requestKeyframe)
            if (res.frame != null) assembled = res.frame
        }
        assertNotNull(assembled)
        assertTrue(assembled!!.isKeyFrame)
        assertEquals(VideoCodec.VP8, assembled.codec)
        assertArrayEquals(keyFrame, assembled.data)
    }

    @Test
    fun droppedFragmentDiscardsFrameAndRequestsKeyframe() {
        val interFrame = ByteArray(1_500) { 0x2A }.apply { this[0] = 0x01 } // bit 0 == 1 (interframe)
        val fragments = Vp8RtpPacketizer.packetize(interFrame, maxRtpPayloadBytes = 400)
        assertTrue(fragments.size >= 4)

        val depkt = Vp8RtpPacketizer.Depacketizer()
        // Deliver fragment 0, skip fragment 1, deliver fragment 2
        val r0 = depkt.push(RtpPacketCodec.RtpPacket(false, 96, 10, 180_000L, 1, fragments[0].payload))
        assertNull(r0.frame)
        val r2 = depkt.push(RtpPacketCodec.RtpPacket(fragments[2].marker, 96, 12, 180_000L, 1, fragments[2].payload))
        assertNull(r2.frame)
        assertTrue("Missing packet must trigger PLI keyframe request", r2.requestKeyframe)
    }
}
