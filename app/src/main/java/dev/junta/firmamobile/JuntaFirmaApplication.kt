package dev.junta.firmamobile

import android.app.Application
import android.os.Trace
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dev.junta.firmamobile.browser.ClientCertPreferenceCoordinator
import dev.junta.firmamobile.browser.download.StagedDocument
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.certificate.CertificateGateway
import dev.junta.firmamobile.certificate.CertificateUnlockCache
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.network.BuildVariantSecureTunnelRuntimeFactory
import dev.junta.firmamobile.network.SecureTunnelRuntime
import dev.junta.firmamobile.profile.ProfileScopePreferences
import dev.junta.firmamobile.profile.RuntimeProfileScope
import dev.junta.firmamobile.security.ApplicationSanitizedLoggerFactory
import dev.junta.firmamobile.security.SanitizedLogSink
import dev.junta.firmamobile.security.SanitizedLogger
import dev.junta.firmamobile.ui.pruneOrphanedPdfPreviewTempFiles
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class JuntaFirmaApplication : Application() {
    private val catalogLoader = dev.junta.firmamobile.catalog.CatalogRepositoryLoader {
        loadBundledCatalog(dev.junta.firmamobile.profile.BuiltInSiteProfiles.runtimeRegistry)
    }

    private val signingWarmup = StartupWarmup {
        startupTrace("JuntaFirma.startupWarmup") {
            dev.junta.firmamobile.signing.BundledBouncyCastle.provider
        }
    }

    @Volatile
    @androidx.annotation.VisibleForTesting
    internal var beforeSigningWarmupForTest: (suspend () -> Unit)? = null
        set(value) {
            check(value == null || BuildConfig.DEBUG)
            field = value
        }

    internal suspend fun warmSigningProvider(): java.security.Provider {
        beforeSigningWarmupForTest?.invoke()
        return signingWarmup.get()
    }

    internal fun warmedSigningProvider() = signingWarmup.requireWarmed()

    /** Test-only strict subset of the same bundled catalogue; no arbitrary metadata or profile injection. */
    @Volatile
    @androidx.annotation.VisibleForTesting
    internal var useStrictCatalogForTest: Boolean = false
        set(value) {
            check(!value || (BuildConfig.DEBUG && BuildConfig.ALLOW_QA_PROFILES))
            field = value
        }

    internal suspend fun loadCatalogRepository() =
        if (useStrictCatalogForTest) {
            loadBundledCatalog(dev.junta.firmamobile.profile.BuiltInSiteProfiles.releaseRegistry)
        } else catalogLoader.get()

    private suspend fun loadBundledCatalog(registry: dev.junta.firmamobile.profile.SiteProfileRegistry) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val publicCatalog = resources.openRawResource(R.raw.public_portal_catalog_v1)
                .bufferedReader().use {
                    dev.junta.firmamobile.catalog.PublicPortalCatalogParser.parse(it.readText())
                }
            dev.junta.firmamobile.catalog.PortalCatalogRepository(
                registry = registry,
                profileCatalog = dev.junta.firmamobile.profile.BuiltInSiteProfiles.catalog,
                publicCatalog = publicCatalog,
            ).also { it.portals() } // Warm the search index off the UI thread as well.
        }

    lateinit var certificateGateway: CertificateGateway
        internal set

    lateinit var certificateSession: CertificateSession
        internal set

    val certificateUnlockAuthentication = dev.junta.firmamobile.certificate.AndroidCertificateUnlockAuthentication()

    /** Shared by every MainActivity instance and the exported afirma entry (ADR 0006). */
    internal val signingAdmission = dev.junta.firmamobile.afirma.external.SigningAdmission()

    // Long enough for a cold catalog start on a slow phone, short enough that a later launch never replays it.
    internal val externalAfirmaInbox = dev.junta.firmamobile.afirma.external.ExternalAfirmaInbox(
        ttlNanos = java.util.concurrent.TimeUnit.SECONDS.toNanos(EXTERNAL_AFIRMA_INBOX_TTL_SECONDS),
        // Keeps counting in deep sleep, unlike System.nanoTime.
        nowNanos = android.os.SystemClock::elapsedRealtimeNanos,
    )

    lateinit var certificateUnlockCache: CertificateUnlockCache
        internal set

    lateinit var sanitizedLogger: SanitizedLogger
        internal set

    lateinit var clientCertPreferenceCoordinator: ClientCertPreferenceCoordinator
        internal set

    /** Allows an Activity test to own a real DataStore with its own file and lifetime. */
    @androidx.annotation.VisibleForTesting
    internal var catalogPreferencesStoreForTest: CatalogPreferencesStore? = null

    @Volatile
    @androidx.annotation.VisibleForTesting
    internal var appearancePreferencesStoreForTest: dev.junta.firmamobile.ui.shell.AppAppearancePreferences? = null

    internal lateinit var appContainer: AppContainer
        private set

    internal lateinit var secureTunnelRuntime: SecureTunnelRuntime
        private set

    internal lateinit var networkChangeMonitor: dev.junta.firmamobile.network.NetworkChangeMonitor
        private set

    override fun onCreate() = startupTrace("JuntaFirma.appOnCreate") {
        super.onCreate()
        RuntimeProfileScope.configure(false)
        // Legacy disk state is not consulted by the runtime; the safe default is already set.
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { ProfileScopePreferences(this@JuntaFirmaApplication).resetVerifiedOnly() }
                .onFailure { Log.w(QA_DIAGNOSTIC_TAG, "Legacy profile scope migration failed") }
            runCatching { sweepOrphanedCacheFiles(cacheDir) }
                .onFailure { Log.w(QA_DIAGNOSTIC_TAG, "Orphaned cache sweep failed") }
        }
        okhttp3.OkHttp.initialize(this)
        PDFBoxResourceLoader.init(this)
        sanitizedLogger = ApplicationSanitizedLoggerFactory.create(
            filesDirectory = filesDir,
            qaEnabled = BuildConfig.DEBUG && BuildConfig.ALLOW_QA_PROFILES,
            diagnosticMirror = SanitizedLogSink { record ->
                Log.i(QA_DIAGNOSTIC_TAG, record)
            },
        )
        secureTunnelRuntime = BuildVariantSecureTunnelRuntimeFactory.create(this)
        clientCertPreferenceCoordinator = ClientCertPreferenceCoordinator()
        appContainer = AppContainer.create(this, certificateUnlockAuthentication)
        val certificateModule = appContainer.certificateModule
        certificateSession = certificateModule.session
        certificateUnlockCache = certificateModule.unlockCache
        certificateGateway = certificateModule.gateway
        networkChangeMonitor = dev.junta.firmamobile.network.NetworkChangeMonitor(this).apply { start() }
    }

    private companion object {
        const val QA_DIAGNOSTIC_TAG = "JFM_QA"
        const val EXTERNAL_AFIRMA_INBOX_TTL_SECONDS = 30L
    }
}

internal fun sweepOrphanedCacheFiles(cacheDir: File) {
    val browserDocsDir = File(cacheDir, "browser-documents")
    if (!Files.isSymbolicLink(browserDocsDir.toPath()) && browserDocsDir.isDirectory) {
        StagedDocument.pruneStale(browserDocsDir, Long.MAX_VALUE)
    }
    pruneOrphanedPdfPreviewTempFiles(cacheDir)
    // Inventory only. Existing producers retain sole ownership of their sweeps.
    dev.junta.firmamobile.storagehygiene.reviewTemporaryStorage(cacheDir)
}

internal inline fun <T> startupTrace(section: String, action: () -> T): T {
    Trace.beginSection(section)
    return try {
        action()
    } finally {
        Trace.endSection()
    }
}
