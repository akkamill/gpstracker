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
    }
}

rootProject.name = "gpstracker"
// The Android app needs the Android SDK. The server image is built in Docker without one
// (-PserverOnly=true, see server/Dockerfile), so there the app is left out.
if (providers.gradleProperty("serverOnly").orNull != "true") {
    include(":app")
}
include(":tracing")
include(":model")
include(":telematics")
include(":domain")
include(":simulator")
include(":server")
