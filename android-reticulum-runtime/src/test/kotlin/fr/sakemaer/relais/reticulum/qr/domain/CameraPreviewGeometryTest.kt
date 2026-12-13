package fr.sakemaer.relais.reticulum.qr.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraPreviewGeometryTest {

    @Test
    fun chooseSupportedSizeHandlesEmptyInvalidAndHardwareStreamLists() {
        assertEquals(CameraSize(1280, 960), CameraPreviewGeometry.chooseSupportedSize(emptyList(), 1280, 960))
        assertEquals(
            CameraSize(640, 480),
            CameraPreviewGeometry.chooseSupportedSize(
                listOf(CameraSize(0, 480), CameraSize(640, -1)),
                640,
                480,
            ),
        )

        val pixel9ProSizes = listOf(
            CameraSize(4032, 3024),
            CameraSize(1920, 1920),
            CameraSize(1440, 1080),
            CameraSize(1280, 960),
            CameraSize(1080, 1080),
            CameraSize(1280, 720),
            CameraSize(800, 600),
            CameraSize(320, 240),
        )
        assertEquals(CameraSize(1280, 960), CameraPreviewGeometry.chooseSupportedSize(pixel9ProSizes, 1280, 960))
        assertEquals(CameraSize(800, 600), CameraPreviewGeometry.chooseSupportedSize(pixel9ProSizes, 640, 480))

        // Fallback when all available sizes exceed 1920px on longest side
        val ultraResOnly = listOf(CameraSize(4032, 3024), CameraSize(3840, 2160))
        assertEquals(CameraSize(4032, 3024), CameraPreviewGeometry.chooseSupportedSize(ultraResOnly, 1280, 960))

        // Fallback when all available sizes are below 480px on shortest side
        val tinyOnly = listOf(CameraSize(320, 240), CameraSize(176, 144))
        assertEquals(CameraSize(320, 240), CameraPreviewGeometry.chooseSupportedSize(tinyOnly, 640, 480))

        // 16:9-only sensor picks 1280x720
        val widescreenOnly = listOf(CameraSize(1920, 1080), CameraSize(1280, 720))
        assertEquals(CameraSize(1280, 720), CameraPreviewGeometry.chooseSupportedSize(widescreenOnly, 1280, 960))
    }

    @Test
    fun computeCenterCropTransformFixesAspectRatioInSquareAndRotatedViews() {
        val identity = PreviewTransform(1f, 1f, 0f, 0f, 0f)
        assertEquals(1f, identity.scaleX, 0.0001f)
        assertEquals(1f, identity.scaleY, 0.0001f)
        assertEquals(0f, identity.pivotX, 0.0001f)
        assertEquals(0f, identity.pivotY, 0.0001f)
        assertEquals(0f, identity.rotationDegrees, 0.0001f)

        assertEquals(identity, CameraPreviewGeometry.computeCenterCropTransform(0, 100, 1280, 960, 90, 0))
        assertEquals(identity, CameraPreviewGeometry.computeCenterCropTransform(100, 0, 1280, 960, 90, 0))
        assertEquals(identity, CameraPreviewGeometry.computeCenterCropTransform(100, 100, 0, 960, 90, 0))
        assertEquals(identity, CameraPreviewGeometry.computeCenterCropTransform(100, 100, 1280, 0, 90, 0))

        // Anti-regression: 4:3 buffer on portrait sensor (90 deg) in 1:1 square view scales vertically 4/3 to center-crop
        val square43 = CameraPreviewGeometry.computeCenterCropTransform(
            viewWidth = 1000,
            viewHeight = 1000,
            bufferWidth = 1280,
            bufferHeight = 960,
            sensorOrientationDegrees = 90,
            displayRotationDegrees = 0,
        )
        assertEquals(1.0f, square43.scaleX, 0.0001f)
        assertEquals(1280f / 960f, square43.scaleY, 0.0001f)
        assertEquals(500f, square43.pivotX, 0.0001f)
        assertEquals(500f, square43.pivotY, 0.0001f)
        assertEquals(0f, square43.rotationDegrees, 0.0001f)

        // 16:9 buffer on portrait sensor (90 deg) in 1:1 square view
        val square169 = CameraPreviewGeometry.computeCenterCropTransform(1000, 1000, 1280, 720, 90, 0)
        assertEquals(1.0f, square169.scaleX, 0.0001f)
        assertEquals(1280f / 720f, square169.scaleY, 0.0001f)

        // 1:1 square buffer needs no stretch
        val square11 = CameraPreviewGeometry.computeCenterCropTransform(1000, 1000, 1080, 1080, 90, 0)
        assertEquals(1.0f, square11.scaleX, 0.0001f)
        assertEquals(1.0f, square11.scaleY, 0.0001f)

        // Landscape sensor (0, 180) and inverted portrait (-90 -> 270)
        val sensor0 = CameraPreviewGeometry.computeCenterCropTransform(1000, 1000, 1280, 960, 0, 0)
        assertEquals(1280f / 960f, sensor0.scaleX, 0.0001f)
        assertEquals(1.0f, sensor0.scaleY, 0.0001f)

        val sensorNeg90 = CameraPreviewGeometry.computeCenterCropTransform(1000, 1000, 1280, 960, -90, 0)
        assertEquals(1.0f, sensorNeg90.scaleX, 0.0001f)
        assertEquals(1280f / 960f, sensorNeg90.scaleY, 0.0001f)

        // Rotated display (90 deg landscape view 1600x800, 180 deg, 270 deg)
        val rot90 = CameraPreviewGeometry.computeCenterCropTransform(1600, 800, 1280, 960, 90, 90)
        assertEquals(270f, rot90.rotationDegrees, 0.0001f)
        assertEquals(800f, rot90.pivotX, 0.0001f)
        assertEquals(400f, rot90.pivotY, 0.0001f)
        assertEquals((960f * (1600f / 1280f)) / 1600f, rot90.scaleX, 0.0001f)
        assertEquals((1280f * (1600f / 1280f)) / 800f, rot90.scaleY, 0.0001f)

        val rot180 = CameraPreviewGeometry.computeCenterCropTransform(1000, 1000, 1280, 960, 90, 180)
        assertEquals(180f, rot180.rotationDegrees, 0.0001f)

        val rot270 = CameraPreviewGeometry.computeCenterCropTransform(1000, 1000, 1280, 960, 90, 270)
        assertEquals(90f, rot270.rotationDegrees, 0.0001f)
    }
}
