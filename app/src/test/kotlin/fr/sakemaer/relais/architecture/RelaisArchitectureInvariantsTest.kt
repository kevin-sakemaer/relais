package fr.sakemaer.relais.architecture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisArchitectureInvariantsTest {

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
    fun allMainKotlinFilesStayWithin400Lines() {
        val repoRoot = findRepoRoot()
        val violations = ArrayList<String>()
        for (relRoot in listOf("app/src/main", "android-reticulum-runtime/src/main")) {
            val dir = File(repoRoot, relRoot)
            assertTrue("Missing $relRoot", dir.isDirectory)
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
                val count = f.readLines().size
                if (count > 400) {
                    violations += "${f.relativeTo(repoRoot).invariantSeparatorsPath} has $count lines (max 400)"
                }
            }
        }
        assertTrue("400-line ceiling violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun domainLayersContainZeroAndroidSqlOrMapLibreImports() {
        val repoRoot = findRepoRoot()
        val forbidden = listOf(
            "import android.",
            "import androidx.",
            "import java.sql.",
            "import org.maplibre.",
            "import java.awt.",
            "import javax.swing.",
        )
        val violations = ArrayList<String>()
        for (relRoot in listOf("app/src/main", "android-reticulum-runtime/src/main", "relais-shared/src/commonMain")) {
            File(repoRoot, relRoot).walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
                val rel = f.relativeTo(repoRoot).invariantSeparatorsPath
                if (rel.contains("/features/") && rel.contains("/domain/")) {
                    f.readLines().forEachIndexed { idx, raw ->
                        val line = raw.trim()
                        if (forbidden.any { line.startsWith(it) }) {
                            violations += "$rel:${idx + 1} forbidden domain import: $line"
                        }
                    }
                }
            }
        }
        assertTrue("Domain purity violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun runtimeLibraryDeclaresZeroLocationOrOtherPermissions() {
        val repoRoot = findRepoRoot()
        val manifest = File(repoRoot, "android-reticulum-runtime/src/main/AndroidManifest.xml").readText()
        assertFalse("Runtime library must never declare uses-permission", manifest.contains("uses-permission"))
        assertFalse("Runtime library must never mention LOCATION", manifest.contains("LOCATION"))
    }

    @Test
    fun publicAppHasZeroDependencyOnBlackoutLauncherOrDesignSystem() {
        val repoRoot = findRepoRoot()
        val gradleText = File(repoRoot, "app/build.gradle.kts").readText()
        assertFalse(gradleText.contains(":design-system"))
        assertFalse(gradleText.contains(":android-launcher"))
        assertFalse(gradleText.contains(":blackout-core"))
    }

    @Test
    fun publicServiceUsesRemoteMessagingNotDataSyncForAndroid15BootSafety() {
        val repoRoot = findRepoRoot()
        val manifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("FOREGROUND_SERVICE_REMOTE_MESSAGING"))
        assertTrue(manifest.contains("android:stopWithTask=\"false\""))
        assertFalse("Never use dataSync for boot-started persistent service", manifest.contains("dataSync"))
    }

    @Test
    fun releaseBuildUsesDedicatedReleaseSigningConfigNotDebug() {
        val repoRoot = findRepoRoot()
        val gradleText = File(repoRoot, "app/build.gradle.kts").readText()
        assertTrue(gradleText.contains("create(\"relaisRelease\")"))
        assertTrue(gradleText.contains("signingConfigs.findByName(\"relaisRelease\")"))
        assertTrue(gradleText.contains("Relais release signing is not configured"))
        val releaseBlock = gradleText.substringAfter("buildTypes {").substringAfter("release {").substringBefore("compileOptions")
        assertFalse("Release build must never use activeDebugSigningConfig", releaseBlock.contains("activeDebugSigningConfig"))
        assertTrue("Release build must use activeReleaseSigningConfig", releaseBlock.contains("activeReleaseSigningConfig"))
        assertTrue(gradleText.contains("namespace = \"fr.sakemaer.relais\""))
        assertTrue(gradleText.contains("applicationId = \"fr.sakemaer.relais\""))
    }

    @Test
    fun presentationLayersNeverImportDbDataOrServiceInternals() {
        val repoRoot = findRepoRoot()
        val dataImportRegex = Regex("""^import\s+fr\.sakemaer\.relais\.features\.[^.]+\.data\.""")
        val violations = ArrayList<String>()
        File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais/features")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { f ->
                val rel = f.relativeTo(repoRoot).invariantSeparatorsPath
                if (rel.contains("/presentation/")) {
                    f.readLines().forEachIndexed { idx, raw ->
                        val line = raw.trim()
                        val bad = line.startsWith("import fr.sakemaer.relais.data.db.") ||
                            line.startsWith("import fr.sakemaer.relais.service.") ||
                            dataImportRegex.containsMatchIn(line)
                        if (bad) {
                            violations += "$rel:${idx + 1} forbidden presentation import: $line"
                        }
                    }
                }
            }
        assertTrue(
            "Presentation layer coupling violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun noLegacyBlackoutPackageReferencesRemain() {
        val repoRoot = findRepoRoot()
        val violations = ArrayList<String>()
        val roots = listOf(
            "relais-core/src/main",
            "reticulum-core/src/main",
            "relais-lxst/src/main",
            "relais-video/src/main",
            "android-reticulum-runtime/src/main",
            "app/src/main",
        )
        for (relRoot in roots) {
            File(repoRoot, relRoot).walkTopDown().filter { it.isFile }.forEach { f ->
                val text = f.readText()
                if (text.contains("com.blackout")) {
                    violations += f.relativeTo(repoRoot).invariantSeparatorsPath
                }
            }
        }
        val proguard = File(repoRoot, "app/proguard-rules.pro")
        if (proguard.readText().contains("com.blackout")) {
            violations += "app/proguard-rules.pro"
        }
        assertTrue(
            "Legacy com.blackout references remain in:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun kover100PercentLineCoverageBoundsAreEnforcedAcrossPureModules() {
        val repoRoot = findRepoRoot()
        for (relBuild in listOf(
            "relais-core/build.gradle.kts",
            "relais-shared/build.gradle.kts",
            "android-reticulum-runtime/build.gradle.kts",
            "app/build.gradle.kts",
        )) {
            val content = File(repoRoot, relBuild).readText()
            assertTrue(
                "$relBuild must enforce minBound(100, CoverageUnit.LINE)",
                content.contains("minBound(100, CoverageUnit.LINE)"),
            )
        }
    }

    @Test
    fun proguardRulesEnableRealR8ShrinkingWithoutBlanketAppKeep() {
        val repoRoot = findRepoRoot()
        val proguard = File(repoRoot, "app/proguard-rules.pro").readText()
        assertFalse(
            "app/proguard-rules.pro must not bypass R8 with -keep class fr.sakemaer.relais.** { *; }",
            proguard.contains("-keep class fr.sakemaer.relais.** { *; }"),
        )
    }
}
