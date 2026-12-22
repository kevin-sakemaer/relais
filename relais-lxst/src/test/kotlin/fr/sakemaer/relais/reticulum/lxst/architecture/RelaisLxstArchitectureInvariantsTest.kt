package fr.sakemaer.relais.reticulum.lxst.architecture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisLxstArchitectureInvariantsTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "relais-lxst/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root from user.dir=${System.getProperty("user.dir")}")
    }

    @Test
    fun mainSources_respect400LineCeiling() {
        val repoRoot = findRepoRoot()
        val mainDir = File(repoRoot, "relais-lxst/src/main")
        assertTrue("Missing $mainDir", mainDir.isDirectory)
        val violations = ArrayList<String>()
        mainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val count = file.readLines().size
            if (count > 400) {
                violations += "${file.relativeTo(repoRoot).invariantSeparatorsPath} has $count lines (max 400)"
            }
        }
        assertTrue("Line ceiling violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun mainSources_stayPureJvmWithoutAndroidOrUiImports() {
        val repoRoot = findRepoRoot()
        val mainDir = File(repoRoot, "relais-lxst/src/main")
        val forbidden = listOf("import android.", "import androidx.", "import java.awt.", "import javax.swing.", "import java.sql.")
        val violations = ArrayList<String>()
        mainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trimStart()
                if (forbidden.any { trimmed.startsWith(it) }) {
                    violations += "${file.relativeTo(repoRoot).invariantSeparatorsPath}:${idx + 1} -> $trimmed"
                }
            }
        }
        assertTrue("Purity violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun mainSources_containOnlyTelephonyAndCarryMarkQvistAttributionHeaders() {
        val repoRoot = findRepoRoot()
        val mainDir = File(repoRoot, "relais-lxst/src/main")
        val files = mainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected LXST telephony sources in :relais-lxst", files.isNotEmpty())
        for (file in files) {
            val rel = file.relativeTo(repoRoot).invariantSeparatorsPath
            assertFalse("Video code must stay isolated in :relais-video, found $rel", rel.contains("/video/"))
            val text = file.readText(Charsets.UTF_8)
            assertTrue("$rel must credit Copyright (c) Mark Qvist", text.contains("Copyright (c) Mark Qvist"))
            assertTrue("$rel must reference CC BY-NC-ND 4.0", text.contains("CC BY-NC-ND 4.0"))
        }
    }

    @Test
    fun licenseAndAttributionNotices_areProminentAndFreeOfBlackBoxWording() {
        val repoRoot = findRepoRoot()

        val rootLicense = File(repoRoot, "LICENSE").readText(Charsets.UTF_8)
        assertTrue(rootLicense.contains("CC BY-NC-SA 4.0"))
        assertTrue(rootLicense.contains("CC BY-NC-ND 4.0"))
        assertTrue(rootLicense.contains("Mark Qvist"))
        assertTrue(rootLicense.contains(":relais-lxst"))
        assertTrue(rootLicense.contains(":reticulum-core"))

        val rnsLicense = File(repoRoot, "reticulum-core/LICENSE").readText(Charsets.UTF_8)
        assertTrue(rnsLicense.contains("Reticulum License"))
        assertTrue(rnsLicense.contains("Copyright (c) 2016-2026 Mark Qvist"))

        val lxstLicense = File(repoRoot, "relais-lxst/LICENSE").readText(Charsets.UTF_8)
        val lxstNotice = File(repoRoot, "relais-lxst/NOTICE").readText(Charsets.UTF_8)
        for (doc in listOf(lxstLicense, lxstNotice)) {
            assertTrue(doc.contains("Copyright (c) Mark Qvist"))
            assertTrue(doc.contains("CC BY-NC-ND 4.0"))
            assertTrue(doc.contains("https://github.com/markqvist/LXST"))
        }

        val videoLicense = File(repoRoot, "relais-video/LICENSE").readText(Charsets.UTF_8)
        assertTrue(videoLicense.contains("CC BY-NC-SA 4.0"))
        assertTrue(videoLicense.contains("Copyright (c) 2026 Kevin Segaud"))

        val rootNotice = File(repoRoot, "NOTICE").readText(Charsets.UTF_8)
        val readme = File(repoRoot, "README.md").readText(Charsets.UTF_8)
        for (doc in listOf(rootNotice, readme)) {
            assertTrue(doc.contains("Copyright (c) Mark Qvist"))
            assertTrue(doc.contains("CC BY-NC-ND 4.0"))
        }

        val checkedPaths = listOf(
            "LICENSE",
            "NOTICE",
            "README.md",
            "AGENTS.md",
            "ARCHITECTURE.md",
            "reticulum-core/LICENSE",
            "relais-lxst/LICENSE",
            "relais-lxst/NOTICE",
            "relais-video/LICENSE",
            "scripts/interop/requirements-spec.txt",
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedOpenSourceNotices.kt",
        )
        val forbiddenTerms = listOf("black-box", "black box", "wire reference only")
        val hits = ArrayList<String>()
        for (rel in checkedPaths) {
            val lower = File(repoRoot, rel).readText(Charsets.UTF_8).lowercase()
            for (term in forbiddenTerms) {
                if (lower.contains(term)) hits += "$rel contains forbidden term '$term'"
            }
        }
        assertTrue("Forbidden wording detected:\n${hits.joinToString("\n")}", hits.isEmpty())
    }
}
