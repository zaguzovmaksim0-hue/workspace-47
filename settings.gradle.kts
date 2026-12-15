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
        // The marker above is local, but resolving its implementation can exhaust
        // all bounded retries on Central before even the first Gradle task starts.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2")
            content { includeVersion("org.jetbrains.kotlin", "compose-compiler-gradle-plugin", "2.4.21") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Espresso and the JUnit runtime of AGP's UTP worker hit Central throttling on fresh
        // devices. The worker resolves after emulator launch; never retry a device test.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2")
            content {
                includeVersion("com.google.errorprone", "error_prone_annotations", "2.30.0")
                includeVersion("org.junit", "junit-bom", "5.13.3")
                includeVersion("org.junit.platform", "junit-platform-launcher", "1.13.3")
                includeVersion("org.junit.platform", "junit-platform-engine", "1.13.3")
                includeVersion("org.junit.platform", "junit-platform-commons", "1.13.3")
                includeVersion("org.opentest4j", "opentest4j", "1.3.0")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "JuntaFirmaMobile"
include(":app")
