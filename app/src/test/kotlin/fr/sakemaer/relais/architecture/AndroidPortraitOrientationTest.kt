package fr.sakemaer.relais.architecture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AndroidPortraitOrientationTest {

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
    fun allDeclaredActivitiesLockScreenOrientationToPortrait() {
        val manifest = File(findRepoRoot(), "app/src/main/AndroidManifest.xml").readText()
        val activityTags = Regex("<activity\\b[^>]*>", RegexOption.DOT_MATCHES_ALL)
            .findAll(manifest)
            .map { it.value }
            .toList()

        assertTrue(
            "Expected at least RelaisMainActivity and RelaisCallActivity, found ${activityTags.size}",
            activityTags.size >= 2,
        )
        assertTrue(manifest.contains("fr.sakemaer.relais.RelaisMainActivity"))
        assertTrue(manifest.contains("fr.sakemaer.relais.features.calls.presentation.RelaisCallActivity"))

        for (tag in activityTags) {
            assertTrue(
                "Every Android activity must lock android:screenOrientation=\"portrait\":\n$tag",
                tag.contains("""android:screenOrientation="portrait""""),
            )
            assertFalse(
                "Android activity must not allow landscape/sensor orientation:\n$tag",
                Regex("""android:screenOrientation="(landscape|sensor|fullSensor|unspecified)"""").containsMatchIn(tag),
            )
        }
    }
}
