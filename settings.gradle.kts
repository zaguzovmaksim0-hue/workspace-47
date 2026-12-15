import org.gradle.api.artifacts.verification.DependencyVerificationMode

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
        // Shared Actions egress can stay throttled across every retry. Prefer Google's
        // Central mirror for verified inputs; a missing module still falls through to Central.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            check(gradle.startParameter.dependencyVerificationMode == DependencyVerificationMode.STRICT)
            check(gradle.startParameter.writeDependencyVerifications.isEmpty())
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // UTP resolves its JUnit worker after emulator launch. Use the same verified
        // source here without retrying a device test or changing local repositories.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            check(gradle.startParameter.dependencyVerificationMode == DependencyVerificationMode.STRICT)
            check(gradle.startParameter.writeDependencyVerifications.isEmpty())
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        }
        mavenCentral()
    }
}

rootProject.name = "JuntaFirmaMobile"
include(":app")
