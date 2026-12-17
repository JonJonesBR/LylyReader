pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        if (System.getenv("LYLY_ESPELHO_MAVEN") == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        }
        mavenCentral()
        maven { url = uri("https://chaquo.com/maven") }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (System.getenv("LYLY_ESPELHO_MAVEN") == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        }
        mavenCentral()
        maven { url = uri("https://chaquo.com/maven") }
    }
}

rootProject.name = "AudiobookGen"
include(":app")