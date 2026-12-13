package fr.sakemaer.relais.features.contacts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QrScannerPreviewRatioTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun qrCodeSheetPreservesSquareContainerAndAppliesPreviewAspectTransform() {
        val root = findRepoRoot()
        val sheetSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/contacts/presentation/QrCodeSheet.kt").readText()
        val controllerSrc = File(root, "android-reticulum-runtime/src/main/kotlin/fr/sakemaer/relais/reticulum/qr/Camera2QrController.kt").readText()

        assertTrue(sheetSrc.contains(".aspectRatio(1f)"))
        assertTrue(sheetSrc.contains("onPreviewConfigured = { controller.applyPreviewTransform(tv, w, h) }"))
        assertTrue(sheetSrc.contains("controller.applyPreviewTransform(tv, w, h)"))

        assertTrue(controllerSrc.contains("CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP"))
        assertTrue(controllerSrc.contains("CameraPreviewGeometry.chooseSupportedSize"))
        assertTrue(controllerSrc.contains("CameraPreviewGeometry.computeCenterCropTransform"))
        assertTrue(controllerSrc.contains("textureView.setTransform(matrix)"))
        assertFalse(controllerSrc.contains("texture.setDefaultBufferSize(960, 720)"))
    }
}
