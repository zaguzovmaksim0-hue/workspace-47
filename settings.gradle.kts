pluginManagement {
    repositories {
        // The pinned Kotlin Compose marker is on Maven Central, not Google Maven.
        // Skip just this miss; keep Android plugin and runtime repositories intact.
        google {
            content {
                excludeModule("org.jetbrains.kotlin.plugin.compose", "org.jetbrains.kotlin.plugin.compose.gradle.plugin")
            }
        }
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

rootProject.name = "JuntaFirmaMobile"
include(":app")
