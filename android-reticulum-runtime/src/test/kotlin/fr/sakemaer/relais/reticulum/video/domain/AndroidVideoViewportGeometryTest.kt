package fr.sakemaer.relais.reticulum.video.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidVideoViewportGeometryTest {

    @Test
    fun uprightRotationHandlesFrontBackAndDisplayOffsets() {
        assertEquals(270, AndroidVideoViewportGeometry.computeUprightRotationDeg(270, isFrontCamera = true))
        assertEquals(270, AndroidVideoViewportGeometry.computeUprightRotationDeg(270, isFrontCamera = true, displayRotationDeg = 0))
        assertEquals(90, AndroidVideoViewportGeometry.computeUprightRotationDeg(90, isFrontCamera = false, displayRotationDeg = 0))
        assertEquals(0, AndroidVideoViewportGeometry.computeUprightRotationDeg(270, isFrontCamera = true, displayRotationDeg = 90))
        assertEquals(0, AndroidVideoViewportGeometry.computeUprightRotationDeg(90, isFrontCamera = false, displayRotationDeg = 90))
        assertEquals(270, AndroidVideoViewportGeometry.computeUprightRotationDeg(90, isFrontCamera = false, displayRotationDeg = 180))
    }

    @Test
    fun remoteFitTransformHandlesInvalidDimsLandscapeAndPortraitRotations() {
        val invalid = AndroidVideoViewportGeometry.computeRemoteFitTransform(0, 800, 1280, 720, 90)
        assertEquals(VideoSurfaceTransform(1f, 1f, 0f, 0f, 0f), invalid)
        assertEquals(1f, AndroidVideoViewportGeometry.computeRemoteFitTransform(100, 0, 1280, 720, 0).scaleX, 0.001f)
        assertEquals(1f, AndroidVideoViewportGeometry.computeRemoteFitTransform(100, 100, 0, 720, 0).scaleX, 0.001f)
        assertEquals(1f, AndroidVideoViewportGeometry.computeRemoteFitTransform(100, 100, 1280, 0, 0).scaleX, 0.001f)

        // Portrait container (1000x2000), landscape source (1280x720) with rot=0 -> fits width 1000, height 562.5
        val landscapeOnPhone = AndroidVideoViewportGeometry.computeRemoteFitTransform(1000, 2000, 1280, 720, 0)
        assertEquals(1f, landscapeOnPhone.scaleX, 0.001f)
        assertEquals(562.5f / 2000f, landscapeOnPhone.scaleY, 0.001f)
        assertEquals(0f, landscapeOnPhone.rotationDegrees, 0.001f)

        // Portrait phone source (1280x720 buffer rotated 270 -> disp 720x1280) inside portrait container (1080x1920) -> upright 1080x1920
        val portraitOnPhone = AndroidVideoViewportGeometry.computeRemoteFitTransform(1080, 1920, 1280, 720, 270)
        assertEquals(270f, portraitOnPhone.rotationDegrees, 0.001f)
        assertEquals(1920f / 1080f, portraitOnPhone.scaleX, 0.001f)
        assertEquals(1080f / 1920f, portraitOnPhone.scaleY, 0.001f)
        assertEquals(540f, portraitOnPhone.pivotX, 0.001f)
        assertEquals(960f, portraitOnPhone.pivotY, 0.001f)

        // 180 deg negative normalization check
        val rotated180 = AndroidVideoViewportGeometry.computeRemoteFitTransform(1920, 1080, 1280, 720, -180)
        assertEquals(180f, rotated180.rotationDegrees, 0.001f)
        assertEquals(1f, rotated180.scaleX, 0.001f)
        assertEquals(1f, rotated180.scaleY, 0.001f)
    }
}
