import java.util.Properties
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kover)
}

val relaisLocalProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

val relaisVersionProperties = Properties().apply {
    val file = rootProject.file("version.properties")
    require(file.isFile) { "Missing version.properties at repository root" }
    file.inputStream().use { load(it) }
}
val relaisVersionName = relaisVersionProperties.getProperty("versionName")?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: error("Missing versionName in version.properties")
val relaisVersionCode = relaisVersionProperties.getProperty("versionCode")?.trim()
    ?.toIntOrNull()
    ?: error("Missing or invalid versionCode in version.properties")

fun signingProp(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: relaisLocalProperties.getProperty(propName)?.takeIf { it.isNotBlank() }

val explicitReleaseKeystorePath = signingProp("RELAIS_KEYSTORE_FILE", "relais.keystore.file")
val projectLocalReleaseKeystore = rootProject.file(".signing/relais-release.keystore")
val resolvedReleaseKeystoreFile = when {
    explicitReleaseKeystorePath != null -> rootProject.file(explicitReleaseKeystorePath).takeIf { it.isFile }
    projectLocalReleaseKeystore.isFile -> projectLocalReleaseKeystore
    else -> null
}
val releaseStorePassword = signingProp("RELAIS_KEYSTORE_PASSWORD", "relais.keystore.password")
val releaseKeyAlias = signingProp("RELAIS_KEY_ALIAS", "relais.key.alias") ?: "relais-release"
val releaseKeyPassword = signingProp("RELAIS_KEY_PASSWORD", "relais.key.password") ?: releaseStorePassword

android {
    namespace = "fr.sakemaer.relais"
    compileSdk = 35

    defaultConfig {
        applicationId = "fr.sakemaer.relais"
        minSdk = 26
        targetSdk = 35
        versionCode = relaisVersionCode
        versionName = relaisVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
    }

    lint {
        disable += "NullSafeMutableLiveData"
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                "META-INF/NOTICE.md",
                "META-INF/DEPENDENCIES",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }

    signingConfigs {
        if (resolvedReleaseKeystoreFile != null && !releaseStorePassword.isNullOrBlank()) {
            create("relaisRelease") {
                storeFile = resolvedReleaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    val activeDebugSigningConfig = signingConfigs.getByName("debug")
    val activeReleaseSigningConfig = signingConfigs.findByName("relaisRelease")

    buildTypes {
        debug {
            signingConfig = activeDebugSigningConfig
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (activeReleaseSigningConfig != null) {
                signingConfig = activeReleaseSigningConfig
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":android-reticulum-runtime"))
    implementation(project(":relais-shared"))
    implementation(project(":relais-video"))
    implementation(project(":relais-lxst"))
    implementation(project(":reticulum-core"))
    implementation(project(":relais-core"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.transformer)
    implementation(libs.androidx.media3.effect)

    implementation(libs.maplibre.android)
    implementation(libs.zxing.core)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.koin.test)
    testImplementation(libs.koin.test.junit4)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

tasks.matching { it.name in setOf("assembleRelease", "packageRelease", "bundleRelease") }.configureEach {
    doFirst {
        if (resolvedReleaseKeystoreFile == null || releaseStorePassword.isNullOrBlank()) {
            throw GradleException(
                "Relais release signing is not configured. Provide RELAIS_KEYSTORE_FILE / RELAIS_KEYSTORE_PASSWORD " +
                    "(or relais.keystore.* in local.properties).",
            )
        }
    }
}

tasks.matching { it.name.startsWith("connected") && it.name.endsWith("AndroidTest") }.configureEach {
    doFirst {
        if (project.findProperty("allowDestructiveConnectedAndroidTest") != "true") {
            throw GradleException(
                "BLOCKED: connectedAndroidTest wipes app data/Keystore. Use am instrument instead.",
            )
        }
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
            rule("app pure domain must have 100% line coverage") {
                minBound(100, CoverageUnit.LINE)
            }
        }
    }
}
