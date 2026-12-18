package fr.sakemaer.relais.reticulum.video

import fr.sakemaer.relais.reticulum.lxst.video.EncodedVideoFrame
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class AndroidVideoDecoderSurfaceStopTest {

    @Test
    fun stoppingDecoderWhileIdleOrReceivingNeverThrowsUncaughtInterruptedException() {
        val uncaught = Collections.synchronizedList(ArrayList<Throwable>())
        val previousDefault = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            uncaught += e
            previousDefault?.uncaughtException(t, e)
        }
        try {
            val decoder = AndroidVideoDecoderSurface()
            repeat(25) { iter ->
                decoder.start(VideoCodec.VP8)
                if (iter % 2 == 0) {
                    decoder.submitFrame(
                        EncodedVideoFrame(
                            codec = VideoCodec.VP8,
                            data = byteArrayOf(0x10, 0x00, 0x00, 0x01),
                            timestamp90kHz = iter * 3_000L,
                            isKeyFrame = true,
                        ),
                    )
                }
                Thread.sleep(10L)
                decoder.attachSurface(null)
                decoder.stop()
            }
            decoder.stop()
            assertTrue(
                "Expected zero uncaught exceptions on RelaisVideoDec stop, got: $uncaught",
                uncaught.isEmpty(),
            )
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousDefault)
        }
    }

    @Test
    fun queueOverflowWithPFramesRequestsKeyframeWithoutThrowing() {
        var pliCount = 0
        val decoder = AndroidVideoDecoderSurface(onRequestKeyframe = { pliCount += 1 })
        decoder.start(VideoCodec.H264)
        val pFrame = byteArrayOf(0, 0, 0, 1, 0x41, 0x11, 0x22)
        repeat(24) { idx ->
            decoder.submitFrame(
                EncodedVideoFrame(
                    codec = VideoCodec.H264,
                    data = pFrame,
                    timestamp90kHz = idx * 3_000L,
                    isKeyFrame = false,
                ),
            )
        }
        val keyFrame = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0, 0, 1, 0x68, 0xCE.toByte(), 0, 0, 0, 1, 0x65, 0x01)
        decoder.submitFrame(EncodedVideoFrame(VideoCodec.H264, keyFrame, 90_000L, isKeyFrame = true))
        decoder.stop()
        assertTrue("Overflowing P-frames must trigger PLI keyframe recovery", pliCount >= 1)
    }
}
