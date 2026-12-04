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
include(":app", ":core:designsystem", ":core:database", ":media:scanner", ":media:playback", ":core:security", ":repository:api", ":repository:subsonic", ":repository:jellyfin", ":repository:jsoncatalog", ":repository:openformats", ":repository:declarative", ":repository:manager", ":extension:core", ":repository:files")
