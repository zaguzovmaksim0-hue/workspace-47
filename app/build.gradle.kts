import java.net.IDN
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.dsl.LockMode
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.diagnostics.DependencyReportTask
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val runtimeDependencyLockConfigurations = setOf(
    "debugRuntimeClasspath",
    "qaRuntimeClasspath",
    "releaseRuntimeClasspath",
    "optimizedRuntimeClasspath",
)

dependencyLocking {
    lockMode.set(LockMode.STRICT)
}

configurations.configureEach {
    if (name in runtimeDependencyLockConfigurations) {
        resolutionStrategy.activateDependencyLocking()
    }
}

fun org.gradle.api.provider.ProviderFactory.secretValue(name: String): String? =
    gradleProperty(name)
        .orElse(environmentVariable(name))
        .orNull
        ?.takeIf(String::isNotEmpty)

fun quotedBuildConfigString(value: String): String {
    require(value.none(Char::isISOControl)) { "Control characters are not allowed in BuildConfig strings." }
    return buildString(value.length + 2) {
        append('"')
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                else -> append(character)
            }
        }
        append('"')
    }
}

fun validRelayHost(value: String): Boolean {
    if (value.isBlank() || value.length > 253 || value.any(Char::isISOControl)) return false
    if (value != value.lowercase(Locale.ROOT) || value.endsWith('.') || value == "localhost") return false
    if (value.contains(':') || value.matches(Regex("[0-9.]+"))) return false
    val ascii = runCatching { IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES) }.getOrNull()
        ?: return false
    if (ascii != value || '.' !in ascii) return false
    return ascii.split('.').all { label ->
        label.isNotEmpty() && label.length <= 63 &&
            label.first().isLetterOrDigit() && label.last().isLetterOrDigit()
    }
}

fun parseRelayPins(value: String): List<String>? {
    if (value.any(Char::isISOControl)) return null
    val pins = value.split(',').map(String::trim).filter(String::isNotEmpty).distinct()
    if (pins.size < 2) return null
    val valid = pins.all { pin ->
        if (!pin.startsWith("sha256/")) return@all false
        val encoded = pin.removePrefix("sha256/")
        val decoded = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
            ?: return@all false
        decoded.size == 32 && Base64.getEncoder().encodeToString(decoded) == encoded
    }
    return pins.takeIf { valid }
}

fun parseAndroidVersion(text: String): Pair<Int, String> {
    val match = requireNotNull(
        Regex(
            """versionCode=([1-9][0-9]*)\r?\nversionName=((?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*))(?:\r?\n)?""",
        ).matchEntire(text),
    ) { "Expected canonical versionCode/versionName lines in version.properties" }
    val code = match.groupValues[1].toIntOrNull()
    require(code != null && code in 24..2_100_000_000) {
        "versionCode must be an integer from published floor 24 to 2100000000"
    }
    return code to match.groupValues[2]
}

val androidVersionFile = rootProject.layout.projectDirectory.file("version.properties")
val androidVersion = parseAndroidVersion(providers.fileContents(androidVersionFile).asText.get())

val siteProfileCatalogFile = rootProject.layout.projectDirectory.file("config/site_profiles_v1.json")
val siteProfileCatalogSha256 = providers.fileContents(siteProfileCatalogFile).asBytes.map { bytes ->
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(separator = "") { byte -> "%02x".format(byte) }
}

val qaRelayHostInput = providers.secretValue("JFM_WS024_QA_RELAY_HOST")
val qaRelayPortInput = providers.secretValue("JFM_WS024_QA_RELAY_PORT")
val qaRelayPinsInput = providers.secretValue("JFM_WS024_QA_RELAY_SPKI_PINS")
val qaTunnelTupleSupplied = listOf(qaRelayHostInput, qaRelayPortInput, qaRelayPinsInput).any { it != null }
val qaRelayPortParsed = qaRelayPortInput?.toIntOrNull()
val qaRelayPort = qaRelayPortParsed ?: 443
val qaRelayPins = qaRelayPinsInput?.let(::parseRelayPins)
val qaRelayPortValid = qaRelayPortInput == null || qaRelayPortParsed != null
val qaTunnelConfigured = qaRelayHostInput?.let(::validRelayHost) == true &&
    qaRelayPortValid &&
    qaRelayPort in 1..65535 &&
    qaRelayPins != null
if (qaTunnelTupleSupplied && !qaTunnelConfigured) {
    throw GradleException(
        "Invalid WS024 QA relay configuration. Supply a canonical host, a port in 1..65535 " +
            "and at least two distinct canonical SHA-256 SPKI pins.",
    )
}
val qaRelayHost = qaRelayHostInput.takeIf { qaTunnelConfigured }.orEmpty()
val qaRelayPinsValue = qaRelayPins.takeIf { qaTunnelConfigured }.orEmpty().joinToString(",")

val releaseStoreFilePath = providers.secretValue("JFM_RELEASE_STORE_FILE")
val releaseStorePassword = providers.secretValue("JFM_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = providers.secretValue("JFM_RELEASE_KEY_ALIAS")
val releaseKeyPassword = providers.secretValue("JFM_RELEASE_KEY_PASSWORD")
val releaseSigningConfigured = listOf(
    releaseStoreFilePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { it != null }

abstract class SiteProfileCatalogResourceTask : DefaultTask() {
    @get:InputFile
    abstract val catalogFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copyCatalog() {
        val source = catalogFile.get().asFile
        val target = outputDir.get()
            .file("dev/junta/firmamobile/profile/site_profiles_v1.json")
            .asFile
        target.parentFile.mkdirs()
        source.copyTo(target, overwrite = true)
    }
}

val siteProfileCatalogResourceTask = tasks.register<SiteProfileCatalogResourceTask>(
    "generateSiteProfileCatalogResource",
) {
    group = "build"
    description = "Copies the site profile catalog as a Java classpath resource."
    catalogFile.set(siteProfileCatalogFile)
    outputDir.set(layout.buildDirectory.dir("generated/siteProfileCatalog/resources"))
}

val verifyRuntimeDependencyLocks by tasks.registering {
    group = "verification"
    description = "Verifies the exact locked Android runtime dependency graphs."
    notCompatibleWithConfigurationCache(
        "Resolves selected runtime configurations at execution time",
    )

    doLast {
        runtimeDependencyLockConfigurations.sorted().forEach { configurationName ->
            val configuration = configurations.findByName(configurationName)
                ?: throw GradleException("Missing runtime configuration: $configurationName")
            check(configuration.isCanBeResolved) {
                "Runtime configuration is not resolvable: $configurationName"
            }
            configuration.incoming.artifactView { }.files.files.size
        }
    }
}

/** Resolve only external archives. No app build, unit tests, lint or signing in this retryable step. */
tasks.register("prepareDailyUnitTestDependencies") {
    group = "verification"
    description = "Prepares the verified external dependencies needed for the optimized unit tests."
    notCompatibleWithConfigurationCache("Resolves the optimized unit test classpath at execution time")
    doLast {
        val artifacts = configurations.getByName("optimizedUnitTestRuntimeClasspath")
            .incoming.artifactView { componentFilter { it is ModuleComponentIdentifier } }
        check(artifacts.files.files.isNotEmpty()) { "Missing optimized unit test dependencies" }
    }
}

// Use the same Gradle report as :app:dependencies --configuration, without two extra JVMs.
listOf("optimized", "release").forEach { variant ->
    val report = layout.buildDirectory.file("reports/runtime-licenses/$variant-graph.txt")
    tasks.register<DependencyReportTask>("${variant}RuntimeLicenseGraph") {
        group = "verification"
        dependsOn(verifyRuntimeDependencyLocks)
        setConfiguration("${variant}RuntimeClasspath")
        outputFile = report.get().asFile
        doNotTrackState("Always render this invocation's verified runtime graph")
    }
}

val verifyReleaseSigning by tasks.registering {
    group = "verification"
    description = "Fails unless a private release signing configuration is available."

    doLast {
        if (!releaseSigningConfigured) {
            throw GradleException(
                "Private release signing is required. Set JFM_RELEASE_STORE_FILE, " +
                    "JFM_RELEASE_STORE_PASSWORD, JFM_RELEASE_KEY_ALIAS and " +
                    "JFM_RELEASE_KEY_PASSWORD as Gradle properties or environment variables.",
            )
        }
        val storeFile = rootProject.file(requireNotNull(releaseStoreFilePath))
        if (!storeFile.isFile) {
            throw GradleException("Release keystore does not exist: ${storeFile.absolutePath}")
        }
    }
}

android {
    namespace = "dev.junta.firmamobile"
    compileSdk = 37

    // Instrumented security tests must exercise the installable QA variant,
    // not the default debug variant.
    testBuildType = "qa"

    defaultConfig {
        applicationId = "dev.junta.firmamobile"
        minSdk = 26
        targetSdk = 36
        versionCode = androidVersion.first
        versionName = androidVersion.second

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField(
            "String",
            "SITE_PROFILE_CATALOG_SHA256",
            quotedBuildConfigString(siteProfileCatalogSha256.get()),
        )
        buildConfigField("boolean", "ALLOW_QA_PROFILES", "false")
        buildConfigField("boolean", "ALLOW_UNVERIFIED_PROFILES", "false")
        buildConfigField("boolean", "ENABLE_WEBVIEW_CONTENTS_DEBUGGING", "false")
        buildConfigField("boolean", "ENABLE_WS024_QA_TUNNEL", "false")
        buildConfigField("String", "WS024_QA_RELAY_HOST", quotedBuildConfigString(""))
        buildConfigField("int", "WS024_QA_RELAY_PORT", "443")
        buildConfigField("String", "WS024_QA_RELAY_SPKI_PINS", quotedBuildConfigString(""))
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/LICENSE.md"
        }
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("privateRelease") {
                storeFile = rootProject.file(requireNotNull(releaseStoreFilePath))
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            buildConfigField("boolean", "ALLOW_QA_PROFILES", "true")
            buildConfigField("boolean", "ENABLE_WEBVIEW_CONTENTS_DEBUGGING", "true")
            buildConfigField("boolean", "ENABLE_WS024_QA_TUNNEL", "false")
            buildConfigField("String", "WS024_QA_RELAY_HOST", quotedBuildConfigString(""))
            buildConfigField("int", "WS024_QA_RELAY_PORT", "443")
            buildConfigField("String", "WS024_QA_RELAY_SPKI_PINS", quotedBuildConfigString(""))
        }
        create("qa") {
            initWith(getByName("debug"))
            matchingFallbacks += listOf("debug")
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            versionNameSuffix = "-qa"
            buildConfigField("boolean", "ALLOW_QA_PROFILES", "true")
            buildConfigField("boolean", "ENABLE_WEBVIEW_CONTENTS_DEBUGGING", "false")
            buildConfigField("boolean", "ENABLE_WS024_QA_TUNNEL", qaTunnelConfigured.toString())
            buildConfigField("String", "WS024_QA_RELAY_HOST", quotedBuildConfigString(qaRelayHost))
            buildConfigField("int", "WS024_QA_RELAY_PORT", qaRelayPort.toString())
            buildConfigField("String", "WS024_QA_RELAY_SPKI_PINS", quotedBuildConfigString(qaRelayPinsValue))
        }
        release {
            isDebuggable = false
            signingConfig = signingConfigs.findByName("privateRelease")
            buildConfigField("boolean", "ALLOW_QA_PROFILES", "false")
            // Explicit maintainer choice: retain existing capabilities without QA diagnostics.
            buildConfigField("boolean", "ALLOW_UNVERIFIED_PROFILES", "true")
            buildConfigField("boolean", "ENABLE_WEBVIEW_CONTENTS_DEBUGGING", "false")
            buildConfigField("boolean", "ENABLE_WS024_QA_TUNNEL", "false")
            buildConfigField("String", "WS024_QA_RELAY_HOST", quotedBuildConfigString(""))
            buildConfigField("int", "WS024_QA_RELAY_PORT", "443")
            buildConfigField("String", "WS024_QA_RELAY_SPKI_PINS", quotedBuildConfigString(""))
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildTypes.create("optimized") {
        initWith(buildTypes.getByName("release"))
        matchingFallbacks += listOf("release")
        signingConfig = signingConfigs.getByName("debug")
        versionNameSuffix = ""
        isDebuggable = false
        // Restore the known-compatible WebView path until R8 device coverage exists.
        isMinifyEnabled = false
        // Retain existing profile availability, without debug receivers or disk logging.
        buildConfigField("boolean", "ALLOW_QA_PROFILES", "true")
    }

    sourceSets {
        getByName("testDebug") { kotlin.directories.add("src/testDevelopment/java") }
        getByName("testQa") { kotlin.directories.add("src/testDevelopment/java") }
        getByName("optimized") {
            kotlin.directories.add("src/release/java")
        }
        getByName("qa") {
            manifest.srcFile("src/debug/AndroidManifest.xml")
            kotlin.directories.add("src/debug/java")
            res.directories.add("src/debug/res")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        // Phase 1 intentionally validates the brief-pinned API 36 contract.
        disable += "OldTargetApi"
        // The wrapper and dependency versions are an exact, compatibility-tested matrix.
        disable += setOf(
            "AndroidGradlePluginVersion",
            "GradleDependency",
            "NewerVersionAvailable",
        )
    }
}

val javaToolchains = extensions.getByType<org.gradle.jvm.toolchain.JavaToolchainService>()

val robolectricSdkDirectory = providers.environmentVariable("W47_ROBOLECTRIC_DIR")
tasks.withType<Test>().configureEach {
    if (System.getenv("CI") == "true") {
        maxHeapSize = "2g"
        maxParallelForks = if (System.getenv("W47_CI_TEST_FORKS") == "2") 2 else 1
    }
    robolectricSdkDirectory.orNull?.let {
        systemProperty("robolectric.dependency.dir", it)
        systemProperty("robolectric.offline", "true")
    }
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    // Robolectric 4.17 needs SharedSecrets for file-descriptor interception on JDK 21.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    javaLauncher.set(
        javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        },
    )
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variantBuilder ->
        variantBuilder.hostTests[
            com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE
        ]?.enable = true
    }
    beforeVariants(selector().withBuildType("optimized")) { variantBuilder ->
        variantBuilder.hostTests[
            com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE
        ]?.enable = true
    }
    // testBuildType selects QA for device tests. Explicitly keep both JVM
    // security-test variants available.
    beforeVariants(selector().withBuildType("debug")) { variantBuilder ->
        variantBuilder.hostTests[
            com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE
        ]?.enable = true
    }
    beforeVariants(selector().withBuildType("qa")) { variantBuilder ->
        variantBuilder.hostTests[
            com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE
        ]?.enable = true
    }
    onVariants { variant ->
        variant.sources.resources?.addGeneratedSourceDirectory(
            siteProfileCatalogResourceTask,
            SiteProfileCatalogResourceTask::outputDir,
        )
    }
}

tasks.configureEach {
    if (name == "preReleaseBuild") {
        dependsOn(verifyReleaseSigning)
    }
}

val ws024ExternalHarnessActive = listOf(
    "JFM_TUNNEL_TEST_RELAY_PORT",
    "JFM_TUNNEL_TEST_OUTER_CA_PEM",
    "JFM_TUNNEL_TEST_INNER_CA_PEM",
    "JFM_TUNNEL_TEST_RESULT_FILE",
).any { providers.environmentVariable(it).isPresent }

if (ws024ExternalHarnessActive) {
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        if (name == "testDebugUnitTest") {
            outputs.upToDateWhen { false }
            outputs.cacheIf("external WS024 harness inputs are ephemeral") { false }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    testImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    constraints {
        implementation("androidx.fragment:fragment:1.9.1") {
            because("Align Credential Manager's compile graph with the locked runtime version required by ActivityResult APIs")
        }
    }
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.bouncycastle.provider)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.okhttp)
    implementation(libs.xmlsec)
    implementation(libs.pdfbox.android) {
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
        exclude(group = "org.bouncycastle", module = "bcpkix-jdk15to18")
        exclude(group = "org.bouncycastle", module = "bcutil-jdk15to18")
    }

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    "qaImplementation"(libs.androidx.compose.ui.tooling)
    "qaImplementation"(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.espresso.intents)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
