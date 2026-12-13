import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kover)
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

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}

kover {
    reports {
        filters {
            includes {
                packages("fr.sakemaer.relais.core")
            }
        }
        verify {
            rule("relais-core pure Kotlin must have 100% line coverage") {
                minBound(100, CoverageUnit.LINE)
            }
        }
    }
}
