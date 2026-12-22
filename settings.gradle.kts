pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "relais"

include(":relais-core")
include(":reticulum-core")
include(":relais-lxst")
include(":relais-video")
include(":relais-shared")
include(":android-reticulum-runtime")
include(":app")
include(":desktop")
