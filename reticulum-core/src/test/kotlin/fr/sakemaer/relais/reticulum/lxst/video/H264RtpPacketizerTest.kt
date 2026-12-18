package fr.sakemaer.relais.reticulum.lxst.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class H264RtpPacketizerTest {

    @Test
    fun packetizesStapAAndFuAAndReassemblesAnnexBWithCachedSpsPps() {
        val sc = byteArrayOf(0, 0, 0, 1)
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E, 0x99.toByte())
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val idr = ByteArray(1_600) { i -> if (i == 0) 0x65 else (i and 0xFF).toByte() }
        val annexB = sc + sps + sc + pps + sc + idr

        assertTrue(H264RtpPacketizer.isH264KeyFrame(annexB))
        val fragments = H264RtpPacketizer.packetize(annexB, maxRtpPayloadBytes = 400)
        // First packet should be STAP-A (SPS + PPS), followed by FU-A chunks of IDR
        assertTrue(fragments.size >= 5)
        assertEquals(24, fragments[0].payload[0].toInt() and 0x1F)
        assertEquals(28, fragments[1].payload[0].toInt() and 0x1F)

        val depkt = H264RtpPacketizer.Depacketizer()
        var seq = 65_533
        var outFrame: EncodedVideoFrame? = null
        for (frag in fragments) {
            val res = depkt.push(
                RtpPacketCodec.RtpPacket(
                    marker = frag.marker,
                    payloadType = VideoCodec.H264.rtpPayloadType,
                    sequenceNumber = seq++ and 0xFFFF,
                    timestamp = 270_000L,
                    ssrc = 7,
                    payload = frag.payload,
                ),
            )
            if (res.frame != null) outFrame = res.frame
        }
        assertNotNull(outFrame)
        assertTrue(outFrame!!.isKeyFrame)
        assertEquals(VideoCodec.H264, outFrame.codec)
        val nals = H264RtpPacketizer.splitAnnexBNals(outFrame.data)
        assertEquals(3, nals.size)
        assertArrayEquals(sps, nals[0])
        assertArrayEquals(pps, nals[1])
        assertArrayEquals(idr, nals[2])
    }

    @Test
    fun lostFuAFragmentDiscardsIncompleteFrameAndRequestsPli() {
        val sc = byteArrayOf(0, 0, 0, 1)
        val pFrame = ByteArray(1_100) { i -> if (i == 0) 0x41 else 0x11 }
        val fragments = H264RtpPacketizer.packetize(sc + pFrame, maxRtpPayloadBytes = 350)
        assertTrue(fragments.size >= 3)

        val depkt = H264RtpPacketizer.Depacketizer()
        depkt.push(RtpPacketCodec.RtpPacket(false, 97, 1, 90_000L, 2, fragments[0].payload))
        val lost = depkt.push(RtpPacketCodec.RtpPacket(fragments[2].marker, 97, 3, 90_000L, 2, fragments[2].payload))
        assertNull(lost.frame)
        assertTrue(lost.requestKeyframe)
    }

    @Test
    fun truncatedSingleNalFuAAndMissingOrStaleParamSetsRequestKeyframe() {
        val sc = byteArrayOf(0, 0, 0, 1)
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E, 0x99.toByte())
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val idr = ByteArray(900) { i -> if (i == 0) 0x65 else (i and 0x7F).toByte() }
        val pFrame = ByteArray(1_000) { i -> if (i == 0) 0x41 else 0x22 }

        val extracted = H264RtpPacketizer.extractParamSets(sc + sps + sc + pps + sc + idr)
        assertNotNull(extracted)
        assertArrayEquals(sps, extracted!!.sps)
        assertArrayEquals(pps, extracted.pps)
        assertTrue(H264RtpPacketizer.hasParamSets(sc + sps + sc + pps))
        assertFalse(H264RtpPacketizer.hasParamSets(sc + idr))

        // 1) Config-less IDR with empty parameter cache must not emit an undecodable frame
        val depkt = H264RtpPacketizer.Depacketizer()
        val idrOnlyRes = depkt.push(RtpPacketCodec.RtpPacket(true, 97, 1, 90_000L, 5, idr))
        assertNull(idrOnlyRes.frame)
        assertTrue(idrOnlyRes.requestKeyframe)

        // 2) Truncated FU-A (fuActive=true, frameOut empty) when next timestamp arrives must request keyframe
        val pFrags = H264RtpPacketizer.packetize(sc + pFrame, maxRtpPayloadBytes = 350)
        assertTrue(pFrags.size >= 3)
        depkt.push(RtpPacketCodec.RtpPacket(false, 97, 2, 180_000L, 5, pFrags[0].payload))
        // Gap before new IDR without inline SPS/PPS (after priming cache first)
        val goodIdrFrags = H264RtpPacketizer.packetize(sc + sps + sc + pps + sc + idr, maxRtpPayloadBytes = 950)
        var seq = 10
        var assembled: EncodedVideoFrame? = null
        for (frag in goodIdrFrags) {
            val r = depkt.push(RtpPacketCodec.RtpPacket(frag.marker, 97, seq++, 270_000L, 5, frag.payload))
            if (r.frame != null) assembled = r.frame
        }
        assertNotNull(assembled)

        // Truncated FU-A slice followed by a seq-gap IDR without inline SPS/PPS
        depkt.push(RtpPacketCodec.RtpPacket(false, 97, seq++, 360_000L, 5, pFrags[0].payload))
        val idrGapNoParams = depkt.push(RtpPacketCodec.RtpPacket(true, 97, seq + 3, 450_000L, 5, idr))
        assertNull(idrGapNoParams.frame)
        assertTrue(idrGapNoParams.requestKeyframe)
    }
}
