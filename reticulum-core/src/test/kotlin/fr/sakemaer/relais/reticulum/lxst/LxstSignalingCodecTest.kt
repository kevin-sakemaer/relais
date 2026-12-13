package fr.sakemaer.relais.reticulum.lxst

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxstSignalingCodecTest {

    @Test
    fun encodeAndDecodeSignalingAndAudioFrames_roundTripCleanly() {
        val sigBytes = LxstSignalingCodec.encodeSignalingPacket(
            listOf(LxstConstants.STATUS_RINGING, LxstConstants.PREFERRED_PROFILE + LxstCallProfile.HQ.id),
        )
        val decodedSig = LxstSignalingCodec.decodeInboundPacket(sigBytes)
        assertNotNull(decodedSig)
        assertEquals(
            listOf(LxstConstants.STATUS_RINGING, LxstConstants.PREFERRED_PROFILE + LxstCallProfile.HQ.id),
            decodedSig!!.signals,
        )
        assertTrue(decodedSig.frames.isEmpty())

        val rawOpus = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val frameBytes = LxstSignalingCodec.encodeAudioFramePacket(LxstConstants.CODEC_OPUS, rawOpus)
        val decodedFrame = LxstSignalingCodec.decodeInboundPacket(frameBytes)
        assertNotNull(decodedFrame)
        assertEquals(1, decodedFrame!!.frames.size)
        assertEquals(LxstConstants.CODEC_OPUS, decodedFrame.frames[0].first)
        assertArrayEquals(rawOpus, decodedFrame.frames[0].second)
    }

    @Test
    fun transmitGateAndInboundSignalGuard_enforceFdxPttAndRingingRules() {
        assertTrue(LxstSignalingCodec.isTransmitAllowed(LxstCallMode.FULL_DUPLEX, isPttTalking = false))
        assertFalse(LxstSignalingCodec.isTransmitAllowed(LxstCallMode.HALF_DUPLEX, isPttTalking = false))
        assertTrue(LxstSignalingCodec.isTransmitAllowed(LxstCallMode.HALF_DUPLEX, isPttTalking = true))

        assertTrue(
            LxstSignalingCodec.shouldIgnoreInboundSignal(
                isIncoming = true,
                state = LxstCallEngine.CallState.INCOMING_RINGING,
                sig = LxstConstants.STATUS_CALLING,
            ),
        )
        assertFalse(
            LxstSignalingCodec.shouldIgnoreInboundSignal(
                isIncoming = true,
                state = LxstCallEngine.CallState.INCOMING_RINGING,
                sig = LxstConstants.PREFERRED_PROFILE + LxstCallProfile.MQ.id,
            ),
        )
        assertFalse(
            LxstSignalingCodec.shouldIgnoreInboundSignal(
                isIncoming = false,
                state = LxstCallEngine.CallState.INCOMING_RINGING,
                sig = LxstConstants.STATUS_BUSY,
            ),
        )
    }

    @Test
    fun negotiateIncomingProfile_fallsBackOnlyForUnsupportedIds() {
        assertEquals(LxstCallProfile.HQ to false, LxstSignalingCodec.negotiateIncomingProfile(LxstCallProfile.HQ.id))
        assertEquals(
            LxstCallProfile.LL to true,
            LxstSignalingCodec.negotiateIncomingProfile(LxstConstants.PROFILE_LATENCY_ULTRA_LOW),
        )
        assertEquals(
            LxstCallProfile.MQ to true,
            LxstSignalingCodec.negotiateIncomingProfile(LxstConstants.PROFILE_BANDWIDTH_ULTRA_LOW),
        )
    }
}
