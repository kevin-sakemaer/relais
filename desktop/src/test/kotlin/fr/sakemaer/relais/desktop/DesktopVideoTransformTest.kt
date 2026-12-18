package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.video.CropRect
import fr.sakemaer.relais.desktop.video.DesktopVideoTransform
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopVideoTransformTest {

    @Test
    fun centerCropPreservesTargetAspectRatioWithoutStretching() {
        // 4:3 webcam (640x480) -> 16:9 (1280x720): crop height from 480 to 360 centered (y=60)
        assertEquals(
            CropRect(x = 0, y = 60, width = 640, height = 360),
            DesktopVideoTransform.computeCenterCropRect(640, 480, 1280, 720),
        )
        // 16:9 source (1280x720) -> 4:3 dst (640x480): crop width from 1280 to 960 centered (x=160)
        assertEquals(
            CropRect(x = 160, y = 0, width = 960, height = 720),
            DesktopVideoTransform.computeCenterCropRect(1280, 720, 640, 480),
        )
        // Identical ratio
        assertEquals(
            CropRect(x = 0, y = 0, width = 1280, height = 720),
            DesktopVideoTransform.computeCenterCropRect(1280, 720, 640, 360),
        )
    }

    @Test
    fun rotateRgbaHandles0And90And180And270ClockwisePixelExact() {
        // 3x2 grid with distinct R tags:
        // (0,0)=1 (1,0)=2 (2,0)=3
        // (0,1)=4 (1,1)=5 (2,1)=6
        val src = ByteArray(3 * 2 * 4)
        for (i in 0 until 6) {
            src[i * 4] = (i + 1).toByte()
            src[i * 4 + 3] = 0xFF.toByte()
        }

        val r0 = DesktopVideoTransform.rotateRgba(src, 3, 2, 0)
        assertEquals(3, r0.width)
        assertEquals(2, r0.height)
        assertEquals(1, r0.rgbaBytes[0].toInt())

        // 90 CW -> 2x3: row0=[4,1], row1=[5,2], row2=[6,3]
        val r90 = DesktopVideoTransform.rotateRgba(src, 3, 2, 90)
        assertEquals(2, r90.width)
        assertEquals(3, r90.height)
        assertEquals(listOf(4, 1, 5, 2, 6, 3), (0 until 6).map { r90.rgbaBytes[it * 4].toInt() })

        // 180 CW -> 3x2: row0=[6,5,4], row1=[3,2,1]
        val r180 = DesktopVideoTransform.rotateRgba(src, 3, 2, 180)
        assertEquals(3, r180.width)
        assertEquals(2, r180.height)
        assertEquals(listOf(6, 5, 4, 3, 2, 1), (0 until 6).map { r180.rgbaBytes[it * 4].toInt() })

        // 270 CW -> 2x3: row0=[3,6], row1=[2,5], row2=[1,4]
        val r270 = DesktopVideoTransform.rotateRgba(src, 3, 2, -90)
        assertEquals(2, r270.width)
        assertEquals(3, r270.height)
        assertEquals(listOf(3, 6, 2, 5, 1, 4), (0 until 6).map { r270.rgbaBytes[it * 4].toInt() })
    }
}
