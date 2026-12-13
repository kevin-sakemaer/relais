package fr.sakemaer.relais.ui

import fr.sakemaer.relais.service.RelaisRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisHomeBrandLogoTest {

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
    fun homeTopAppBarUsesAnimatedBrandLogoAndPulsesOnInboundMessages() {
        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")

        val rootAppSrc = File(mainSrc, "ui/RelaisRootApp.kt").readText()
        val engineSrc = File(mainSrc, "service/RelaisNodeEngineCoordinator.kt").readText()
        val logoFile = File(mainSrc, "ui/components/RelaisBrandLogo.kt")

        assertTrue(
            "RelaisRootApp TopAppBar must render RelaisAnimatedBrandLogo(",
            rootAppSrc.contains("RelaisAnimatedBrandLogo("),
        )
        assertFalse(
            "RelaisRootApp Home TopAppBar must replace plain app_name text title with logo",
            rootAppSrc.contains("Text(stringResource(R.string.app_name))"),
        )
        assertTrue(
            "RelaisNodeEngineCoordinator must trigger RelaisRuntimeState.recordInboundMessagePulse()",
            engineSrc.contains("recordInboundMessagePulse()"),
        )
        assertTrue("RelaisBrandLogo.kt must exist", logoFile.isFile)
        val logoSrc = logoFile.readText()
        assertTrue(
            "RelaisBrandLogo must draw launcher background and foreground and animate on inboundMessagePulseSeq",
            logoSrc.contains("ic_launcher_foreground") &&
                logoSrc.contains("ic_launcher_background") &&
                logoSrc.contains("inboundMessagePulseSeq"),
        )
    }

    @Test
    fun recordInboundMessagePulseIncrementsSequenceMonotonicallyWithoutMutatingState() {
        val before = RelaisRuntimeState.snapshot.value
        val startSeq = before.inboundMessageSeq
        try {
            RelaisRuntimeState.update { it.copy(running = true, displayName = "Alice") }
            RelaisRuntimeState.recordInboundMessagePulse()
            val afterFirst = RelaisRuntimeState.snapshot.value
            assertEquals(startSeq + 1L, afterFirst.inboundMessageSeq)
            assertTrue(afterFirst.running)
            assertEquals("Alice", afterFirst.displayName)

            RelaisRuntimeState.recordInboundMessagePulse()
            assertEquals(startSeq + 2L, RelaisRuntimeState.snapshot.value.inboundMessageSeq)
        } finally {
            RelaisRuntimeState.update { before }
        }
    }
}
