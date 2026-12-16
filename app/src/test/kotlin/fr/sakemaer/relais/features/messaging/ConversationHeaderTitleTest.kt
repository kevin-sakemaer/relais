package fr.sakemaer.relais.features.messaging

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConversationHeaderTitleTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun androidAndDesktopConversationHeadersResolveTitlesWithoutColdHexFlash() {
        val root = findRepoRoot()
        val hostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisConversationHost.kt").readText()
        val rootSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisRootApp.kt").readText()
        val splitSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisSplitShell.kt").readText()
        val desktopSrc = File(root, "desktop/src/main/kotlin/fr/sakemaer/relais/desktop/ui/DesktopApp.kt").readText()

        assertTrue(hostSrc.contains("initialTitle: String? = null"))
        assertTrue(hostSrc.contains("ConversationHeaderTitlePolicy.resolveTitle("))
        assertTrue(rootSrc.contains("initialTitle ="))
        assertTrue(splitSrc.contains("initialTitle ="))
        assertTrue(desktopSrc.contains("ConversationHeaderTitlePolicy.resolveTitle("))
    }
}
