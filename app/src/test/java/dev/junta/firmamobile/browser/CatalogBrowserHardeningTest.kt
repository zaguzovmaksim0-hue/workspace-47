package dev.junta.firmamobile.browser

import android.content.Context
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.browser.download.ContentDispositionFileName
import dev.junta.firmamobile.catalog.CatalogLocationState
import dev.junta.firmamobile.catalog.CatalogSearchIndex
import dev.junta.firmamobile.catalog.CatalogUserMessage
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogViewModel
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.PortalRegionResolver
import dev.junta.firmamobile.catalog.PreferencesCatalogPreferencesStore
import dev.junta.firmamobile.catalog.RegionAddress
import dev.junta.firmamobile.catalog.RegionDetectionResult
import dev.junta.firmamobile.catalog.RegionDetector
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.SiteProfileRegistry
import dev.junta.firmamobile.security.SanitizedLogger
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CatalogBrowserHardeningTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fixedClock: Clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `https upgrade loop guard blocks repeat downgrade, mixed redirects, and rotating hops`() {
        var nowNanos = 1_000_000L
        val callbacks = RecordingCallbacks()
        val admitted = mutableListOf<String>()
        val loaded = mutableListOf<String>()
        val webView = object : WebView(context) {
            override fun loadUrl(url: String) {
                loaded += url
            }
        }
        val dispatcher = JuntaNavigationDispatcher(
            callbacks = callbacks,
            logger = SanitizedLogger(fixedClock),
            navigationPolicy = JuntaNavigationPolicy(null, BuiltInSiteProfiles.qaRegistry),
            admitExplicitNavigation = { _, url -> admitted += url },
            monotonicNanos = { nowNanos },
        )
        val first = NavigationRequest("http://portal.example/login", true, "GET", true, false, null)
        assertTrue(dispatcher.dispatch(webView, first, null, false))
        assertEquals(listOf("https://portal.example/login"), admitted)
        assertEquals(listOf("https://portal.example/login"), loaded)

        // Intermediate HTTPS redirect (AllowInWebView without user gesture) must NOT reset the active attempt.
        val intermediateHttps = NavigationRequest("https://portal.example/bounce", true, "GET", false, true, null)
        assertFalse(dispatcher.dispatch(webView, intermediateHttps, "https://portal.example/login", false))

        val mixedChainRepeat = NavigationRequest("http://portal.example/login", true, "GET", false, true, null)
        assertTrue(dispatcher.dispatch(webView, mixedChainRepeat, "https://portal.example/bounce", false))
        assertEquals(listOf(NavigationBlockReason.INSECURE_HTTP), callbacks.blockedReasons)
        assertEquals(1, loaded.size)

        // Deliberate fresh user retry starts a new attempt boundary and is allowed.
        val deliberateRetry = NavigationRequest("http://portal.example/login", true, "GET", true, false, null)
        assertTrue(dispatcher.dispatch(webView, deliberateRetry, "https://portal.example/bounce", false))
        assertEquals(2, loaded.size)

        // Verified navigation completion clears the attempt (both counter and seen URLs).
        dispatcher.onTopLevelNavigationCompleted()
        val postCompletion = NavigationRequest("http://portal.example/login", true, "GET", false, false, null)
        assertTrue(dispatcher.dispatch(webView, postCompletion, null, false))
        assertEquals(3, loaded.size)

        // Advancing past the 10-second window starts a fresh attempt; rotating hops are capped at 4.
        nowNanos += TimeUnit.SECONDS.toNanos(11)
        for (hop in 1..4) {
            val req = NavigationRequest("http://portal.example/hop-$hop", true, "GET", false, true, null)
            assertTrue(dispatcher.dispatch(webView, req, null, false))
        }
        assertEquals(7, loaded.size)
        val fifthHop = NavigationRequest("http://portal.example/hop-5", true, "GET", false, true, null)
        assertTrue(dispatcher.dispatch(webView, fifthHop, null, false))
        assertEquals(2, callbacks.blockedReasons.size)
        assertEquals(7, loaded.size)
    }

    @Test
    fun `http upgrade through TrustedJuntaWebView admits explicit navigation for ssl errors and resets on finish`() {
        val callbacks = RecordingCallbacks()
        val webView = TrustedJuntaWebView(context)
        try {
            val client = JuntaWebViewClient(
                callbacks = callbacks,
                logger = SanitizedLogger(fixedClock),
                navigationPolicy = JuntaNavigationPolicy(null, BuiltInSiteProfiles.qaRegistry),
                currentPageUrl = { shadowOf(webView).lastLoadedUrl },
            )
            webView.webViewClient = client
            assertFalse(webView.webViewClient is JuntaWebViewClient)

            val request = getMainFrameRequest("http://portal.example/auth")
            assertTrue(client.shouldOverrideUrlLoading(webView, request))
            assertEquals("https://portal.example/auth", shadowOf(webView).lastLoadedUrl)

            val sslHandler = Shadow.newInstanceOf(SslErrorHandler::class.java)
            @Suppress("DEPRECATION")
            val sslError = SslError(
                SslError.SSL_UNTRUSTED,
                SslCertificate("CN=portal.example", "", "", ""),
                "https://portal.example/auth",
            )
            client.onReceivedSslError(webView, sslHandler, sslError)
            assertTrue(shadowOf(sslHandler).wasCancelCalled())
            assertEquals(listOf(BrowserErrorCode.SSL_ERROR), callbacks.errors)

            // Verified page finish clears upgrade loop state so a fresh load of the same HTTP URL succeeds.
            client.onPageStarted(webView, "https://portal.example/auth", null)
            client.onPageFinished(webView, "https://portal.example/auth")
            webView.loadUrl("https://portal.example/other")
            assertEquals("https://portal.example/other", shadowOf(webView).lastLoadedUrl)
            val followUp = getMainFrameRequest("http://portal.example/auth", hasGesture = false, isRedirect = false)
            assertTrue(client.shouldOverrideUrlLoading(webView, followUp))
            assertEquals("https://portal.example/auth", shadowOf(webView).lastLoadedUrl)
            assertTrue(callbacks.blockedReasons.isEmpty())
        } finally {
            webView.destroy()
        }
    }

    @Test
    fun `datastore write IOException exposes failure for user mutations and stays silent for maintenance`() = runTest {
        val failingDataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                throw IOException("ENOSPC")
            }
        }
        val realStore = PreferencesCatalogPreferencesStore(failingDataStore)
        val catalog = BuiltInSiteProfiles.catalog
        val repository = PortalCatalogRepository(
            SiteProfileRegistry(catalog, BuildTrustPolicy.QA),
            catalog,
            loadBundledPublicPortalCatalog(),
        )

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val viewModel = PortalCatalogViewModel(
                repository,
                realStore,
                RegionDetector { RegionDetectionResult.Success(PortalRegionCode.MADRID) },
                computationDispatcher = StandardTestDispatcher(testScheduler),
            )
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.state.collect()
            }
            // Background sanitize on init must not surface an error message.
            advanceUntilIdle()
            assertNull(viewModel.state.value.userMessage)

            // User-initiated region selection failure surfaces PREFERENCES_SAVE_FAILED and keeps persisted state.
            viewModel.selectRegion(PortalRegionCode.ANDALUSIA)
            advanceUntilIdle()
            assertEquals(CatalogUserMessage.PREFERENCES_SAVE_FAILED, viewModel.state.value.userMessage)
            assertEquals(PortalRegionCode.SPAIN, viewModel.state.value.selectedRegion)
            viewModel.onUserMessageShown()
            advanceUntilIdle()
            assertNull(viewModel.state.value.userMessage)

            // User-initiated favorite toggle failure surfaces PREFERENCES_SAVE_FAILED and keeps persisted state.
            viewModel.toggleFavorite(repository.portalIds.first())
            advanceUntilIdle()
            assertEquals(CatalogUserMessage.PREFERENCES_SAVE_FAILED, viewModel.state.value.userMessage)
            assertTrue(viewModel.state.value.favoritePortalIds.isEmpty())
            viewModel.onUserMessageShown()
            advanceUntilIdle()
            assertNull(viewModel.state.value.userMessage)

            // Nonessential recent-history write degrades silently without surfacing an error snackbar.
            viewModel.recordOpened(repository.portalIds.first())
            advanceUntilIdle()
            assertNull(viewModel.state.value.userMessage)

            // Location detection failure reports UNAVAILABLE without false LOCATION_DETECTED confirmation.
            viewModel.detectRegion()
            advanceUntilIdle()
            assertEquals(CatalogLocationState.UNAVAILABLE, viewModel.state.value.locationState)
            assertNull(viewModel.state.value.userMessage)
            assertEquals(PortalRegionCode.SPAIN, viewModel.state.value.selectedRegion)
            collection.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `catalog search matches dotted spanish acronyms via text search`() {
        val index = CatalogSearchIndex(
            listOf(
                CatalogSearchIndex.Row("dni", 0, "Cita previa D.N.I.", listOf("Cita previa D.N.I.", "Policía"), "dni"),
                CatalogSearchIndex.Row("aeat", 0, "Sede A.E.A.T.", listOf("Sede A.E.A.T.", "Hacienda"), "aeat"),
                CatalogSearchIndex.Row("sepe", 0, "Prestaciones S.E.P.E.", listOf("Prestaciones S.E.P.E."), "sepe"),
            ),
        )
        assertEquals(listOf("dni"), index.find("D.N.I.", null))
        assertEquals(listOf("aeat"), index.find("A.E.A.T.", null))
        assertEquals(listOf("sepe"), index.find("S.E.P.E.", null))
    }

    @Test
    fun `frame source extracts requestId from rejected envelopes and assembled shim validates cleanly`() {
        val docId = "0123456789abcdef0123456789abcdef"
        val reqId = "deadbeef"
        val controlPayload = "$docId\n$reqId\nafirma://sign?x=\u0000"
        assertNull(VerifiedAfirmaFrameSource.parseMessage(controlPayload))
        assertEquals(reqId, VerifiedAfirmaFrameSource.extractRequestId(controlPayload))

        val oversized = "$docId\n$reqId\nafirma://sign?dat=" + "a".repeat(NativeAfirmaLimits.URI_CHARS + 16)
        assertNull(VerifiedAfirmaFrameSource.parseMessage(oversized))
        assertEquals(reqId, VerifiedAfirmaFrameSource.extractRequestId(oversized))
        assertNull(VerifiedAfirmaFrameSource.extractRequestId("$docId\nnothex!!\nafirma://sign"))

        val assembled = AfirmaJavascriptShim.load(
            context = context,
            mode = MiniAppletBridgeMode.FUNCTIONAL,
            qaDiagnosticsEnabled = false,
            flags = AfirmaShimCompatibilityFlags(euskadiClientAuthPost = true, melillaBatch = true),
        )
        assertTrue(assembled.contains("EUSKADI_CLIENT_AUTH_POST_SETTLED"))
        assertFalse(assembled.contains("addEventListener(\"focus\", resetEuskadiClientAuthPostSent)"))

        val frameJs = readRaw(R.raw.afirma_frame)
        assertTrue(frameJs.contains("instanceof window.URL"))
        assertTrue(frameJs.contains("setAttributeNS"))
    }

    @Test
    fun `content disposition parses uppercase FILENAME under turkish and azeri locales`() {
        val original = Locale.getDefault()
        try {
            for (tag in listOf("tr-TR", "az-AZ")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals(
                    "justificante.pdf",
                    ContentDispositionFileName.parse("attachment; FILENAME=\"justificante.pdf\""),
                )
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `portal region resolver handles bilingual slash names with one unlisted side`() {
        assertEquals(
            PortalRegionCode.BASQUE_COUNTRY,
            PortalRegionResolver.resolve(RegionAddress("ES", "País Vasco / Euskal Herria", null, null)),
        )
        assertEquals(
            PortalRegionCode.BASQUE_COUNTRY,
            PortalRegionResolver.resolve(RegionAddress("ES", "País Vasco / Unlisted", null, null)),
        )
        assertEquals(
            PortalRegionCode.BASQUE_COUNTRY,
            PortalRegionResolver.resolve(RegionAddress("ES", null, null, "Vitoria / Gasteiz")),
        )
        assertEquals(
            PortalRegionCode.VALENCIAN_COMMUNITY,
            PortalRegionResolver.resolve(RegionAddress("ES", "Valencia / País Valencià", null, null)),
        )
        assertNull(
            PortalRegionResolver.resolve(RegionAddress("ES", "Madrid / Barcelona", null, null)),
        )
        assertNull(
            PortalRegionResolver.resolve(RegionAddress("ES", "Euskal Herria", null, null)),
        )
    }

    private fun readRaw(resId: Int): String =
        context.resources.openRawResource(resId).bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun getMainFrameRequest(
        rawUrl: String,
        hasGesture: Boolean = true,
        isRedirect: Boolean = false,
    ): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(rawUrl)
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = isRedirect
        override fun hasGesture(): Boolean = hasGesture
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    private class RecordingCallbacks : BrowserNavigationCallbacks {
        val blockedReasons = mutableListOf<NavigationBlockReason>()
        val errors = mutableListOf<BrowserErrorCode>()

        override fun openExternal(uri: Uri) = Unit
        override fun openOfficialAutoFirma(uri: Uri) = Unit
        override fun onAfirmaRequest(request: AfirmaRequest) = Unit
        override fun onNavigationBlocked(reason: NavigationBlockReason) {
            blockedReasons += reason
        }

        override fun onBrowserError(error: BrowserErrorCode) {
            errors += error
        }
    }
}
