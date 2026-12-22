package fr.sakemaer.relais.reticulum.lxst.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VideoControlCodecTest {

    @Test
    fun controlMessagesRoundTripCleanly() {
        val msgs = listOf(
            VideoControlMessage.Offer(
                codecs = listOf(VideoCodec.H264, VideoCodec.VP8),
                transports = listOf(VideoTransportKind.RNS_LINK_RTP),
                initialVideoRequested = true,
                maxProfileId = VideoCallProfile.LAN_720P.id,
                maxPayloadBytes = 14_000,
            ),
            VideoControlMessage.Answer(
                selectedCodec = VideoCodec.VP8,
                selectedTransport = VideoTransportKind.RNS_LINK_RTP,
                videoAccepted = true,
                profileId = VideoCallProfile.BALANCED_360P.id,
            ),
            VideoControlMessage.State(
                sendingVideo = false,
                cameraMuted = true,
                rotationDeg = 90,
                profileId = VideoCallProfile.ECO_240P.id,
            ),
            VideoControlMessage.TransportSignal(
                transport = VideoTransportKind.WEBRTC_OPT_IN,
                payload = byteArrayOf(10, 20, 30),
            ),
        )
        for (m in msgs) {
            val encoded = VideoControlCodec.encodeControl(m)
            val decoded = VideoControlCodec.decodeControl(encoded)
            assertEquals(m, decoded)
        }
        assertNull(VideoControlCodec.decodeControl(byteArrayOf(0x01, 0x02)))
    }

    @Test
    fun feedbackReportRoundTrips12Bytes() {
        val report = VideoFeedbackReport(
            requestKeyFrame = true,
            lossPermille = 75,
            receiverRttMs = 142,
            suggestedBitrateKbps = 350,
            lastAudioTsMs = 1_700_000_123L,
        )
        val wire = VideoControlCodec.encodeFeedback(report)
        assertEquals(VideoControlCodec.FEEDBACK_BYTES, wire.size)
        val decoded = VideoControlCodec.decodeFeedback(wire)
        assertNotNull(decoded)
        assertEquals(report, decoded)
        assertNull(VideoControlCodec.decodeFeedback(ByteArray(4)))
    }
}
