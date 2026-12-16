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

rootProject.name = "LixhDevice"
include(":app", ":device-core", ":capability", ":accessibility", ":shizuku", ":task-runtime", ":vision", ":ocr", ":automation", ":device-transport")
