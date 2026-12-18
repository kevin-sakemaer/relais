package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.calls.domain.VideoBlockReason
import fr.sakemaer.relais.features.calls.domain.VideoCallSessionPolicy
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoCallSessionPolicyTest {

    @Test
    fun selectsH264ForAndroidPairsAndVp8WhenDesktopInvolved() {
        assertEquals(
            VideoCodec.H264,
            VideoCallSessionPolicy.selectPreferredCodec(
                localSupported = listOf(VideoCodec.H264, VideoCodec.VP8),
                remoteSupported = listOf(VideoCodec.H264, VideoCodec.VP8),
            ),
        )
        assertEquals(
            VideoCodec.VP8,
            VideoCallSessionPolicy.selectPreferredCodec(
                localSupported = listOf(VideoCodec.H264, VideoCodec.VP8),
                remoteSupported = listOf(VideoCodec.VP8),
            ),
        )
        assertNull(
            VideoCallSessionPolicy.selectPreferredCodec(
                localSupported = listOf(VideoCodec.H264),
                remoteSupported = listOf(VideoCodec.VP8),
            ),
        )
    }

    @Test
    fun enforcesReceivePrivacyAndSpeakerAutoRouting() {
        assertFalse(VideoCallSessionPolicy.shouldTransmitCamera(false, true, true, false, true))
        assertFalse(VideoCallSessionPolicy.shouldTransmitCamera(true, false, true, false, true))
        assertFalse(VideoCallSessionPolicy.shouldTransmitCamera(true, true, false, false, true))
        assertFalse(VideoCallSessionPolicy.shouldTransmitCamera(true, true, true, true, true))
        assertFalse(VideoCallSessionPolicy.shouldTransmitCamera(true, true, true, false, false))
        assertTrue(VideoCallSessionPolicy.shouldTransmitCamera(true, true, true, false, true))

        assertTrue(VideoCallSessionPolicy.shouldAutoEnableSpeaker(true, isBluetoothConnected = false, isWiredHeadsetConnected = false))
        assertFalse(VideoCallSessionPolicy.shouldAutoEnableSpeaker(false, isBluetoothConnected = false, isWiredHeadsetConnected = false))
        assertFalse(VideoCallSessionPolicy.shouldAutoEnableSpeaker(true, isBluetoothConnected = true, isWiredHeadsetConnected = false))
        assertFalse(VideoCallSessionPolicy.shouldAutoEnableSpeaker(true, isBluetoothConnected = false, isWiredHeadsetConnected = true))

        assertTrue(VideoCallSessionPolicy.resolveAnswerWithVideo(true, hasCameraPermission = true, isVideoBlocked = false))
        assertFalse(VideoCallSessionPolicy.resolveAnswerWithVideo(false, hasCameraPermission = true, isVideoBlocked = false))
        assertFalse(VideoCallSessionPolicy.resolveAnswerWithVideo(true, hasCameraPermission = false, isVideoBlocked = false))
        assertFalse(VideoCallSessionPolicy.resolveAnswerWithVideo(true, hasCameraPermission = true, isVideoBlocked = true))

        assertFalse(VideoCallSessionPolicy.isHardVideoBlock(""))
        assertFalse(VideoCallSessionPolicy.isHardVideoBlock(VideoBlockReason.CONGESTION_AUDIO_FALLBACK.code))
        assertTrue(VideoCallSessionPolicy.isHardVideoBlock(VideoBlockReason.LORA_OR_BLE_LINK.code))
        assertTrue(VideoCallSessionPolicy.isHardVideoBlock(VideoBlockReason.SLOW_LINK_METRIC.code))
    }
}
