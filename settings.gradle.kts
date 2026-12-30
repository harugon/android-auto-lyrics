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

rootProject.name = "android-auto-lyrics"

include(":app")
include(":core:model")
include(":core:lyrics")
include(":core:playback")
include(":core:storage")
include(":updater")
