package fr.sakemaer.relais.reticulum.video.domain

import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidVideoCodecDecisionTest {

    @Test
    fun prefersHardwareH264ThenHardwareVp8WithSoftwareFallback() {
        val mixed = listOf(
            MediaCodecDescriptor("c2.android.vp8.encoder", VideoCodec.VP8.mimeType, isEncoder = true, isHardwareAccelerated = false),
            MediaCodecDescriptor("c2.qti.vp8.encoder", VideoCodec.VP8.mimeType, isEncoder = true, isHardwareAccelerated = true),
            MediaCodecDescriptor("c2.qti.avc.encoder", VideoCodec.H264.mimeType, isEncoder = true, isHardwareAccelerated = true),
            MediaCodecDescriptor("c2.android.avc.decoder", VideoCodec.H264.mimeType, isEncoder = false, isHardwareAccelerated = false),
            MediaCodecDescriptor("c2.qti.avc.decoder", VideoCodec.H264.mimeType, isEncoder = false, isHardwareAccelerated = true),
        )
        assertEquals(listOf(VideoCodec.H264, VideoCodec.VP8), AndroidVideoCodecDecision.supportedOutboundCodecs(mixed))
        assertEquals("c2.qti.avc.encoder", AndroidVideoCodecDecision.pickEncoderName(mixed, VideoCodec.H264))
        assertEquals("c2.qti.vp8.encoder", AndroidVideoCodecDecision.pickEncoderName(mixed, VideoCodec.VP8))
        assertEquals("c2.qti.avc.decoder", AndroidVideoCodecDecision.pickDecoderName(mixed, VideoCodec.H264))
        assertEquals("c2.android.avc.decoder", AndroidVideoCodecDecision.pickSoftwareDecoderName(mixed, VideoCodec.H264))
        assertNull(AndroidVideoCodecDecision.pickSoftwareDecoderName(mixed, VideoCodec.VP8))
        assertNull(AndroidVideoCodecDecision.pickDecoderName(mixed, VideoCodec.VP8))

        val swOnly = listOf(
            MediaCodecDescriptor("c2.android.vp8.encoder", VideoCodec.VP8.mimeType, isEncoder = true, isHardwareAccelerated = false),
            MediaCodecDescriptor("c2.android.vp8.decoder", VideoCodec.VP8.mimeType, isEncoder = false, isHardwareAccelerated = false),
        )
        assertEquals(listOf(VideoCodec.VP8), AndroidVideoCodecDecision.supportedOutboundCodecs(swOnly))
        assertEquals("c2.android.vp8.encoder", AndroidVideoCodecDecision.pickEncoderName(swOnly, VideoCodec.VP8))
        assertEquals("c2.android.vp8.decoder", AndroidVideoCodecDecision.pickDecoderName(swOnly, VideoCodec.VP8))
        assertEquals("c2.android.vp8.decoder", AndroidVideoCodecDecision.pickSoftwareDecoderName(swOnly, VideoCodec.VP8))
        assertNull(AndroidVideoCodecDecision.pickEncoderName(swOnly, VideoCodec.H264))
    }
}
