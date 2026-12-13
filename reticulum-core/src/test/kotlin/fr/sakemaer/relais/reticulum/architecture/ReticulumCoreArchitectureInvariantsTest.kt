package fr.sakemaer.relais.reticulum.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReticulumCoreArchitectureInvariantsTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "reticulum-core/build.gradle.kts").isFile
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
        val mainDir = File(repoRoot, "reticulum-core/src/main")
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
        val mainDir = File(repoRoot, "reticulum-core/src/main")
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
}
