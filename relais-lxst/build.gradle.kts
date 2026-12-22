import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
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
    api(project(":reticulum-core"))
    api(project(":relais-core"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}

tasks.register("printInteropClasspath") {
    dependsOn("testClasses")
    doLast {
        val cp = sourceSets["test"].runtimeClasspath.asPath
        println("INTEROP_CP=$cp")
    }
}
