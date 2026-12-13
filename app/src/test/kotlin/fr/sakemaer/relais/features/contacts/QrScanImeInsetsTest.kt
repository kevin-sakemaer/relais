package fr.sakemaer.relais.features.contacts

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QrScanImeInsetsTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun qrScanSheetHandlesImeInsetsAndAutoScrollsInputAboveKeyboard() {
        val qrSheet = File(
            findRepoRoot(),
            "app/src/main/kotlin/fr/sakemaer/relais/features/contacts/presentation/QrCodeSheet.kt",
        ).readText()

        assertTrue("QrCodeSheet must consume Scaffold insets before imePadding()", qrSheet.contains("consumeWindowInsets("))
        assertTrue("QrCodeSheet must apply imePadding()", qrSheet.contains("imePadding()"))
        assertTrue("ScanQrTab must observe WindowInsets.ime", qrSheet.contains("WindowInsets.ime"))
        assertTrue("ScanQrTab must animate scroll to reveal input above keyboard", qrSheet.contains("animateScrollTo("))
    }
}
