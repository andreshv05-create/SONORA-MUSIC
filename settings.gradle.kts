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

rootProject.name = "SONORA"
include(":app", ":core:designsystem", ":core:database", ":media:scanner", ":media:playback", ":provider:subsonic", ":core:security")
