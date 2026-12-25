pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://api.xposed.info/")
        maven("https://jitpack.io") {
            content {
                includeGroupByRegex("com\\.github\\.HChenX.*")
                includeGroup("com.github.getActivity")
            }
        }
    }
}

rootProject.name = "SuperLyricX"
include(":app")
include(":plugin-api")
include(":core-kernel")
include(":core-fingerprint")
include(":core-network")
include(":core-audio")
include(":core-plugin")
include(":core-service")
