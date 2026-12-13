package fr.sakemaer.relais.features.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShareApkSheetWiringTest {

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
    fun settingsApkShareOpensContactSheetWithOtherOptionAndInstallPermission() {
        val root = findRepoRoot()
        val settingsSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/SettingsScreen.kt").readText()
        val sheetSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/ShareApkSheet.kt").readText()
        val overlaySrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisOverlayHost.kt").readText()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()

        assertTrue(settingsSrc.contains("ShareApkSheet("))
        assertTrue(settingsSrc.contains("onSendApkToContact"))
        assertTrue(settingsSrc.contains("onShareApkOther"))

        assertTrue(sheetSrc.contains("R.string.settings_share_apk_other"))
        assertTrue(sheetSrc.contains("onSelectContact"))

        assertTrue(overlaySrc.contains("trustedContacts = trustedContacts"))
        assertTrue(overlaySrc.contains("sendInstalledApkToContact"))
        assertTrue(overlaySrc.contains("onShareApkOther"))

        assertTrue(manifest.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
    }
}
