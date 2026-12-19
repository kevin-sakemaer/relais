package fr.sakemaer.relais.features.settings

import fr.sakemaer.relais.features.settings.domain.model.AppChangelog
import fr.sakemaer.relais.features.settings.domain.model.LocalizedText
import fr.sakemaer.relais.shared.core.RelaisBuildVersion
import fr.sakemaer.relais.ui.navigation.RelaisNavState
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
import fr.sakemaer.relais.ui.navigation.SettingsSubRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppChangelogTest {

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
    fun localizedTextResolvesFrenchAndFallsBackToEnglish() {
        val sample = LocalizedText(en = "English text", fr = "Texte français")
        assertEquals("English text", sample.en)
        assertEquals("Texte français", sample.fr)
        assertEquals("Texte français", sample.resolve("fr"))
        assertEquals("Texte français", sample.resolve("  FR-CA  "))
        assertEquals("English text", sample.resolve("en"))
        assertEquals("English text", sample.resolve(""))
        assertEquals("English text", sample.resolve(null))
    }

    @Test
    fun changelogReleasesAreNonEmptyOrderedAndMatchCurrentVersion() {
        val releases = AppChangelog.releases
        assertTrue(releases.size >= 3)
        assertTrue(Regex("""^\d+\.\d+\.\d+$""").matches(AppChangelog.latestVersion))
        assertEquals(RelaisBuildVersion.VERSION_NAME, AppChangelog.latestVersion)
        assertTrue(releases.first().sections.isNotEmpty())

        val versions = releases.map { it.version }
        assertEquals(versions.distinct().size, versions.size)

        for (rel in releases) {
            assertTrue(rel.version.isNotBlank())
            assertTrue(rel.date.isNotBlank())
            assertTrue(rel.title.en.isNotBlank())
            assertTrue(rel.title.fr.isNotBlank())
            assertTrue(rel.items.isNotEmpty())
            for (sec in rel.sections) {
                assertTrue(sec.heading.en.isNotBlank())
                assertTrue(sec.heading.fr.isNotBlank())
                assertTrue(sec.items.isNotEmpty())
            }
            for (item in rel.items) {
                assertTrue(item.en.isNotBlank())
                assertTrue(item.fr.isNotBlank())
            }
        }
    }

    @Test
    fun changelogRouteBackNavigationAndWiringInvariantsHold() {
        val nav = RelaisNavState(overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.CHANGELOG))
        assertEquals(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN), nav.navigateBack().overlay)

        val root = findRepoRoot()
        val settingsSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/SettingsScreen.kt").readText()
        val overlaySrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisOverlayHost.kt").readText()
        val gradleSrc = File(root, "app/build.gradle.kts").readText()
        val versionPropsSrc = File(root, "version.properties").readText()

        assertTrue(settingsSrc.contains("onOpenChangelog"))
        assertTrue(settingsSrc.contains("R.string.settings_changelog"))
        assertTrue(overlaySrc.contains("SettingsSubRoute.CHANGELOG"))
        assertTrue(overlaySrc.contains("ChangelogScreen("))
        assertTrue(gradleSrc.contains("version.properties"))
        assertTrue(versionPropsSrc.contains("versionName=${AppChangelog.latestVersion}"))
    }
}
