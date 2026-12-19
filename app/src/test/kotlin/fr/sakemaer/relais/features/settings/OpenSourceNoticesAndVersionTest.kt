package fr.sakemaer.relais.features.settings

import fr.sakemaer.relais.features.settings.domain.model.OpenSourceNotices
import fr.sakemaer.relais.features.settings.domain.model.formatAppVersionDisplay
import fr.sakemaer.relais.shared.core.RelaisBuildVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OpenSourceNoticesAndVersionTest {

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
    fun formatAppVersionDisplayNormalizesAndFallsBackCleanly() {
        assertEquals("0.1.0", formatAppVersionDisplay("0.1.0"))
        assertEquals("0.1.0", formatAppVersionDisplay("  0.1.0  "))
        assertEquals(RelaisBuildVersion.VERSION_NAME, formatAppVersionDisplay(null))
        assertEquals(RelaisBuildVersion.VERSION_NAME, formatAppVersionDisplay("   "))
        assertEquals("0.2.0-beta", formatAppVersionDisplay("0.2.0-beta"))
    }

    @Test
    fun openSourceNoticesCatalogContainsExpectedRuntimeLibrariesAndValidNotices() {
        val libs = OpenSourceNotices.libraries
        assertTrue("Expected at least 10 libraries, got ${libs.size}", libs.size >= 10)

        val names = libs.map { it.name }
        assertEquals("Library names must be unique", names.distinct().size, names.size)

        for (lib in libs) {
            assertTrue("${lib.name} version blank", lib.version.isNotBlank())
            assertTrue("${lib.name} author blank", lib.author.isNotBlank())
            assertTrue("${lib.name} url invalid: ${lib.url}", lib.url.startsWith("https://"))
            assertTrue("${lib.name} description blank", lib.description.isNotBlank())
            assertTrue("${lib.name} license label blank", lib.license.spdxLabel.isNotBlank())
            assertTrue("${lib.name} license summary blank", lib.license.noticeSummary.isNotBlank())
        }

        val expectedKeywords = listOf(
            "Reticulum",
            "MapLibre",
            "Concentus",
            "Koin",
            "ZXing",
            "Apache Commons Compress",
            "Media3",
            "OpenFreeMap",
        )
        for (kw in expectedKeywords) {
            assertTrue("Missing expected open-source credit for '$kw'", names.any { it.contains(kw, ignoreCase = true) })
        }
    }

    @Test
    fun settingsVersionFooterAndOpenSourceLicensesRouteAreWiredInEnAndFr() {
        val repoRoot = findRepoRoot()
        val settingsSrc = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/SettingsScreen.kt",
        ).readText()
        val overlaySrc = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisOverlayHost.kt",
        ).readText()
        val licensesSrc = File(
            repoRoot,
            "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/OpenSourceLicensesScreen.kt",
        ).readText()
        val enStrings = File(repoRoot, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(repoRoot, "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(settingsSrc.contains("settings_version_footer"))
        assertTrue(settingsSrc.contains("settings_licenses"))
        assertTrue(settingsSrc.contains("onOpenLicenses"))
        assertTrue(settingsSrc.contains("formatAppVersionDisplay"))

        assertTrue(overlaySrc.contains("SettingsSubRoute.LICENSES"))
        assertTrue(overlaySrc.contains("OpenSourceLicensesScreen"))
        assertTrue(licensesSrc.contains("OpenSourceNotices.libraries"))

        for (key in listOf(
            "settings_licenses",
            "settings_licenses_sub",
            "settings_licenses_intro",
            "settings_version_footer",
        )) {
            assertTrue("EN missing $key", enStrings.contains("name=\"$key\""))
            assertTrue("FR missing $key", frStrings.contains("name=\"$key\""))
        }
    }
}
