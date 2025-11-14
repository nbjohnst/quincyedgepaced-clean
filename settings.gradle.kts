// settings.gradle (Groovy)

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
        // Keep order: Google first for Android/Play/ML; Maven Central for everything else
        google()
        mavenCentral()
    }
}

rootProject.name = "quincyedgepaced"
include(":app")
