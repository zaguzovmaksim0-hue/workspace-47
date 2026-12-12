pluginManagement {
    repositories {
        // Resolve exactly one upstream metadata-only POM without a network probe.
        // The compiler and its transitive dependencies still use the verified repositories below.
        maven {
            name = "PinnedComposeMarker"
            url = uri(settingsDir.resolve("gradle/plugin-markers"))
            metadataSources { mavenPom() }
            content {
                includeVersion("org.jetbrains.kotlin.plugin.compose", "org.jetbrains.kotlin.plugin.compose.gradle.plugin", "2.4.21")
            }
        }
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
