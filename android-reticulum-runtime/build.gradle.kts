import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.kover)
}

android {
    namespace = "fr.sakemaer.relais.reticulum.runtime"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    lint {
        disable += "NullSafeMutableLiveData"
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
    api(project(":reticulum-core"))
    api(project(":relais-lxst"))
    api(project(":relais-video"))
    api(project(":relais-core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.zxing.core)
    implementation(libs.androidx.core.ktx)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}

kover {
    reports {
        filters {
            includes {
                classes("fr.sakemaer.relais.reticulum.*.domain.*")
            }
        }
        verify {
            rule("android-reticulum-runtime pure domain must have 100% line coverage") {
                minBound(100, CoverageUnit.LINE)
            }
        }
    }
}
