package fr.sakemaer.relais.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisThemeSystemBarsTest {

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
    fun lightSystemBarsFollowThemeModeAndSystemDarkSetting() {
        assertFalse(resolveUseDarkTheme(ThemeMode.LIGHT, systemDark = true))
        assertTrue(resolveLightSystemBars(ThemeMode.LIGHT, systemDark = true))
        assertTrue(resolveLightSystemBars(ThemeMode.LIGHT, systemDark = false))

        assertTrue(resolveUseDarkTheme(ThemeMode.DARK, systemDark = false))
        assertFalse(resolveLightSystemBars(ThemeMode.DARK, systemDark = false))
        assertFalse(resolveLightSystemBars(ThemeMode.DARK, systemDark = true))

        assertTrue(resolveLightSystemBars(ThemeMode.SYSTEM, systemDark = false))
        assertFalse(resolveLightSystemBars(ThemeMode.SYSTEM, systemDark = true))
    }

    @Test
    fun themeAndXmlStylesConfigureStatusBarIconContrast() {
        val root = findRepoRoot()
        val themeKt = File(
            root,
            "app/src/main/kotlin/fr/sakemaer/relais/ui/theme/RelaisTheme.kt",
        ).readText()
        assertTrue(themeKt.contains("WindowCompat.getInsetsController"))
        assertTrue(themeKt.contains("isAppearanceLightStatusBars"))
        assertTrue(themeKt.contains("isAppearanceLightNavigationBars"))

        val dayStyles = File(root, "app/src/main/res/values/styles.xml").readText()
        assertTrue(dayStyles.contains("<item name=\"android:windowLightStatusBar\">true</item>"))

        val nightStylesFile = File(root, "app/src/main/res/values-night/styles.xml")
        assertTrue("Missing values-night/styles.xml", nightStylesFile.isFile)
        assertTrue(nightStylesFile.readText().contains("<item name=\"android:windowLightStatusBar\">false</item>"))
    }
}
