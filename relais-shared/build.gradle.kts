import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import org.w3c.dom.Element
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kover)
}

val generatedStringsDir = layout.buildDirectory.dir("generated/relaisStrings/commonMain/kotlin")
val generatedBuildVersionDir = layout.buildDirectory.dir("generated/relaisVersion/commonMain/kotlin")

val generateRelaisBuildVersion by tasks.registering {
    val versionPropsFile = rootProject.layout.projectDirectory.file("version.properties")
    val outFile = generatedBuildVersionDir.map { it.file("fr/sakemaer/relais/shared/core/RelaisBuildVersion.kt") }
    inputs.file(versionPropsFile)
    outputs.dir(generatedBuildVersionDir)

    doLast {
        val props = Properties().apply {
            versionPropsFile.asFile.inputStream().use { load(it) }
        }
        val versionName = props.getProperty("versionName")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: error("Missing versionName in version.properties")
        val versionCode = props.getProperty("versionCode")?.trim()
            ?.toIntOrNull()
            ?: error("Missing or invalid versionCode in version.properties")
        val out = outFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(
            """
            package fr.sakemaer.relais.shared.core

            /** Generated from root version.properties (single source of truth for Android, Desktop, scripts & packaging). */
            object RelaisBuildVersion {
                const val VERSION_NAME: String = "$versionName"
                const val VERSION_CODE: Int = $versionCode
            }
            """.trimIndent() + "\n",
            Charsets.UTF_8,
        )
    }
}

val generateSharedStrings by tasks.registering {
    val enXml = rootProject.layout.projectDirectory.file("app/src/main/res/values/strings.xml")
    val frXml = rootProject.layout.projectDirectory.file("app/src/main/res/values-fr/strings.xml")
    val outFile = generatedStringsDir.map { it.file("fr/sakemaer/relais/shared/i18n/SharedStringsCatalog.kt") }
    inputs.files(enXml, frXml)
    outputs.dir(generatedStringsDir)

    doLast {
        fun parseStrings(file: java.io.File): LinkedHashMap<String, String> {
            val map = LinkedHashMap<String, String>()
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                val key = el.getAttribute("name")?.trim().orEmpty()
                if (key.isEmpty()) continue
                val raw = el.textContent.orEmpty()
                val unescaped = raw
                    .replace("\\'", "'")
                    .replace("\\\"", "\"")
                    .replace("\\n", "\n")
                    .replace("\\\\", "\\")
                map[key] = unescaped
            }
            return map
        }

        fun ktEscape(s: String): String = buildString(s.length + 8) {
            append('"')
            for (ch in s) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '$' -> append("\\$")
                    else -> append(ch)
                }
            }
            append('"')
        }

        val enMap = parseStrings(enXml.asFile)
        val frMap = parseStrings(frXml.asFile)
        val out = outFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(
            buildString {
                appendLine("package fr.sakemaer.relais.shared.i18n")
                appendLine()
                appendLine("import java.util.Locale")
                appendLine()
                appendLine("/** Generated from app/src/main/res/values and values-fr strings.xml so Desktop and Android share 100% of EN/FR strings. */")
                appendLine("object SharedStringsCatalog {")
                appendLine("    val en: Map<String, String> = mapOf(")
                for ((k, v) in enMap) {
                    appendLine("        ${ktEscape(k)} to ${ktEscape(v)},")
                }
                appendLine("    )")
                appendLine()
                appendLine("    val fr: Map<String, String> = mapOf(")
                for ((k, v) in frMap) {
                    appendLine("        ${ktEscape(k)} to ${ktEscape(v)},")
                }
                appendLine("    )")
                appendLine()
                appendLine("    fun resolve(key: String, languageTag: String = Locale.getDefault().language): String {")
                appendLine("        val useFr = languageTag.trim().lowercase(Locale.ROOT).startsWith(\"fr\")")
                appendLine("        return if (useFr) (fr[key] ?: en[key] ?: key) else (en[key] ?: key)")
                appendLine("    }")
                appendLine()
                appendLine("    fun format(key: String, vararg args: Any, languageTag: String = Locale.getDefault().language): String {")
                appendLine("        val tpl = resolve(key, languageTag)")
                appendLine("        return if (args.isEmpty()) tpl else runCatching { String.format(Locale.getDefault(), tpl, *args) }.getOrDefault(tpl)")
                appendLine("    }")
                appendLine("}")
            },
            Charsets.UTF_8,
        )
    }
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generatedStringsDir)
            kotlin.srcDir(generatedBuildVersionDir)
            dependencies {
                api(project(":relais-core"))
                api(project(":reticulum-core"))
                api(project(":relais-lxst"))
                api(project(":relais-video"))
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.materialIconsExtended)
                implementation(compose.ui)
                implementation(libs.kotlinx.coroutines.core)
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        val desktopTest by getting {
            dependencies {
                implementation(libs.junit)
            }
        }
    }
}

tasks.withType<KotlinCompilationTask<*>>().configureEach {
    dependsOn(generateSharedStrings)
    dependsOn(generateRelaisBuildVersion)
}

android {
    namespace = "fr.sakemaer.relais.shared"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kover {
    reports {
        filters {
            includes {
                classes("fr.sakemaer.relais.features.*.domain.*")
            }
        }
        verify {
            rule("relais-shared pure domain must have 100% line coverage") {
                minBound(100, CoverageUnit.LINE)
            }
        }
    }
}
