import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val generatedVpxResourcesDir = layout.buildDirectory.dir("relais-vpx-resources")
sourceSets.main {
    resources.srcDir(generatedVpxResourcesDir)
}

dependencies {
    implementation(project(":relais-shared"))
    implementation(project(":relais-video"))
    implementation(project(":relais-lxst"))
    implementation(project(":reticulum-core"))
    implementation(project(":relais-core"))

    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.koin.core)
    implementation(libs.sqlite.jdbc)
    implementation(libs.zxing.core)
    implementation(libs.openpnp.capture)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.koin.test)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.desktop.uiTestJUnit4)
}

compose.desktop {
    application {
        mainClass = "fr.sakemaer.relais.desktop.MainKt"

        nativeDistributions {
            val relaisVersionProps = Properties().apply {
                val file = rootProject.file("version.properties")
                require(file.isFile) { "Missing version.properties at repository root" }
                file.inputStream().use { load(it) }
            }
            val appVersion = relaisVersionProps.getProperty("versionName")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: error("Missing versionName in version.properties")
            val macSafeVersion = if (appVersion.startsWith("0.")) "1." + appVersion.removePrefix("0.") else appVersion
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "Relais"
            packageVersion = appVersion
            vendor = "Sakemaer"
            description = "Relais — Encrypted Reticulum, LXMF & LXST Messenger"
            modules(
                "java.sql",
                "java.desktop",
                "java.net.http",
                "java.logging",
                "jdk.crypto.ec",
                "java.naming",
            )
            linux {
                iconFile.set(rootProject.file("packaging/icons/relais.png"))
                shortcut = true
                menuGroup = "Network;InstantMessaging"
                appCategory = "Network"
            }
            macOS {
                bundleID = "fr.sakemaer.relais.desktop"
                packageVersion = macSafeVersion
                dmgPackageVersion = macSafeVersion
                packageBuildVersion = macSafeVersion
                iconFile.set(rootProject.file("packaging/icons/relais.icns"))
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSMicrophoneUsageDescription</key>
                        <string>Relais uses the microphone for encrypted voice notes and LXST voice calls.</string>
                        <key>NSCameraUsageDescription</key>
                        <string>Relais uses the camera for encrypted 1-to-1 video calls.</string>
                    """.trimIndent()
                }
            }
            windows {
                iconFile.set(rootProject.file("packaging/icons/relais.ico"))
                upgradeUuid = "7e4f8c2a-91d4-4b65-a3f0-5c18d9e2b401"
                menuGroup = "Relais"
                shortcut = true
                perUserInstall = true
            }
        }
    }
}

tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask>().configureEach {
    val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
    val hasObjcopy = !isLinux || System.getenv("PATH").orEmpty()
        .split(File.pathSeparator)
        .any { dir -> dir.isNotBlank() && File(dir, "objcopy").let { it.isFile && it.canExecute() } }
    if (!hasObjcopy) {
        @Suppress("UNCHECKED_CAST")
        val prop = javaClass.methods.firstOrNull { it.name.startsWith("getStripDebug") }
            ?.invoke(this) as? org.gradle.api.provider.Property<Boolean>
        prop?.set(false)
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("relais.disableOsNotifications", "true")
}
