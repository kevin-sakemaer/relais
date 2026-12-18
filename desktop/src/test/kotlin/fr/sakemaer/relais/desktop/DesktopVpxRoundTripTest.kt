package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.video.DesktopVpxJni
import fr.sakemaer.relais.reticulum.lxst.video.Vp8RtpPacketizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class DesktopVpxRoundTripTest {

    @Test
    fun vpxNativeEncodesAndDecodesSyntheticRgb24FrameWithForcedPliKeyframe() {
        assumeTrue("librelais_vpx native library not built on this host", DesktopVpxJni.isAvailable)

        val w = 320
        val h = 240
        val encoder = DesktopVpxJni.VpxEncoder(w, h, fps = 15, bitrateBps = 250_000)
        val decoder = DesktopVpxJni.VpxDecoder()
        try {
            assertTrue(encoder.isOpen)
            assertTrue(decoder.isOpen)

            val rgb = ByteArray(w * h * 3)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val idx = (y * w + x) * 3
                    rgb[idx] = ((x * 255) / w).toByte()
                    rgb[idx + 1] = ((y * 255) / h).toByte()
                    rgb[idx + 2] = 96
                }
            }

            // Frame 1: initial keyframe
            val kf = encoder.encodeRgb24(rgb, isBgr = false, pts90k = 0L, forceKey = true)
            assertNotNull(kf)
            assertTrue(Vp8RtpPacketizer.isVp8KeyFrame(kf!!))

            val decoded1 = decoder.decode(kf)
            assertNotNull(decoded1)
            assertEquals(w, decoded1!!.width)
            assertEquals(h, decoded1.height)
            assertEquals(w * h * 4, decoded1.rgbaBytes.size)
            assertTrue(decoded1.rgbaBytes.any { it.toInt() != 0 })

            // Bitrate update + forced PLI keyframe on frame 2
            assertTrue(encoder.updateBitrate(400_000))
            val kf2 = encoder.encodeRgb24(rgb, isBgr = false, pts90k = 6_000L, forceKey = true)
            assertNotNull(kf2)
            assertTrue(Vp8RtpPacketizer.isVp8KeyFrame(kf2!!))
            val decoded2 = decoder.decode(kf2)
            assertNotNull(decoded2)
            assertEquals(w, decoded2!!.width)
        } finally {
            encoder.close()
            decoder.close()
        }
    }
}
