package dev.junta.firmamobile

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.ClientCertRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.junta.firmamobile.browser.BrowserUserAgentPolicy
import dev.junta.firmamobile.browser.DesktopSitePreferences
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.catalog.CatalogRegionSelectionSource
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalOpenTarget
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.PublicPortalCatalogParser
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real catalogue, browser navigation, mode preference and WebView; HTTPS responses are local fixtures. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave27DesktopPortalOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as JuntaFirmaApplication
    private val preferences get() = app.getSharedPreferences("desktop_site_v1", Context.MODE_PRIVATE)
    private val repository by lazy {
        val metadata = app.resources.openRawResource(R.raw.public_portal_catalog_v1).bufferedReader().use {
            PublicPortalCatalogParser.parse(it.readText())
        }
        PortalCatalogRepository(BuiltInSiteProfiles.runtimeRegistry, BuiltInSiteProfiles.catalog, metadata)
    }

    @Test fun desktopModeSurvivesReturnAndRecreationAtNormalFont() = exercise(1f)

    @Test fun desktopModeSurvivesReturnAndRecreationAtDoubleFont() = exercise(2f)

    private fun exercise(fontScale: Float) {
        val first = target(AEAT)
        val second = target(SOCIAL)
        assertNotEquals(first.profileId, second.profileId)
        val keys = listOf(first.profileId.value, second.profileId.value)
        val originalModes = keys.associateWith { key ->
            if (preferences.contains(key)) preferences.getBoolean(key, false) else null
        }
        val oldScale = shell("settings get system font_scale").trim()
        check(oldScale == "null" || oldScale.toFloatOrNull()?.isFinite() == true)
        val oldStore = app.catalogPreferencesStoreForTest
        wave22WithCleanup({ restoreScale(oldScale) }) {
            wave22WithCleanup({ restoreModes(originalModes) }) {
                wave22WithCleanup({ app.catalogPreferencesStoreForTest = oldStore }) {
                    val editor = preferences.edit()
                    keys.forEach { editor.remove(it) }
                    assertTrue(editor.commit())
                    app.catalogPreferencesStoreForTest = FixtureStore()
                    shell("settings put system font_scale $fontScale")
                    assertEquals(fontScale, shell("settings get system font_scale").trim().toFloat(), 0.01f)
                    assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
                    ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { sink ->
                        wave22WithCleanup({ clearProxy() }) {
                            installProxy(sink.localPort)
                            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                                exerciseNavigation(scenario, fontScale)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun exerciseNavigation(scenario: ActivityScenario<MainActivity>, fontScale: Float) {
        lateinit var platform: String
        scenario.onActivity { platform = WebSettings.getDefaultUserAgent(it) }
        // Both modes derive independently from the platform UA, never from each other.
        val mobile = BrowserUserAgentPolicy.mobile(platform)
        val desktop = BrowserUserAgentPolicy.desktop(platform)
        assertTrue(mobile.contains("Chrome/"))
        assertFalse(mobile.contains("; wv"))
        assertFalse(mobile.contains("Version/4.0"))
        assertNotEquals(mobile, desktop)
        assertTrue(desktop.contains("X11; Linux x86_64"))
        assertFalse(desktop.contains("Mobile"))

        enterCatalog(scenario, fontScale)
        val initial = openPortal(scenario, AEAT, "AEAT", mobile)
        openModeMenu(false)
        val before = initial.fixture.requestCount()
        rule.onNodeWithTag("browser-desktop-site").performClick()
        val title = app.getString(R.string.wave15_desktop_reload_title)
        rule.waitUntil(TIMEOUT) {
            rule.onAllNodes(hasText(title)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(app.getString(R.string.browser_action_reload)).assertIsDisplayed().performClick()
        awaitPage(scenario, initial, desktop, before)
        runBlocking { assertTrue(DesktopSitePreferences(app).initialMode(target(AEAT).profileId)) }
        assertModeAndDismiss(true)
        returnToCatalog(scenario, initial)

        val reopened = openPortal(scenario, AEAT, "AEAT", desktop)
        assertModeAndDismiss(true)
        returnToCatalog(scenario, reopened)
        scenario.recreate()
        enterCatalog(scenario, fontScale)
        val recreated = openPortal(scenario, AEAT, "AEAT", desktop)
        assertModeAndDismiss(true)
        returnToCatalog(scenario, recreated)

        val other = openPortal(scenario, SOCIAL, "Seguridad Social", mobile)
        assertModeAndDismiss(false)
        runBlocking { assertFalse(DesktopSitePreferences(app).initialMode(target(SOCIAL).profileId)) }
        runBlocking { assertTrue(DesktopSitePreferences(app).initialMode(target(AEAT).profileId)) }
        returnToCatalog(scenario, other)
    }

    private fun enterCatalog(scenario: ActivityScenario<MainActivity>, fontScale: Float) {
        rule.waitUntil(TIMEOUT) {
            var actual = 0f
            scenario.onActivity { actual = it.resources.configuration.fontScale }
            kotlin.math.abs(actual - fontScale) < 0.01f
        }
        val oldHome = hasTestTag("browse-without-certificate") and hasAnyAncestor(hasScrollAction())
        val home = (hasTestTag("home-open-portals") and hasAnyAncestor(hasScrollAction())) or oldHome
        rule.waitUntil(TIMEOUT) {
            exists("catalog-list") || rule.onAllNodes(home).fetchSemanticsNodes().isNotEmpty()
        }
        if (!exists("catalog-list")) {
            val entry = rule.onNode(home)
            entry.performScrollTo().assertIsDisplayed().performClick()
        }
        awaitCatalog()
    }

    private fun awaitCatalog() {
        rule.waitUntil(TIMEOUT) { exists("catalog-list") && !exists("catalog-loading") }
        rule.onNodeWithTag("catalog-list").assertIsDisplayed()
    }

    private fun target(id: String): PortalOpenTarget.InApp {
        val portal = repository.portals().single { it.portalId.value == id }
        return checkNotNull(repository.resolveOpenTarget(portal) as? PortalOpenTarget.InApp) {
            "Expected an active official profile for $id"
        }
    }

    private fun openPortal(
        scenario: ActivityScenario<MainActivity>,
        id: String,
        query: String,
        expectedUa: String,
    ): OpenPage {
        val expected = target(id)
        val url = expected.entryUrl.toASCIIString()
        show("catalog-filter-ALL").performScrollTo().performClick()
        show("public-web-address").performTextReplacement(query)
        rule.onNodeWithTag("public-web-address").performImeAction()
        rule.waitForIdle()
        rule.waitUntil(TIMEOUT) {
            var imeHidden = false
            scenario.onActivity { activity ->
                imeHidden = activity.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == false
            }
            imeHidden
        }
        show("catalog-open-$id").assertIsDisplayed().performClick()
        var found: WebView? = null
        rule.waitUntil(TIMEOUT) {
            scenario.onActivity { activity ->
                if (activity.activeBrowserSession?.profileId == expected.profileId) {
                    found = findWebView(activity.window.decorView)
                }
            }
            found != null && exists("browser_address_label")
        }
        val view = checkNotNull(found)
        lateinit var fixture: LocalGetClient
        scenario.onActivity { activity ->
            assertEquals(expected.entryUrl, activity.activeBrowserSession?.entryUrl)
            // Check the newly created WebView before any test-triggered navigation or UA mutation.
            assertEquals("Initial WebView UA for $id", expectedUa, view.settings.userAgentString)
            view.stopLoading()
            fixture = LocalGetClient(view.webViewClient, url)
            view.webViewClient = fixture
            view.loadUrl(url)
        }
        return OpenPage(view, fixture, url).also { awaitPage(scenario, it, expectedUa, 0) }
    }

    private fun awaitPage(
        scenario: ActivityScenario<MainActivity>,
        page: OpenPage,
        expectedUa: String,
        after: Int,
    ) {
        var observed: LocalGet? = null
        rule.waitUntil(TIMEOUT) {
            val request = page.fixture.latest.get()
            var ready = false
            scenario.onActivity {
                val view = page.view
                ready = request != null && request.number > after && view.url == page.url &&
                    view.title == "${request.title}|$expectedUa" && view.progress == 100 && view.isShown
            }
            (ready && !exists("browser_loading")).also { if (it) observed = request }
        }
        scenario.onActivity { assertEquals(expectedUa, page.view.settings.userAgentString) }
        val request = checkNotNull(observed)
        // Chromium may omit generated headers from the interception API. The page title also
        // contains navigator.userAgent, so the loaded document UA is always checked above.
        request.userAgent?.let { assertEquals("Local main-frame GET UA", expectedUa, it) }
        rule.onNodeWithTag("browser_address_label").assertIsDisplayed()
    }

    private fun openModeMenu(enabled: Boolean) {
        rule.onNodeWithContentDescription(app.getString(R.string.browser_action_more)).performClick()
        rule.waitUntil(TIMEOUT) { exists("browser-desktop-site") }
        val item = rule.onNodeWithTag("browser-desktop-site").assertIsDisplayed()
        if (enabled) item.assertIsOn() else item.assertIsOff()
    }

    private fun assertModeAndDismiss(enabled: Boolean) {
        openModeMenu(enabled)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitUntil(TIMEOUT) { !exists("browser-desktop-site") && exists("browser_address_label") }
    }

    private fun returnToCatalog(scenario: ActivityScenario<MainActivity>, page: OpenPage) {
        scenario.onActivity {
            // The fixture navigation can duplicate the original entry. Never hide unrelated history.
            val history = page.view.copyBackForwardList()
            assertTrue((0 until history.size).all { history.getItemAtIndex(it).url == page.url })
            if (page.view.canGoBack()) page.view.clearHistory()
        }
        rule.waitUntil(TIMEOUT) {
            var ready = false
            scenario.onActivity {
                ready = !page.view.canGoBack() && page.view.isShown && page.view.hasWindowFocus()
            }
            ready
        }
        // The system BACK may be consumed by the IME after the catalogue search.
        // Use the actual browser toolbar action, not a retry that could skip an unrelated page.
        rule.onNodeWithContentDescription(app.getString(R.string.browser_action_back))
            .assertIsDisplayed().performClick()
        awaitCatalog()
        rule.waitUntil(TIMEOUT) {
            var exited = false
            scenario.onActivity {
                exited = it.activeBrowserSession == null &&
                    (page.view as TrustedJuntaWebView).nativeDestroyed
            }
            exited && !exists("browser_address_label")
        }
        awaitBrowserFixtureCookieCleanup(scenario)
    }

    private fun show(tag: String): androidx.compose.ui.test.SemanticsNodeInteraction {
        val list = rule.onNodeWithTag("catalog-list")
        rule.waitUntil(TIMEOUT) {
            runCatching { list.performScrollToNode(hasTestTag(tag)) }.isSuccess && exists(tag)
        }
        rule.waitForIdle()
        return rule.onNodeWithTag(tag)
    }

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findWebView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun restoreModes(original: Map<String, Boolean?>) {
        val editor = preferences.edit()
        original.forEach { (key, value) ->
            if (value == null) editor.remove(key) else editor.putBoolean(key, value)
        }
        assertTrue(editor.commit())
    }

    private fun restoreScale(scale: String) {
        if (scale == "null") shell("settings delete system font_scale")
        else shell("settings put system font_scale $scale")
        val restored = shell("settings get system font_scale").trim()
        if (scale == "null") assertEquals("null", restored)
        else assertEquals(scale.toFloat(), restored.toFloat(), 0.01f)
    }

    private fun installProxy(port: Int) {
        val applied = CountDownLatch(1)
        instrumentation.runOnMainSync {
            ProxyController.getInstance().setProxyOverride(
                ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").build(),
                { it.run() }, { applied.countDown() },
            )
        }
        assertTrue(applied.await(5, TimeUnit.SECONDS))
    }

    private fun clearProxy() {
        val cleared = CountDownLatch(1)
        instrumentation.runOnMainSync {
            ProxyController.getInstance().clearProxyOverride({ it.run() }, { cleared.countDown() })
        }
        assertTrue(cleared.await(5, TimeUnit.SECONDS))
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText() }
        }

    private data class OpenPage(val view: WebView, val fixture: LocalGetClient, val url: String)

    private data class LocalGet(val number: Int, val userAgent: String?) {
        val title get() = "W27_LOCAL_GET_$number"
    }

    /** Delegate real navigation callbacks; answer only the expected GET and reject other resources offline. */
    private class LocalGetClient(private val delegate: WebViewClient, private val url: String) : WebViewClient() {
        private val count = AtomicInteger()
        val latest = AtomicReference<LocalGet>()
        fun requestCount() = count.get()

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            delegate.shouldInterceptRequest(view, request)?.let { return it }
            if (request.isForMainFrame && request.method == "GET" && request.url.toString() == url) {
                val ua = request.requestHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                val get = LocalGet(count.incrementAndGet(), ua)
                latest.set(get)
                val html = "<html><head><title>${get.title}</title></head><body>Offline portal" +
                    "<script>document.title += '|' + navigator.userAgent;</script></body></html>"
                return WebResourceResponse(
                    "text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"),
                    ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)),
                )
            }
            return WebResourceResponse(
                "text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)),
            )
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) =
            delegate.onPageStarted(view, url, favicon)

        override fun onPageFinished(view: WebView, url: String) = delegate.onPageFinished(view, url)

        override fun onPageCommitVisible(view: WebView, url: String) = delegate.onPageCommitVisible(view, url)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            delegate.shouldOverrideUrlLoading(view, request)

        override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) =
            delegate.onReceivedClientCertRequest(view, request)

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) =
            delegate.onReceivedError(view, request, error)

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) =
            delegate.onReceivedHttpError(view, request, response)

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) =
            delegate.onReceivedSslError(view, handler, error)

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) =
            delegate.onRenderProcessGone(view, detail)
    }

    private class FixtureStore : CatalogPreferencesStore {
        private val state = MutableStateFlow(CatalogPreferences())
        override fun preferences(validPortalIds: Set<PortalId>) = state

        override suspend fun selectRegion(region: PortalRegionCode, source: CatalogRegionSelectionSource) {
            state.value = state.value.copy(selectedRegion = region, selectionSource = source)
        }

        override suspend fun toggleFavorite(portalId: PortalId) {
            val favorites = state.value.favoritePortalIds
            state.value = state.value.copy(
                favoritePortalIds = if (portalId in favorites) favorites - portalId else favorites + portalId,
            )
        }

        override suspend fun recordRecent(portalId: PortalId) {
            state.value = state.value.copy(recentPortalIds = listOf(portalId))
        }

        override suspend fun sanitize(validPortalIds: Set<PortalId>) = Unit
    }

    private companion object {
        const val TIMEOUT = 20_000L
        const val AEAT = "aeat-sede"
        const val SOCIAL = "seguridad-social-sede"
    }
}
