package fr.sakemaer.relais.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisLauncherIconInvariantsTest {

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
    fun adaptiveAndRoundIconsUseDedicatedMonochromeLayerAndValidVectors() {
        val resDir = File(findRepoRoot(), "app/src/main/res")

        for (mipmap in listOf("mipmap-anydpi-v26/ic_launcher.xml", "mipmap-anydpi-v26/ic_launcher_round.xml")) {
            val content = File(resDir, mipmap).readText()
            assertTrue("$mipmap must reference dedicated monochrome drawable", content.contains("@drawable/ic_launcher_monochrome"))
            assertFalse("$mipmap must not reuse colored foreground as monochrome", content.contains("<monochrome android:drawable=\"@drawable/ic_launcher_foreground\""))
        }

        val bg = File(resDir, "drawable/ic_launcher_background.xml").readText()
        assertTrue(bg.contains("108dp") && bg.contains("<gradient"))

        val fg = File(resDir, "drawable/ic_launcher_foreground.xml").readText()
        assertTrue(fg.contains("108dp") && fg.contains("#FFFFFF") && fg.contains("#D6F6F2"))

        val mono = File(resDir, "drawable/ic_launcher_monochrome.xml").readText()
        assertTrue(mono.contains("108dp"))
        val colors = Regex("#[0-9A-Fa-f]{6,8}").findAll(mono).map { it.value.uppercase() }.toSet()
        assertTrue("Monochrome drawable must only use #000000, found $colors", colors == setOf("#000000"))

        val stat = File(resDir, "drawable/ic_stat_relais.xml").readText()
        assertTrue(stat.contains("24dp") && stat.contains("#FFFFFF"))
    }
}
