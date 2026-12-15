package dev.junta.firmamobile

import androidx.compose.ui.test.onNodeWithContentDescription
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PublicPortalCatalogParser
import dev.junta.firmamobile.catalog.PortalOpenTarget
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import java.net.URI
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real catalog callbacks and local HTML; initial portal traffic is trapped on loopback.
 * No certificate, account, live signing or broker requests. */
@RunWith(AndroidJUnit4::class)
class UniversalCatalogBrowserInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private var networkSink: ServerSocket? = null

    @Before fun trapInitialPortalTraffic() {
        assertTrue(
            "Synthetic launch tests require WebView proxy override",
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
        val sink = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        networkSink = sink
        val applied = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ProxyController.getInstance().setProxyOverride(
                ProxyConfig.Builder().addProxyRule("127.0.0.1:${sink.localPort}").build(),
                { it.run() }, { applied.countDown() },
            )
        }
        assertTrue(applied.await(5, TimeUnit.SECONDS))
    }

    @After fun clearTestProxy() {
        val sink = networkSink ?: return
        try {
            val cleared = CountDownLatch(1)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ProxyController.getInstance().clearProxyOverride({ it.run() }, { cleared.countDown() })
            }
            assertTrue(cleared.await(5, TimeUnit.SECONDS))
        } finally {
            sink.close()
        }
    }

    @Test fun aReviewedPortalUsesItsProfileOnTheOrdinaryTap() = exercise("age-reg-redsara", alias = false)
    @Test fun anAliasUsesItsProfileAndPublishedLaunchOnTheOrdinaryTap() = exercise("age-pag-reg", alias = true)
    @Test fun aCatalogOnlyPortalUsesTheUnifiedBrowserOnOneTap() =
        exercise(null, alias = false)
    @Test fun profiledHiddenIframeOffersNativeConsentOnce() =
        exercise("age-reg-redsara", alias = false, iframe = true)
    @Test fun unprofiledHiddenIframeOffersNativeConsentOnce() =
        exercise(null, alias = false, iframe = true)
    @Test fun profiledBlockedServletRelayAndDirectUriReachNativeConsent() =
        exercise("age-reg-redsara", alias = false, relay = true)
    @Test fun unprofiledBlockedServletRelayAndDirectUriReachNativeConsent() =
        exercise(null, alias = false, relay = true)
    @Test fun typedCanonicalUrlKeepsNativeConsentWithoutTheBinding() =
        exercise("age-pag-reg", alias = true, typed = true)
    @Test fun typedSessionRedirectToAProfileStartNeverAdoptsThatBinding() =
        exercise("age-pag-reg", alias = true, typed = true, redirect = true)

    @Suppress("LongMethod", "CyclomaticComplexMethod", "LongParameterList")
    private fun exercise(
        portalId: String?, alias: Boolean, typed: Boolean = false, redirect: Boolean = false,
        iframe: Boolean = false, relay: Boolean = false,
    ) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as JuntaFirmaApplication
        val catalog = app.resources.openRawResource(R.raw.public_portal_catalog_v1).bufferedReader().use {
            PublicPortalCatalogParser.parse(it.readText())
        }
        // Every current QA catalogue entry has a profile. Exercise a genuine public
        // fallback under the strict release registry instead of guessing an obsolete unbound entry.
        val registry = if (portalId == null) BuiltInSiteProfiles.releaseRegistry else BuiltInSiteProfiles.runtimeRegistry
        val repository = PortalCatalogRepository(registry, BuiltInSiteProfiles.catalog, catalog)
        if (portalId == null) app.useStrictCatalogForTest = true
        try {
            exerciseCatalog(repository, catalog, portalId, alias, typed, redirect, iframe, relay)
        } finally {
            if (portalId == null) app.useStrictCatalogForTest = false
        }
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod", "LongParameterList")
    private fun exerciseCatalog(
        repository: PortalCatalogRepository,
        catalog: dev.junta.firmamobile.catalog.PublicPortalCatalog,
        portalId: String?, alias: Boolean, typed: Boolean, redirect: Boolean, iframe: Boolean, relay: Boolean,
    ) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var activityContext: android.content.Context? = null
            scenario.onActivity { activityContext = it }
            val strings = checkNotNull(activityContext).resources
            var target: URI? = null; var searchName = ""
            var selectedId = ""
            var binding: ProfileId? = null
            scenario.onActivity {
                val item = repository.portals().single {
                    it.portalId.value == (portalId ?: "junta-andalucia-ovorion")
                }
                selectedId = item.portalId.value
                val metadata = catalog.entries.single { it.portalId == item.portalId }
                val openTarget = checkNotNull(repository.resolveOpenTarget(item))
                if (portalId == null) {
                    assertTrue(openTarget is PortalOpenTarget.PublicWeb)
                    assertEquals(null, openTarget.profileId)
                } else {
                    assertNotNull(repository.resolveLaunch(item))
                    assertEquals(ProfileId("reg-age-redsara"), openTarget.profileId)
                    assertEquals(PortalOpenTarget.InApp(checkNotNull(repository.resolveLaunch(item))), openTarget)
                }
                assertEquals(alias, metadata.launchUrl != null)
                binding = openTarget.profileId
                target = openTarget.entryUrl
                assertEquals(metadata.launchUrl ?: metadata.entryUrl, target)
                searchName = metadata.displayName
            }
            val destination = checkNotNull(target)
            val initialUrl = if (redirect) URI("https://public.example/") else destination
            val expectedBinding = if (typed) null else binding
            val expectedTitle = expectedBinding?.let {
                checkNotNull(BuiltInSiteProfiles.runtimeRegistry.profile(it)).displayName
            } ?: initialUrl.host
            rule.waitUntil(timeoutMillis = 15_000) {
                rule.onAllNodes(
                    androidx.compose.ui.test.hasText(strings.getString(R.string.browse_without_certificate)),
                )
                    .fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText(strings.getString(R.string.browse_without_certificate)).performScrollTo().performClick()
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("catalog-verification-copy"))
            // Lazy-list scrolling finds the footer as soon as it is composed.
            // Its explanatory text is below the legend and may still be clipped.
            rule.onNodeWithTag("catalog-verification-copy").performScrollTo().assertIsDisplayed()
            // The search field is a lazy header and may be composed out after scrolling to a card.
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("public-web-address"))
            if (typed) {
                rule.onNodeWithTag("public-web-address").performTextReplacement(initialUrl.toASCIIString())
                rule.onNodeWithTag("public-web-open-confirm").performClick()
            } else {
                rule.onNodeWithTag("public-web-address").performTextReplacement(searchName)
                rule.waitUntil(timeoutMillis = 15_000) {
                    runCatching {
                        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("catalog-open-$selectedId"))
                    }
                    rule.onAllNodes(hasTestTag("catalog-open-$selectedId")).fetchSemanticsNodes().isNotEmpty()
                }
                rule.onNodeWithTag("catalog-options-$selectedId").assertDoesNotExist()
                rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
                val open = rule.onNodeWithTag("catalog-open-$selectedId")
                assertFalse(open.fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
                rule.onNodeWithTag("catalog-favorite-$selectedId").assertIsDisplayed()
                open.performClick()
            }
            rule.onNodeWithTag("public-browsing-notice").assertDoesNotExist()
            assertBrowserBinding(scenario, expectedBinding, initialUrl)
            assertCommonConsentNotice(strings, expectedTitle)
            val view = awaitBrowserView(scenario, strings)
            lateinit var originalClient: android.webkit.WebViewClient
            val fixture =
                URI("https",
                null, initialUrl.host, -1, "/__firmamobile_universal_fixture__", null, null).toASCIIString()
            val completed = AtomicBoolean(false); val intercepted = AtomicBoolean(false)
            scenario.onActivity {
                view.stopLoading()
                originalClient = view.webViewClient
                view.webViewClient = PublicBrowserInstrumentedTest.LocalResponseClient(
                    originalClient, fixture, completed, intercepted,
                    "<html><head><title>UNIVERSAL_AFIRMA_READY</title></head><body><in" +
                        "put id='draft' value='retained'></body></html>")
                view.loadUrl(fixture)
            }
            rule.waitUntil(timeoutMillis = 15_000) {
                var ready = false
                scenario.onActivity { activity ->
                    ready = view.url == fixture && view.title == "UNIVERSAL_AFIRMA_READY" && view.progress == 100 &&
                        view.isShown &&
                            view.hasWindowFocus() &&
                                activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        (activity.application as JuntaFirmaApplication).clientCertPreferenceCoordinator.state.value ==
                            ClientCertPreferenceBarrierState.IDLE
                }
                ready && completed.get() && intercepted.get()
            }
            if (redirect) {
                completed.set(false); intercepted.set(false)
                scenario.onActivity {
                    view.webViewClient = PublicBrowserInstrumentedTest.LocalResponseClient(
                        originalClient, destination.toASCIIString(), completed, intercepted,
                        "<html><head><title>REDIRECT_READY</title></head><body>Local reviewed start</body></html>")
                    view.evaluateJavascript(
                        "location.replace(${org.json.JSONObject.quote(destination.toASCIIString())})", null,
                    )
                }
                rule.waitUntil(timeoutMillis = 15_000) {
                    var ready = false
                    scenario.onActivity { ready = view.url == destination.toASCIIString() &&
                        view.title == "REDIRECT_READY" }
                    ready && completed.get() && intercepted.get()
                }
                assertEquals("\"undefined\"", evaluate(view, "typeof window.JuntaFirmaMobile"))
                assertBrowserBinding(scenario, null, initialUrl)
                assertCommonConsentNotice(strings, destination.host)
                rule.waitUntil(timeoutMillis = 15_000) {
                    var focused = false
                    scenario.onActivity { activity ->
                        focused = view.isShown && view.hasWindowFocus() &&
                            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    }
                    focused &&
                        rule.onAllNodes(hasTestTag("browser-site-information-close")).fetchSemanticsNodes().isEmpty()
                }
                // A recognized operation with an unsupported parameter reaches the native fallback.
                offer(view, scenario, "afirma://sign?unsupportedfixture=1")
                // unknown_parameter has a dedicated Wave 16 explanation, not the generic fallback.
                val refusal = strings.getString(R.string.wave16_afirma_fallback_parameters)
                rule.waitUntil(timeoutMillis = 5_000) {
                    rule.onAllNodes(androidx.compose.ui.test.hasText(refusal)).fetchSemanticsNodes().isNotEmpty()
                }
                rule.onNodeWithText(refusal).performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
                rule.onNodeWithText(strings.getString(R.string.native_afirma_close)).performClick()
                assertEquals("\"undefined\"", evaluate(view, "typeof window.JuntaFirmaMobile"))
                scenario.onActivity { assertSame(view, findWebView(it.window.decorView)) }
                return@use
            }
            if (expectedBinding == null) {
                assertEquals("\"undefined\"", evaluate(view, "typeof window.JuntaFirmaMobile"))
            }
            val request = "afirma://sign?id=Universal123&stservlet=https%3A%2F%2Fstorage.syn" +
                "thetic.example%2Fput&format=CAdES&algorithm=SHA256withRSA&dat=QUJ" +
                "DRA%3D%3D"
            if (relay || iframe) {
                assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
                rule.waitUntil(timeoutMillis = 5_000) {
                    evaluate(view, "typeof window.FirmaMobileFrameDocumentId") == "\"string\""
                }
            }
            if (relay) verifyBlockedServletRelay(view)
            if (iframe) {
                val quoted = org.json.JSONObject.quote(request)
                assertEquals("true", evaluate(view, """
                    (function() {
                        var frame = document.createElement('iframe');
                        frame.hidden = true;
                        document.body.appendChild(frame);
                        frame.src = $quoted;
                        frame.setAttribute('src', $quoted);
                        return !frame.hasAttribute('src');
                    })()
                """.trimIndent()))
            } else {
                offer(view, scenario, request)
            }
            rule.waitUntil(timeoutMillis = 10_000) {
                rule.onAllNodes(hasTestTag("native-afirma-consent")).fetchSemanticsNodes().size == 1
            }
            rule.onNodeWithTag("native-afirma-consent").assertIsDisplayed()
            rule.onNodeWithTag("native-afirma-unlock").assertIsDisplayed()
            rule.onNodeWithTag("native-afirma-confirm").assertDoesNotExist()
            assertEquals("\"retained\"", evaluate(view, "document.getElementById('draft').value"))
            scenario.onActivity { assertSame(view, findWebView(it.window.decorView)) }
            // Closing the Activity invalidates locally; never press server
            // cancellation, unlock, sign or send against an actual service.
        }
    }
    private fun verifyBlockedServletRelay(view: WebView) {
        // The fixture WebViewClient intercepts every request. A foreign response without
        // CORS headers has status 0, exercising the real document-start XHR relay.
        evaluate(view, """
            (function() {
                window.relayAnswer = '';
                var xhr = new XMLHttpRequest();
                xhr.open('GET', 'https://storage.synthetic.example/put?op=check');
                xhr.onload = function() { window.relayAnswer = xhr.status + ':' + xhr.responseText; };
                xhr.send();
                return true;
            })()
        """.trimIndent())
        rule.waitUntil(timeoutMillis = 10_000) {
            evaluate(view, "window.relayAnswer") == "\"200:OK\""
        }
    }

    private fun awaitBrowserView(
        scenario: ActivityScenario<MainActivity>,
        strings: android.content.res.Resources,
    ): WebView {
        var current: WebView? = null
        var barrier = ClientCertPreferenceBarrierState.CLEARING
        val retry = hasContentDescription(strings.getString(R.string.browser_retry)) and
            hasAnyAncestor(hasTestTag("browser_notice"))
        fun observe(): Boolean {
            scenario.onActivity {
                current = findWebView(it.window.decorView)
                barrier = (it.application as JuntaFirmaApplication).clientCertPreferenceCoordinator.state.value
            }
            return current != null && barrier == ClientCertPreferenceBarrierState.IDLE
        }
        try {
            // A previous scenario's disposal can leave a process-scoped clear pending or failed.
            // Exercise the real recovery action if necessary; never bypass the admission barrier.
            rule.waitUntil(timeoutMillis = 15_000) {
                observe() || (barrier == ClientCertPreferenceBarrierState.FAILED &&
                    rule.onAllNodes(retry).fetchSemanticsNodes().size == 1)
            }
            if (!observe()) {
                rule.onNode(retry).assertIsDisplayed().performClick()
                rule.waitUntil(timeoutMillis = 15_000) { observe() }
            }
        } catch (failure: Throwable) {
            throw AssertionError("Browser admission failed: barrier=$barrier; viewPresent=${current != null}", failure)
        }
        assertEquals(ClientCertPreferenceBarrierState.IDLE, barrier)
        return checkNotNull(current)
    }

    private fun assertBrowserBinding(
        scenario: ActivityScenario<MainActivity>,
        expected: ProfileId?,
        entryUrl: URI,
    ) {
        scenario.onActivity { activity ->
            val session = checkNotNull(activity.activeBrowserSession)
            assertEquals(expected, session.profileId)
            assertEquals(entryUrl, session.entryUrl)
        }
    }

    private fun assertCommonConsentNotice(strings: android.content.res.Resources, expectedTitle: String) {
        rule.onNodeWithContentDescription(strings.getString(R.string.browser_action_more)).performClick()
        rule.onNodeWithText(strings.getString(R.string.browser_site_information)).performClick()
        rule.onNodeWithTag("public-browsing-notice").assertIsDisplayed()
        rule.onNodeWithTag("browser_profile_title").assertTextEquals(expectedTitle)
        rule.onNodeWithTag("browser-site-information-close").performClick()
    }

    private fun offer(view: WebView, scenario: ActivityScenario<MainActivity>, request: String) {
        scenario.onActivity {
            assertTrue(view.webViewClient.shouldOverrideUrlLoading(view, object : WebResourceRequest {
                override fun getUrl() = Uri.parse(request)
                override fun isForMainFrame() = true
                override fun isRedirect() = false
                override fun hasGesture() = true
                override fun getMethod() = "GET"
                override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
            }))
        }
    }
    private fun evaluate(view: WebView, script: String): String {
        val result = AtomicReference<String?>()
        rule.runOnIdle { view.evaluateJavascript(script) { result.set(it) } }
        rule.waitUntil(timeoutMillis = 5_000) { result.get() != null }
        return checkNotNull(result.get())
    }
    @Suppress("ReturnCount")
    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
        return null
    }
}
