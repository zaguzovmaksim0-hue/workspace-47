package dev.junta.firmamobile.browser

import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Looper
import android.webkit.SslErrorHandler
import android.webkit.SafeBrowsingResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.ClientCertRequest
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.TestWebResourceError
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.ValueCallback
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.security.MonotonicSecurityTime
import dev.junta.firmamobile.security.SanitizedLogger
import dev.junta.firmamobile.ui.BrowserLoadFeedbackState
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class JuntaWebViewClientTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val webView = WebView(context)
    private val callbacks = RecordingBrowserCallbacks()
    private val logger = SanitizedLogger(
        Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
    )
    private val client = JuntaWebViewClient(
        callbacks = callbacks,
        logger = logger,
        navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        currentPageUrl = { TRUSTED_PAGE },
    )

    @Test
    fun crossProfilePageStartSettlesOrFailsWithoutRestoringClientAuth() {
        for (fail in listOf(false, true)) {
            var epoch = 70L
            var profile: ProfileId? = ProfileId("junta-andalucia-vea-peg")
            val source = veaSourceUrl()
            val target = veaTargetUrl()
            val view = RecordingJavascriptWebView(context, displayedUrl = source)
            val receiver = RecordingBrowserCallbacks()
            var challenges = 0
            lateinit var live: JuntaWebViewClient
            val advancing = object : BrowserNavigationCallbacks by receiver {
                override fun onTopLevelNavigationStarted(url: String) {
                    receiver.onTopLevelNavigationStarted(url)
                    if (url == target) {
                        profile = null
                        live.clearPendingClientAuth()
                    }
                    epoch++
                }
            }
            live = JuntaWebViewClient(
                callbacks = advancing, logger = logger,
                navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
                currentNavigationEpoch = { epoch }, activeProfileId = { profile },
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
                onInPlaceClientAuthChallenge = { _, _, _, _ -> challenges++ },
            )
            assertTrue(live.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch), epoch, FIXTURE_CERTIFICATE_FINGERPRINT))
            live.shouldInterceptRequest(view, request(source))
            live.onPageStarted(view, source, null)
            assertFalse(live.shouldOverrideUrlLoading(view, request(target)))
            assertTrue(live.hasPendingClientAuth())
            view.displayedUrl = target
            live.onPageStarted(view, target, null)
            assertFalse(live.hasPendingClientAuth())
            val challenge = RecordingClientCertRequest()
            live.onReceivedClientCertRequest(view, challenge)
            assertEquals(0, challenges)
            assertEquals(1, challenge.ignores)
            receiver.feedbackEvents.clear()
            live.shouldInterceptRequest(view, request(target))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(receiver.feedbackEvents.isEmpty())
            if (fail) {
                live.onReceivedError(view, request(target), TestWebResourceError(-2, "synthetic"))
                assertTrue("error:NETWORK_ERROR" in receiver.events)
            } else {
                live.onPageCommitVisible(view, target)
                live.onPageFinished(view, target)
                assertEquals(target, receiver.committedUrl)
                assertEquals(listOf("settled", "settled"), receiver.feedbackEvents)
            }
            assertFalse(receiver.feedback.pending)
            assertFalse(live.hasPendingClientAuth())
        }
    }

    @Test
    fun retirementOrReplacementInsidePageStartRejectsOldCallbacks() {
        val b = "https://portal.example/idp"
        val c = "https://portal.example/replacement"
        for (replace in listOf(false, true)) {
            var epoch = 7L
            var owned = true
            val view = RecordingJavascriptWebView(context, displayedUrl = b)
            val receiver = RecordingBrowserCallbacks()
            lateinit var live: JuntaWebViewClient
            val advancing = object : BrowserNavigationCallbacks by receiver {
                override fun onTopLevelNavigationStarted(url: String) {
                    receiver.onTopLevelNavigationStarted(url)
                    if (url == b) {
                        live.clearPendingClientAuth()
                        epoch++
                        if (replace) {
                            view.displayedUrl = c
                            live.onPageStarted(view, c, null)
                        } else {
                            owned = false
                            live.retireLoadFeedback()
                        }
                    }
                }
            }
            live = JuntaWebViewClient(
                callbacks = advancing, logger = logger, navigationPolicy = JuntaNavigationPolicy(null),
                currentNavigationEpoch = { epoch }, isActiveWebView = { owned && it === view },
            )
            live.onPageStarted(view, b, null)
            receiver.feedbackEvents.clear()
            view.displayedUrl = b
            live.onPageCommitVisible(view, b)
            live.onPageFinished(view, b)
            live.onReceivedError(view, request(b), TestWebResourceError(-2, "synthetic"))
            assertTrue(receiver.feedbackEvents.isEmpty())
            assertFalse("error:NETWORK_ERROR" in receiver.events)
            assertNull(receiver.committedUrl)
            if (replace) {
                view.displayedUrl = c
                live.onPageCommitVisible(view, c)
                live.onPageFinished(view, c)
                assertEquals(c, receiver.committedUrl)
                assertEquals(listOf("settled", "settled"), receiver.feedbackEvents)
            }
        }
    }

    @Test
    fun sameUrlReloadRejectsOldCommitFinishAndErrorBeforeNewStart() {
        val target = "https://portal.example/reload"
        val view = RecordingJavascriptWebView(context, displayedUrl = target)
        var epoch = 1L
        val live = JuntaWebViewClient(
            callbacks, logger, JuntaNavigationPolicy(null),
            currentNavigationEpoch = { epoch },
        )
        live.onPageStarted(view, target, null)
        epoch++
        live.admitExplicitNavigation(view, target)
        callbacks.feedbackEvents.clear()
        live.onPageCommitVisible(view, target)
        live.onPageFinished(view, target)
        live.onReceivedError(view, request(target), TestWebResourceError(-2, "synthetic"))
        assertTrue(callbacks.feedbackEvents.isEmpty())
        assertFalse(callbacks.events.any { it == "error:NETWORK_ERROR" })
        assertNull(callbacks.committedUrl)
        live.onPageStarted(view, target, null)
        live.onPageCommitVisible(view, target)
        live.onPageFinished(view, target)
        assertEquals(listOf("started", "settled", "settled"), callbacks.feedbackEvents)
        assertEquals(target, callbacks.committedUrl)
        assertFalse(callbacks.events.any { it == "error:NETWORK_ERROR" })
        live.onReceivedError(view, request(target), TestWebResourceError(-2, "synthetic"))
        assertEquals(1, callbacks.events.count { it == "error:NETWORK_ERROR" })
    }

    @Test
    fun passiveMainFramePostAndGetArePresentedOnlyWhileCurrent() {
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        val c = "https://portal.example/c"
        val view = RecordingJavascriptWebView(context, displayedUrl = a)
        val live = JuntaWebViewClient(callbacks, logger, JuntaNavigationPolicy(null))
        live.onPageStarted(view, a, null)
        live.onPageFinished(view, a)
        callbacks.feedbackEvents.clear()
        live.shouldInterceptRequest(view, subframeRequest(b))
        live.shouldInterceptRequest(view, request(b, "POST"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("admitted:null"), callbacks.feedbackEvents)
        callbacks.feedbackEvents.clear()
        live.shouldInterceptRequest(view, request(c))
        live.onPageStarted(view, c, null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("started"), callbacks.feedbackEvents)
    }


    @Test
    fun consecutiveExplicitGetRetriesPublishEveryPreStartNetworkError() {
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        val view = RecordingJavascriptWebView(context, displayedUrl = a)
        var epoch = 1L
        val live = JuntaWebViewClient(
            callbacks, logger, JuntaNavigationPolicy(null),
            currentNavigationEpoch = { epoch },
        )
        live.onPageStarted(view, a, null)
        repeat(4) { index ->
            epoch++
            live.admitExplicitNavigation(view, b)
            live.onReceivedError(view, request(b), TestWebResourceError(-2, "synthetic"))
            assertEquals(index + 1, callbacks.events.count { it == "error:NETWORK_ERROR" })
            assertEquals(b, callbacks.feedback.failedRetryUrl)
            assertFalse(callbacks.feedback.pending)
        }
    }

    @Test
    fun passiveFailureBeforePostedAdmissionCarriesGetButNeverPostRetryTarget() {
        for (method in listOf("GET", "POST", "PUT")) {
            val a = "https://portal.example/a"
            val b = "https://portal.example/b?ticket=private"
            val view = RecordingJavascriptWebView(context, displayedUrl = a)
            val receiver = RecordingBrowserCallbacks()
            val live = JuntaWebViewClient(receiver, logger, JuntaNavigationPolicy(null))
            live.onPageStarted(view, a, null)
            live.onPageFinished(view, a)
            receiver.feedbackEvents.clear()
            live.shouldInterceptRequest(view, request(b, method))
            live.onReceivedError(view, request(b, method), TestWebResourceError(-2, "synthetic"))
            assertEquals(listOf("error:NETWORK_ERROR"), receiver.events.filter { it.startsWith("error:") })
            assertEquals(b.takeIf { method == "GET" }, receiver.feedback.failedRetryUrl)
            assertFalse(receiver.feedback.pending)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(receiver.feedbackEvents.isEmpty())
            assertEquals(b.takeIf { method == "GET" }, receiver.feedback.failedRetryUrl)
            val explicitRetry = receiver.feedback.retryTarget(0L)
            assertEquals(b.takeIf { method == "GET" }, explicitRetry)
            assertNull(receiver.feedback.retryTarget(1L))
            receiver.feedback = receiver.feedback.retire()
            assertNull(receiver.feedback.retryTarget(0L))
            // The actual Retry handler loads the confirmed target, not the displayed A.
            explicitRetry?.let { target ->
                live.admitExplicitNavigation(view, target)
                assertEquals(b, receiver.feedback.retryUrl)
            }
        }
    }

    @Test
    fun passiveStartBeforePostedAdmissionCarriesGetButNeverPostRetryTarget() {
        for (method in listOf("GET", "POST")) {
            val a = "https://portal.example/a"
            val b = "https://portal.example/b"
            val view = RecordingJavascriptWebView(context, displayedUrl = a)
            val receiver = RecordingBrowserCallbacks()
            val live = JuntaWebViewClient(receiver, logger, JuntaNavigationPolicy(null))
            live.onPageStarted(view, a, null)
            live.onPageFinished(view, a)
            receiver.feedbackEvents.clear()
            live.shouldInterceptRequest(view, request(b, method))
            live.onPageStarted(view, b, null)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("started"), receiver.feedbackEvents)
            assertEquals(b.takeIf { method == "GET" }, receiver.feedback.retryUrl)
            live.onReceivedError(view, request(b, method), TestWebResourceError(-2, "synthetic"))
            assertEquals(b.takeIf { method == "GET" }, receiver.feedback.failedRetryUrl)
            assertFalse(receiver.feedback.pending)
        }
    }

    @Test
    fun settledSameUrlPassiveGetShowsFeedbackWithoutCredentialGrant() {
        val a = TRUSTED_PAGE
        val view = RecordingJavascriptWebView(context, displayedUrl = a)
        var grants = 0
        val live = JuntaWebViewClient(
            callbacks, logger, JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { ProfileId("junta-andalucia") },
            onClientAuthTarget = { _, _ -> grants++ },
        )
        live.onPageStarted(view, a, null)
        callbacks.feedbackEvents.clear()
        live.shouldInterceptRequest(view, request(a))
        live.shouldInterceptRequest(view, subframeRequest(a))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(callbacks.feedbackEvents.isEmpty())
        live.onPageCommitVisible(view, a)
        callbacks.feedbackEvents.clear()
        live.shouldInterceptRequest(view, subframeRequest(a))
        live.shouldInterceptRequest(view, request(a))
        live.shouldInterceptRequest(view, request(a))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("admitted:$a"), callbacks.feedbackEvents)
        assertTrue(callbacks.feedback.pending)
        assertFalse(live.hasPendingClientAuth())
        assertEquals(0, grants)
        live.onPageStarted(view, a, null)
        live.onPageFinished(view, a)
        assertFalse(callbacks.feedback.pending)
    }

    @Test
    fun profilelessMainFramePostCannotFallBackToProfileSigning() {
        var nativeCalls = 0
        val universalClient = profilelessClient { _, _, _ -> nativeCalls++; false }
        for (target in universalAfirmaTargets()) {
            assertTrue(universalClient.shouldOverrideUrlLoading(webView, request(target, method = "POST")))
            assertEquals(0, nativeCalls)
            assertFalse(callbacks.events.any { it.startsWith("afirma:") })
            assertTrue(callbacks.events.last().startsWith("blocked:"))
        }
    }

    @Test
    fun profilelessRejectedGetCannotFallBackToProfileSigning() {
        var nativeCalls = 0
        val universalClient = profilelessClient { _, _, _ -> nativeCalls++; false }
        for ((index, target) in universalAfirmaTargets().withIndex()) {
            assertTrue(universalClient.shouldOverrideUrlLoading(webView, request(target)))
            assertEquals(index + 1, nativeCalls)
            assertFalse(callbacks.events.any { it.startsWith("afirma:") })
            assertTrue(callbacks.events.last().startsWith("blocked:"))
        }
    }

    @Test
    fun profilelessIframeAndStaleViewCannotInvokeEitherSigningPath() {
        var nativeCalls = 0
        var active = true
        val universalClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(null),
            currentPageUrl = { "https://portal.synthetic.example/form" },
            isActiveWebView = { active },
            onNativeAfirmaInvocation = { _, _, _ -> nativeCalls++; true },
        )
        for (target in universalAfirmaTargets()) {
            assertTrue(universalClient.shouldOverrideUrlLoading(webView, subframeRequest(target)))
        }
        assertEquals(
            List(universalAfirmaTargets().size) { "blocked:UNSUPPORTED_AFIRMA_FRAME" },
            callbacks.events,
        )
        callbacks.events.clear()
        active = false
        for (target in universalAfirmaTargets()) {
            assertTrue(universalClient.shouldOverrideUrlLoading(webView, request(target)))
            assertTrue(universalClient.shouldOverrideUrlLoading(webView, request(target, method = "POST")))
        }
        assertEquals(0, nativeCalls)
        assertTrue(callbacks.events.isEmpty())
    }

    @Test
    fun profilelessAcceptedGetInvokesOnlyNativeSigningExactlyOnce() {
        val nativeCalls = mutableListOf<Triple<WebView, String, String>>()
        val universalClient = profilelessClient { view, raw, page ->
            nativeCalls += Triple(view, raw, page)
            true
        }
        for ((index, target) in universalAfirmaTargets().withIndex()) {
            assertTrue(universalClient.shouldOverrideUrlLoading(webView, request(target)))
            assertEquals(index + 1, nativeCalls.size)
            assertSame(webView, nativeCalls.last().first)
            assertEquals(universalAfirmaTargets().first(), nativeCalls.last().second)
            assertEquals("https://portal.synthetic.example/form", nativeCalls.last().third)
            assertTrue(callbacks.events.isEmpty())
        }
    }

    @Test
    fun reviewedRejectedNativeGetDoesNotInvokeLegacyOrOfficialFallback() {
        var nativeCalls = 0
        val reviewed = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            onNativeAfirmaInvocation = { _, _, _ -> nativeCalls++; false },
        ).also { it.requireUnifiedNativeAdmission = true }
        for (target in universalAfirmaTargets()) {
            assertTrue(reviewed.shouldOverrideUrlLoading(webView, request(target)))
        }
        assertEquals(universalAfirmaTargets().size, nativeCalls)
        assertTrue(callbacks.events.all { it.startsWith("blocked:") })
        assertTrue(reviewed.shouldOverrideUrlLoading(webView, request("afirma://unknown?x=1")))
        assertEquals(universalAfirmaTargets().size, nativeCalls)
    }

    private fun profilelessClient(
        invoke: (WebView, String, String) -> Boolean,
    ) = JuntaWebViewClient(
        callbacks = callbacks,
        logger = logger,
        navigationPolicy = JuntaNavigationPolicy(null),
        currentPageUrl = { "https://portal.synthetic.example/form" },
        onNativeAfirmaInvocation = invoke,
    )

    private fun universalAfirmaTargets(): List<String> {
        val query = "sign?algorithm=SHA256withRSA&format=CAdES&dat=c3ludGhldGlj"
        return listOf(
            "afirma://$query",
            "intent://$query#Intent;scheme=afirma;package=es.gob.afirma;end",
        )
    }

    @Test
    fun allowedNavigationReturnsFalseWithoutCallingLoadUrlOrCallbacks() {
        val overridden = client.shouldOverrideUrlLoading(
            webView,
            request("https://ssoweb.juntadeandalucia.es/login"),
        )

        assertFalse(overridden)
        assertTrue(callbacks.events.isEmpty())
        assertTrue(shadowOf(webView).lastLoadedUrl.isNullOrEmpty())
    }

    @Test
    fun crossProfileBrowsingAllowedButHttpStillBlocked() {
        assertFalse(
            client.shouldOverrideUrlLoading(
                webView,
                request("https://reg.redsara.es/es/"),
            ),
        )
        assertTrue(
            client.shouldOverrideUrlLoading(
                webView,
                request("http://example.org/help"),
            ),
        )

        assertEquals(
            listOf(
                "blocked:INSECURE_HTTP",
            ),
            callbacks.events,
        )
    }

    @Test
    fun exactOfvirtualMainFrameGetDowngradeIsReloadedAsHttps() {
        val ofvirtualCallbacks = RecordingBrowserCallbacks()
        val ofvirtualLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        val ofvirtualClient = JuntaWebViewClient(
            callbacks = ofvirtualCallbacks,
            logger = ofvirtualLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-ofvirtual")),
            currentPageUrl = {
                "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs"
            },
        )
        val target = "http://ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn?state=ok#done"

        val overridden = ofvirtualClient.shouldOverrideUrlLoading(webView, request(target))

        assertTrue(overridden)
        assertEquals(
            "https://ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn?state=ok#done",
            shadowOf(webView).lastLoadedUrl,
        )
        assertTrue(ofvirtualCallbacks.events.isEmpty())
        assertTrue(ofvirtualLogger.exportText().contains("event=NAVIGATION_ALLOWED"))
        assertTrue(ofvirtualLogger.exportText().contains("method=GET"))
    }

    @Test
    fun ofvirtualPostAndSubframeHttpDowngradesRemainBlocked() {
        val ofvirtualCallbacks = RecordingBrowserCallbacks()
        val ofvirtualClient = JuntaWebViewClient(
            callbacks = ofvirtualCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-ofvirtual")),
            currentPageUrl = {
                "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs"
            },
        )
        val target = "http://ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn"

        assertTrue(ofvirtualClient.shouldOverrideUrlLoading(webView, request(target, method = "POST")))
        assertTrue(ofvirtualClient.shouldOverrideUrlLoading(webView, subframeRequest(target)))

        assertEquals(
            listOf("blocked:INSECURE_HTTP"),
            ofvirtualCallbacks.events,
        )
        assertTrue(shadowOf(webView).lastLoadedUrl.isNullOrEmpty())
    }

    @Test
    fun publicHttpMainFrameGetLoadsOnlyTheHttpsUpgrade() {
        val publicClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(null),
            currentPageUrl = { "https://public.example/" },
        )
        for ((target, expected) in mapOf(
            "http://public.example:80/form?state=one#done" to "https://public.example/form?state=one#done",
            "http://public.example:8443/" to "https://public.example:8443/",
            "http://public.example:4443/" to "https://public.example:4443/",
        )) {
            assertTrue(publicClient.shouldOverrideUrlLoading(webView, request(target)))
            assertEquals(expected, shadowOf(webView).lastLoadedUrl)
        }
        assertTrue(callbacks.events.isEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun publicHttpPostSubframeAndLegacyCallbacksCannotReloadAsHttps() {
        val publicClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(null),
            currentPageUrl = { "https://public.example/" },
        )
        val target = "http://public.example:80/form?state=one"
        assertTrue(publicClient.shouldOverrideUrlLoading(webView, request(target, method = "POST")))
        assertTrue(publicClient.shouldOverrideUrlLoading(webView, subframeRequest(target)))
        assertTrue(publicClient.shouldOverrideUrlLoading(webView, target))
        assertTrue(shadowOf(webView).lastLoadedUrl.isNullOrEmpty())
        assertEquals(listOf("blocked:INSECURE_HTTP"), callbacks.events)
    }

    @Test
    @Suppress("DEPRECATION")
    fun subframeAndLegacyBlockedNavigationCannotReachApplicationCallback() {
        val frameCallbacks = RecordingBrowserCallbacks()
        val frameLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        val frameClient = JuntaWebViewClient(
            callbacks = frameCallbacks,
            logger = frameLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-ofvirtual")),
            currentPageUrl = {
                "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs"
            },
        )
        val insecure =
            "http://ws072.juntadeandalucia.es/ofvirtual/auth/legacyReturn?token=frame-secret"
        val crossProfile = "https://reg.redsara.es/es/?token=cross-frame-secret#fragment"
        val unsupported = "custom-scheme://host/path?token=scheme-frame-secret"
        val legacy = "https://reg.redsara.es/es/?token=legacy-frame-secret"

        assertTrue(frameClient.shouldOverrideUrlLoading(webView, subframeRequest(insecure)))
        assertFalse(frameClient.shouldOverrideUrlLoading(webView, subframeRequest(crossProfile)))
        assertTrue(frameClient.shouldOverrideUrlLoading(webView, subframeRequest(unsupported)))
        assertFalse(frameClient.shouldOverrideUrlLoading(webView, legacy))

        assertEquals(emptyList<String>(), frameCallbacks.events)
        assertTrue(shadowOf(webView).lastLoadedUrl.isNullOrEmpty())
        val exported = frameLogger.exportText()
        assertTrue(exported.contains("reason=INSECURE_HTTP"))
        assertFalse(exported.contains("reason=CROSS_PROFILE_NAVIGATION"))
        assertTrue(exported.contains("reason=UNSUPPORTED_SCHEME"))
        assertTrue(exported.contains("main_frame=false"))
        assertFalse(exported.contains("frame-secret"))
    }

    @Test
    fun staleWebViewCannotDeliverNavigationOrLifecycleCallbacks() {
        var active = true
        val staleCallbacks = RecordingBrowserCallbacks()
        val staleClient = JuntaWebViewClient(
            callbacks = staleCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            isActiveWebView = { active },
        )
        active = false

        assertTrue(
            staleClient.shouldOverrideUrlLoading(
                webView,
                request("https://example.org/help"),
            ),
        )
        assertTrue(
            staleClient.shouldOverrideUrlLoading(
                webView,
                request("afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc"),
            ),
        )
        staleClient.onPageStarted(webView, TRUSTED_PAGE, null)
        staleClient.onPageFinished(webView, TRUSTED_PAGE)

        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        val sslError = Shadow.newInstanceOf(SslError::class.java)
        staleClient.onReceivedSslError(webView, handler, sslError)

        val safeBrowsing = RecordingSafeBrowsingResponse()
        staleClient.onSafeBrowsingHit(
            webView,
            request("https://www.juntadeandalucia.es/suspicious"),
            0,
            safeBrowsing,
        )

        assertTrue(staleCallbacks.events.isEmpty())
        assertTrue(shadowOf(handler).wasCancelCalled())
        assertFalse(shadowOf(handler).wasProceedCalled())
        assertTrue(safeBrowsing.backToSafetyCalled)
        assertFalse(safeBrowsing.proceedCalled)
    }

    @Test
    fun staleWebViewSafeBrowsingFailsClosedWithoutRecordingDiagnostic() {
        val staleLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        var active = true
        val staleCallbacks = RecordingBrowserCallbacks()
        val staleClient = JuntaWebViewClient(
            callbacks = staleCallbacks,
            logger = staleLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            isActiveWebView = { active },
        )
        active = false
        val safeBrowsing = RecordingSafeBrowsingResponse()

        staleClient.onSafeBrowsingHit(
            webView,
            request("https://www.juntadeandalucia.es/suspicious"),
            0,
            safeBrowsing,
        )

        assertTrue(safeBrowsing.backToSafetyCalled)
        assertFalse(safeBrowsing.proceedCalled)
        assertTrue(staleCallbacks.events.isEmpty())
        assertEquals("", staleLogger.exportText())
    }

    @Test
    fun staleWebViewMainFrameNetworkErrorDoesNotRecordDiagnostic() {
        val staleLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        var active = true
        val staleCallbacks = RecordingBrowserCallbacks()
        val staleClient = JuntaWebViewClient(
            callbacks = staleCallbacks,
            logger = staleLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            isActiveWebView = { active },
        )
        active = false

        staleClient.onReceivedError(
            webView,
            request(TRUSTED_PAGE),
            TestWebResourceError(-2, "synthetic network failure"),
        )

        assertTrue(staleCallbacks.events.isEmpty())
        assertEquals("", staleLogger.exportText())
    }

    @Test
    fun staleWebViewCancelsSslErrorWithoutRecordingDiagnostic() {
        val staleLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        var active = true
        val staleClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = staleLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            isActiveWebView = { active },
        )
        active = false
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        val sslError = Shadow.newInstanceOf(SslError::class.java)

        staleClient.onReceivedSslError(webView, handler, sslError)

        assertTrue(shadowOf(handler).wasCancelCalled())
        assertFalse(shadowOf(handler).wasProceedCalled())
        assertEquals("", staleLogger.exportText())
    }

    @Test
    fun staleWebViewDoesNotRecordNetworkRequestDiagnostics() {
        val staleLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        var active = true
        val staleClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = staleLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            isActiveWebView = { active },
        )
        active = false

        staleClient.shouldInterceptRequest(
            webView,
            request(
                "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs?firmaB64=stale-secret",
                method = "POST",
            ),
        )

        assertEquals("", staleLogger.exportText())
    }

    @Test
    fun activeViewPredicateFailureIsFailClosed() {
        val staleCallbacks = RecordingBrowserCallbacks()
        val staleClient = JuntaWebViewClient(
            callbacks = staleCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
            isActiveWebView = { error("ownership probe failed") },
        )

        assertTrue(
            staleClient.shouldOverrideUrlLoading(
                webView,
                request("https://example.org/help"),
            ),
        )
        assertTrue(staleCallbacks.events.isEmpty())
    }

    @Test
    fun seguridadSocialValidatedHandoffReachesUserConfirmation() {
        val sedessCallbacks = RecordingBrowserCallbacks()
        val sedessClient = JuntaWebViewClient(
            callbacks = sedessCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("seguridad-social-sede-autofirma")),
            currentPageUrl = { SEGURIDAD_SOCIAL_RETURN_PAGE },
        )
        val target =
            "intent://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj" +
                "#Intent;scheme=afirma;package=es.gob.afirma;end"

        assertTrue(sedessClient.shouldOverrideUrlLoading(webView, request(target)))

        assertEquals(
            listOf("official-autofirma:sign"),
            sedessCallbacks.events,
        )
    }

    @Test
    fun seguridadSocialOfficialAutoFirmaHandoffRejectsSubframesAndPost() {
        val sedessCallbacks = RecordingBrowserCallbacks()
        val sedessClient = JuntaWebViewClient(
            callbacks = sedessCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("seguridad-social-sede-autofirma")),
            currentPageUrl = { SEGURIDAD_SOCIAL_RETURN_PAGE },
        )
        val target = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj"

        assertTrue(sedessClient.shouldOverrideUrlLoading(webView, subframeRequest(target)))
        assertEquals(listOf("blocked:UNSUPPORTED_AFIRMA_FRAME"), sedessCallbacks.events)
        sedessCallbacks.events.clear()

        assertTrue(sedessClient.shouldOverrideUrlLoading(webView, request(target, method = "POST")))
        assertEquals(
            emptyList<String>(),
            sedessCallbacks.events,
        )
    }

    @Test
    fun externalHttpsBrowsesWhileTrustedAfirmaUsesNativeBridge() {
        assertFalse(
            client.shouldOverrideUrlLoading(webView, request("https://example.org/help")),
        )
        assertTrue(
            client.shouldOverrideUrlLoading(
                webView,
                request("afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc"),
            ),
        )
        assertTrue(
            client.shouldOverrideUrlLoading(
                webView,
                request(
                    "intent://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc" +
                        "#Intent;scheme=afirma;package=es.gob.afirma;end",
                ),
            ),
        )

        assertEquals(listOf("afirma:sign", "afirma:sign"), callbacks.events)
    }

    @Test
    @Suppress("DEPRECATION")
    fun subframeAndLegacyExternalHttpsCannotReachNativeHandoff() {
        val frameCallbacks = RecordingBrowserCallbacks()
        val frameLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        val frameClient = JuntaWebViewClient(
            callbacks = frameCallbacks,
            logger = frameLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
        )
        val external = "https://example.org/help?token=external-frame-secret#fragment"

        assertFalse(frameClient.shouldOverrideUrlLoading(webView, subframeRequest(external)))
        assertFalse(frameClient.shouldOverrideUrlLoading(webView, external))

        assertEquals(emptyList<String>(), frameCallbacks.events)
        val exported = frameLogger.exportText()
        assertFalse(exported.contains("reason=UNTRUSTED_EXTERNAL_NAVIGATION"))
        assertFalse(exported.contains("event=EXTERNAL_NAVIGATION"))
        assertFalse(exported.contains("external-frame-secret"))
    }

    @Test
    fun subframeExternalIntentFallbackCannotReachNativeHandoff() {
        val fallbackIntent =
            "intent://scan/#Intent;scheme=zxing;" +
                "S.browser_fallback_url=https%3A%2F%2Fexample.org%2Fhelp;end"
        val mainCallbacks = RecordingBrowserCallbacks()
        val mainClient = JuntaWebViewClient(
            callbacks = mainCallbacks,
            logger = SanitizedLogger(
                Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
            ),
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
        )
        val frameCallbacks = RecordingBrowserCallbacks()
        val frameLogger = SanitizedLogger(
            Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC),
        )
        val frameClient = JuntaWebViewClient(
            callbacks = frameCallbacks,
            logger = frameLogger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
        )

        assertTrue(mainClient.shouldOverrideUrlLoading(webView, request(fallbackIntent)))
        assertEquals(
            listOf("blocked:UNTRUSTED_EXTERNAL_NAVIGATION"),
            mainCallbacks.events,
        )

        assertTrue(frameClient.shouldOverrideUrlLoading(webView, subframeRequest(fallbackIntent)))
        assertEquals(emptyList<String>(), frameCallbacks.events)
        val exported = frameLogger.exportText()
        assertTrue(exported.contains("reason=UNTRUSTED_EXTERNAL_NAVIGATION"))
        assertTrue(exported.contains("main_frame=false"))
        assertFalse(exported.contains("event=EXTERNAL_NAVIGATION"))
    }

    @Test
    fun subframeAfirmaAndEmbeddedIntentCannotReachNativeCallbacks() {
        val frameCallbacks = RecordingBrowserCallbacks()
        val frameClient = JuntaWebViewClient(
            callbacks = frameCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
        )
        val afirma = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc"
        val embeddedIntent =
            "intent://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc" +
                "#Intent;scheme=afirma;package=es.gob.afirma;end"

        assertTrue(frameClient.shouldOverrideUrlLoading(webView, subframeRequest(afirma)))
        assertTrue(
            frameClient.shouldOverrideUrlLoading(webView, subframeRequest(embeddedIntent)),
        )

        assertEquals(
            listOf("blocked:UNSUPPORTED_AFIRMA_FRAME", "blocked:UNSUPPORTED_AFIRMA_FRAME"),
            frameCallbacks.events,
        )
        val exported = logger.exportText()
        assertTrue(exported.contains("reason=UNSUPPORTED_AFIRMA_FRAME"))
        assertTrue(exported.contains("main_frame=false"))
        assertFalse(exported.contains("dat=abc"))
    }

    @Test
    fun unprofiledSubframeReportsRefusalWithoutPreparingNativeSignature() {
        val frameCallbacks = RecordingBrowserCallbacks()
        var nativeInvocations = 0
        val frameClient = JuntaWebViewClient(
            callbacks = frameCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(null),
            currentPageUrl = { "https://public.synthetic.example/" },
            onNativeAfirmaInvocation = { _, _, _ -> nativeInvocations++; true },
        )

        assertTrue(frameClient.shouldOverrideUrlLoading(
            webView,
            subframeRequest("afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=c2VjcmV0"),
        ))

        assertEquals(0, nativeInvocations)
        assertEquals(listOf("blocked:UNSUPPORTED_AFIRMA_FRAME"), frameCallbacks.events)
        assertFalse(logger.exportText().contains("c2VjcmV0"))
    }

    @Test
    fun inactiveSubframeCannotDisplayRefusalInCurrentBrowser() {
        val frameCallbacks = RecordingBrowserCallbacks()
        val frameClient = JuntaWebViewClient(
            callbacks = frameCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(null),
            isActiveWebView = { false },
        )

        assertTrue(frameClient.shouldOverrideUrlLoading(
            webView,
            subframeRequest("afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj"),
        ))

        assertTrue(frameCallbacks.events.isEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun legacyAfirmaCallbackCannotReachNativeCallbacks() {
        val legacyCallbacks = RecordingBrowserCallbacks()
        val legacyClient = JuntaWebViewClient(
            callbacks = legacyCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentPageUrl = { TRUSTED_PAGE },
        )
        val afirma = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=abc"

        assertTrue(legacyClient.shouldOverrideUrlLoading(webView, afirma))

        assertEquals(emptyList<String>(), legacyCallbacks.events)
    }

    @Test
    fun playStoreFallbackIsConsumedAndRecordedWithoutExternalLaunch() {
        val overridden = client.shouldOverrideUrlLoading(
            webView,
            request("market://details?id=es.gob.afirma"),
        )

        assertTrue(overridden)
        assertEquals(
            listOf("blocked:PLAY_STORE_FALLBACK"),
            callbacks.events,
        )
        assertTrue(logger.exportText().contains("event=PLAY_STORE_FALLBACK_INTERCEPTED"))
    }

    @Test
    fun ordinaryHttpsPostIsNotConvertedToGetAndLogsNoSensitiveData() {
        val secret = "certificate-secret-canary"
        val target =
            "https://reg.redsara.es/es/continue?certificate=$secret#fragment"

        assertFalse(client.shouldOverrideUrlLoading(webView, request(target, method = "POST")))
        client.shouldInterceptRequest(
            webView,
            request(
                "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs?firmaB64=$secret",
                method = "POST",
            ),
        )

        val exported = logger.exportText()
        assertTrue(exported.contains("event=NAVIGATION_ALLOWED"))
        assertFalse(exported.contains("reason=CROSS_PROFILE_NAVIGATION"))
        assertTrue(exported.contains("event=NETWORK_REQUEST"))
        assertTrue(exported.contains("host=ws072.juntadeandalucia.es"))
        assertTrue(exported.contains("method=POST"))
        assertFalse(exported.contains(secret))
        assertFalse(exported.contains("certificate="))
        assertFalse(exported.contains("firmaB64="))
    }

    @Test
    fun mainDocumentCertificateFailureIsVisibleAndNeverBypassesTls() {
        val url = "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do?utm_source=chatgpt.com"
        client.onPageStarted(webView, url, null)
        callbacks.events.clear()
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        val cert = android.net.http.SslCertificate("CN=synthetic.invalid", "CN=synthetic.invalid", "", "")
        val error = SslError(SslError.SSL_UNTRUSTED, cert, url)

        client.onReceivedSslError(webView, handler, error)

        assertTrue(shadowOf(handler).wasCancelCalled())
        assertFalse(shadowOf(handler).wasProceedCalled())
        assertEquals(listOf("error:SSL_ERROR"), callbacks.events)
    }

    @Test
    fun subresourceCertificateFailureDoesNotReplaceMainDocument() {
        val url = "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do"
        client.onPageStarted(webView, url, null)
        callbacks.events.clear()
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        val cert = android.net.http.SslCertificate("CN=synthetic.invalid", "CN=synthetic.invalid", "", "")
        client.onReceivedSslError(webView, handler,
            SslError(SslError.SSL_UNTRUSTED, cert, "https://sedeelectronica.ifef.es/static/banner.png"))

        assertTrue(shadowOf(handler).wasCancelCalled())
        assertFalse(shadowOf(handler).wasProceedCalled())
        assertTrue(callbacks.events.isEmpty())
    }

    @Test
    fun sslErrorsAlwaysCancelWithoutUnownedApplicationError() {
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        val sslError = Shadow.newInstanceOf(SslError::class.java)

        client.onReceivedSslError(webView, handler, sslError)

        val shadowHandler = shadowOf(handler)
        assertTrue(shadowHandler.wasCancelCalled())
        assertFalse(shadowHandler.wasProceedCalled())
        assertEquals(emptyList<String>(), callbacks.events)
        assertTrue(logger.exportText().contains("event=SSL_ERROR_CANCELLED"))
    }

    @Test
    fun tarragonaExactTopLevelPostArmsOnlyTheMatchingInPlaceClientTlsChallenge() {
        val profileId = ProfileId("diputacion-tarragona-sede")
        val target = "https://cert.valid.aoc.cat/o/oauth2/cert"
        var captured: AuthorizedClientAuthTarget? = null
        var capturedRequest: ClientCertRequest? = null
        val tarragonaClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 200L },
            onInPlaceClientAuthChallenge = { authorized, request, _, _ ->
                captured = authorized
                capturedRequest = request
            },
        )

        tarragonaClient.onPageStarted(webView, TARRAGONA_VALID_SOURCE, null)
        assertNull(tarragonaClient.shouldInterceptRequest(webView, request(target, method = "POST")))
        val clientCert = RecordingClientCertRequest(requestHost = "cert.valid.aoc.cat")
        tarragonaClient.onReceivedClientCertRequest(webView, clientCert)

        assertEquals(profileId, captured?.profileId)
        assertEquals(target, captured?.target?.toASCIIString())
        assertSame(clientCert, capturedRequest)
        assertEquals(0, clientCert.ignores)
    }

    @Test
    fun malagaExactTopLevelPostArmsTheInPlaceClaveClientTlsChallenge() {
        val profileId = ProfileId("diputacion-malaga-instancia-general")
        var captured: AuthorizedClientAuthTarget? = null
        var capturedRequest: ClientCertRequest? = null
        val malagaClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 205L },
            onInPlaceClientAuthChallenge = { authorized, request, _, _ ->
                captured = authorized
                capturedRequest = request
            },
        )

        malagaClient.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
        assertNull(malagaClient.shouldInterceptRequest(webView, request(MALAGA_CLAVE_CERT_TARGET, method = "POST")))
        val clientCert = RecordingClientCertRequest(requestHost = "pasarela-ident.clave.gob.es")
        malagaClient.onReceivedClientCertRequest(webView, clientCert)

        assertEquals(profileId, captured?.profileId)
        assertEquals(MALAGA_CLAVE_CERT_TARGET, captured?.target?.toASCIIString())
        assertSame(clientCert, capturedRequest)
        assertEquals(0, clientCert.ignores)
    }

    @Test
    fun expiredClaveInPlaceGrantFallsBackToConsentAndLogsWhyAndHowLate() {
        val profileId = ProfileId("diputacion-malaga-instancia-general")
        var inPlaceCalls = 0
        var interactiveCalls = 0
        // The grant is observed 45 s in the past: beyond even the 30 s Cl@ve challenge window.
        val lateClock = { MonotonicSecurityTime.nowNanos() - Duration.ofSeconds(45).toNanos() }
        val malagaClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry, lateClock),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 206L },
            onInPlaceClientAuthChallenge = { _, _, _, _ -> inPlaceCalls++ },
            onInteractiveClientAuthChallenge = { _, _ -> interactiveCalls++ },
        )

        malagaClient.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
        assertNull(malagaClient.shouldInterceptRequest(webView, request(MALAGA_CLAVE_CERT_TARGET, method = "POST")))
        malagaClient.onReceivedClientCertRequest(
            webView,
            RecordingClientCertRequest(requestHost = "pasarela-ident.clave.gob.es"),
        )

        assertEquals(0, inPlaceCalls)
        assertEquals(1, interactiveCalls)
        assertTrue(logger.exportText().contains("stage=client-auth-fallback-expired-30-60s"))
    }

    @Test
    fun clientCertChallengeWithoutArmedGrantLogsNoPendingFallback() {
        val request = RecordingClientCertRequest(requestHost = "pasarela-ident.clave.gob.es")

        client.onReceivedClientCertRequest(webView, request)

        assertEquals(1, request.ignores)
        assertTrue(logger.exportText().contains("stage=client-auth-fallback-no-pending"))
    }

    @Test
    fun malagaClavePostSourceCanArmTargetBeforeSourcePageStartCallback() {
        val profileId = ProfileId("diputacion-malaga-instancia-general")
        var captured: AuthorizedClientAuthTarget? = null
        var capturedRequest: ClientCertRequest? = null
        val malagaClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 207L },
            onInPlaceClientAuthChallenge = { authorized, request, _, _ ->
                captured = authorized
                capturedRequest = request
            },
        )

        // Chromium can report the source POST and immediately report the target POST before
        // WebViewClient.onPageStarted(ServiceRedirect) has run on the UI thread.
        malagaClient.onPageStarted(webView, MALAGA_CLAVE_SERVICE_PROVIDER_URL, null)
        assertNull(
            malagaClient.shouldInterceptRequest(
                webView,
                request(MALAGA_CLAVE_SERVICE_REDIRECT, method = "POST"),
            ),
        )
        assertNull(
            malagaClient.shouldInterceptRequest(
                webView,
                request(MALAGA_CLAVE_CERT_TARGET, method = "POST"),
            ),
        )
        val clientCert = RecordingClientCertRequest(requestHost = "pasarela-ident.clave.gob.es")
        malagaClient.onReceivedClientCertRequest(webView, clientCert)

        assertEquals(profileId, captured?.profileId)
        assertEquals(MALAGA_CLAVE_CERT_TARGET, captured?.target?.toASCIIString())
        assertSame(clientCert, capturedRequest)
        assertEquals(0, clientCert.ignores)
    }

    @Test
    fun malagaPostNavigationCallbackKeepsExactTargetInWebViewAndArmsClientTls() {
        val profileId = ProfileId("diputacion-malaga-instancia-general")
        var currentUrl = MALAGA_CLAVE_SERVICE_PROVIDER_URL
        var captured: AuthorizedClientAuthTarget? = null
        var capturedRequest: ClientCertRequest? = null
        val malagaClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentPageUrl = { currentUrl },
            currentNavigationEpoch = { 208L },
            onInPlaceClientAuthChallenge = { authorized, request, _, _ ->
                captured = authorized
                capturedRequest = request
            },
        )

        malagaClient.onPageStarted(webView, currentUrl, null)
        assertFalse(
            malagaClient.shouldOverrideUrlLoading(
                webView,
                request(MALAGA_CLAVE_SERVICE_REDIRECT, method = "POST"),
            ),
        )

        currentUrl = MALAGA_CLAVE_SERVICE_REDIRECT
        assertFalse(
            malagaClient.shouldOverrideUrlLoading(
                webView,
                request(MALAGA_CLAVE_CERT_TARGET, method = "POST"),
            ),
        )

        val clientCert = RecordingClientCertRequest(requestHost = "pasarela-ident.clave.gob.es")
        malagaClient.onReceivedClientCertRequest(webView, clientCert)

        assertEquals(profileId, captured?.profileId)
        assertEquals(MALAGA_CLAVE_CERT_TARGET, captured?.target?.toASCIIString())
        assertSame(clientCert, capturedRequest)
        assertEquals(0, clientCert.ignores)
    }

    @Test
    fun methodPreservingRedirectStillArmsExactClavePostChallenge() {
        // WebResourceRequest exposes isRedirect and method, not the HTTP 307/308 status.
        val cases = listOf(
            Triple("diputacion-tarragona-sede", TARRAGONA_VALID_SOURCE, "https://cert.valid.aoc.cat/o/oauth2/cert"),
            Triple("diputacion-malaga-instancia-general", MALAGA_CLAVE_SERVICE_REDIRECT, MALAGA_CLAVE_CERT_TARGET),
        )
        for ((profileName, source, target) in cases) {
            val profile = ProfileId(profileName)
            val fresh = mutableListOf<AuthorizedClientAuthTarget>()
            val challenges = mutableListOf<AuthorizedClientAuthTarget>()
            val client = JuntaWebViewClient(
                callbacks = RecordingBrowserCallbacks(),
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
                currentPageUrl = { source },
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
                activeProfileId = { profile },
                currentNavigationEpoch = { 200L },
                onClientAuthTarget = { authorized, _ -> fresh.add(authorized) },
                onInPlaceClientAuthChallenge = { authorized, _, _, _ -> challenges.add(authorized) },
            )
            client.onPageStarted(webView, source, null)
            assertFalse(client.shouldOverrideUrlLoading(webView, redirectRequest(target, "POST")))
            assertTrue(client.hasPendingClientAuth())
            assertTrue(fresh.isEmpty())
            val cert = RecordingClientCertRequest(requestHost = java.net.URI(target).host)
            client.onReceivedClientCertRequest(webView, cert)
            assertEquals(target, challenges.single().target.toASCIIString())
            assertEquals(0, cert.ignores)
        }
    }

    @Test
    fun malagaGetWrongTargetAndUnarmedClientCertificateChallengeFailClosed() {
        val profileId = ProfileId("diputacion-malaga-instancia-general")
        val scenarios = listOf(
            "GET" to MALAGA_CLAVE_CERT_TARGET,
            "POST" to MALAGA_CLAVE_CERT_TARGET.replace("/AuthenticateCitizen", "/other"),
            "POST" to "$MALAGA_CLAVE_CERT_TARGET?extra=1",
        )
        scenarios.forEachIndexed { index, (method, target) ->
            var callbackCount = 0
            val malagaClient = JuntaWebViewClient(
                callbacks = RecordingBrowserCallbacks(),
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(profileId),
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
                activeProfileId = { profileId },
                currentNavigationEpoch = { 206L + index },
                onInPlaceClientAuthChallenge = { _, _, _, _ -> callbackCount++ },
            )
            malagaClient.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
            assertNull(malagaClient.shouldInterceptRequest(webView, request(target, method = method)))
            val clientCert = RecordingClientCertRequest(requestHost = "pasarela-ident.clave.gob.es")
            malagaClient.onReceivedClientCertRequest(webView, clientCert)
            assertEquals(0, callbackCount)
            assertEquals(1, clientCert.ignores)
        }
    }

    @Test
    fun tarragonaGetWrongTargetAndUnarmedClientCertificateChallengeFailClosed() {
        val profileId = ProfileId("diputacion-tarragona-sede")
        val scenarios = listOf(
            "GET" to "https://cert.valid.aoc.cat/o/oauth2/cert",
            "POST" to "https://cert.valid.aoc.cat/o/oauth2/other",
            "POST" to "https://cert.valid.aoc.cat/o/oauth2/cert?extra=1",
        )

        scenarios.forEachIndexed { index, (method, target) ->
            var callbackCount = 0
            val tarragonaClient = JuntaWebViewClient(
                callbacks = RecordingBrowserCallbacks(),
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(profileId),
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
                activeProfileId = { profileId },
                currentNavigationEpoch = { 210L + index },
                onInPlaceClientAuthChallenge = { _, _, _, _ -> callbackCount++ },
            )
            tarragonaClient.onPageStarted(webView, TARRAGONA_VALID_SOURCE, null)
            assertNull(tarragonaClient.shouldInterceptRequest(webView, request(target, method = method)))
            val clientCert = RecordingClientCertRequest(requestHost = "cert.valid.aoc.cat")
            tarragonaClient.onReceivedClientCertRequest(webView, clientCert)
            assertEquals(0, callbackCount)
            assertEquals(1, clientCert.ignores)
        }
    }

    @Test
    fun normalWebViewAlwaysIgnoresClientCertificateRequests() {
        val request = RecordingClientCertRequest()

        client.onReceivedClientCertRequest(webView, request)

        assertEquals(1, request.ignores)
        assertEquals(0, request.proceeds)
        assertEquals(0, request.cancels)
    }

    @Test
    fun safeBrowsingHitsAlwaysReturnToSafety() {
        val response = RecordingSafeBrowsingResponse()

        client.onSafeBrowsingHit(
            webView,
            request("https://www.juntadeandalucia.es/suspicious"),
            0,
            response,
        )

        assertTrue(response.backToSafetyCalled)
        assertFalse(response.proceedCalled)
        assertFalse(response.interstitialCalled)
        assertEquals(listOf("error:SAFE_BROWSING"), callbacks.events)
        assertTrue(logger.exportText().contains("event=SAFE_BROWSING_BLOCKED"))

        callbacks.events.clear()
        val subframeResponse = RecordingSafeBrowsingResponse()
        client.onSafeBrowsingHit(
            webView,
            subframeRequest("https://www.juntadeandalucia.es/suspicious-frame"),
            0,
            subframeResponse,
        )

        assertTrue(subframeResponse.backToSafetyCalled)
        assertFalse(subframeResponse.proceedCalled)
        assertFalse(subframeResponse.interstitialCalled)
        assertEquals(emptyList<String>(), callbacks.events)
    }

    @Test
    fun rendererDeathIsAcknowledgedForTheExactAffectedWebView() {
        val detail = RecordingRenderProcessGoneDetail(didCrashValue = true)

        assertTrue(client.onRenderProcessGone(webView, detail))

        assertSame(webView, callbacks.rendererView)
        assertEquals(listOf("renderer"), callbacks.events)
    }

    @Test
    fun blankFinishedDocumentFailsClosedWithRetryableError() {
        val recordingWebView = RecordingJavascriptWebView(context, result = "\"blank\"")
        val blankCallbacks = RecordingBrowserCallbacks()
        val blankClient = JuntaWebViewClient(
            callbacks = blankCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        blankClient.onPageFinished(recordingWebView, "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do")
        settleBlankDocumentProbe()

        assertEquals(1, recordingWebView.evaluatedScripts.size)
        assertEquals(
            listOf(
                "url:https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do",
                "error:BLANK_DOCUMENT",
            ),
            blankCallbacks.events,
        )
    }

    @Test
    fun staleBlankProbeAfterEpochChangeIsDiscarded() {
        var epoch = 1L
        val recordingWebView = RecordingJavascriptWebView(
            context,
            result = "\"blank\"",
            autoDeliverResult = false,
        )
        val staleCallbacks = RecordingBrowserCallbacks()
        val staleClient = JuntaWebViewClient(
            callbacks = staleCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentNavigationEpoch = { epoch },
        )

        staleClient.onPageFinished(
            recordingWebView,
            "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do",
        )
        settleBlankDocumentProbe()
        epoch = 2L
        recordingWebView.deliverResult("\"blank\"")

        assertFalse(staleCallbacks.events.any { it == "error:BLANK_DOCUMENT" })
    }

    @Test
    fun staleBlankProbeAfterTopLevelUrlChangeIsDiscarded() {
        val firstUrl = "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do"
        val secondUrl = "https://www.juntadeandalucia.es/servicios/procedencia"
        val recordingWebView = RecordingJavascriptWebView(
            context,
            result = "\"blank\"",
            autoDeliverResult = false,
        )
        val staleCallbacks = RecordingBrowserCallbacks()
        val staleClient = JuntaWebViewClient(
            callbacks = staleCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        staleClient.onPageFinished(recordingWebView, firstUrl)
        settleBlankDocumentProbe()
        staleClient.onPageStarted(recordingWebView, secondUrl, null)
        recordingWebView.deliverResult("\"blank\"")

        assertFalse(staleCallbacks.events.any { it == "error:BLANK_DOCUMENT" })
    }

    @Test
    fun currentBlankProbeWithSameEpochAndUrlReportsErrorOnce() {
        val url = "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do"
        val recordingWebView = RecordingJavascriptWebView(
            context,
            result = "\"blank\"",
            autoDeliverResult = false,
        )
        val currentCallbacks = RecordingBrowserCallbacks()
        val currentClient = JuntaWebViewClient(
            callbacks = currentCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        currentClient.onPageFinished(recordingWebView, url)
        settleBlankDocumentProbe()
        recordingWebView.deliverResult("\"blank\"")

        assertEquals(1, currentCallbacks.events.count { it == "error:BLANK_DOCUMENT" })
    }

    @Test
    fun blankShellThatNavigatesWithinTheSettleWindowIsNeverProbed() {
        val firstUrl = "https://sede.tenerife.es/"
        val secondUrl = "https://sede.tenerife.es/es/"
        val recordingWebView = RecordingJavascriptWebView(context, result = "\"blank\"")
        val shellCallbacks = RecordingBrowserCallbacks()
        val shellClient = JuntaWebViewClient(
            callbacks = shellCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        shellClient.onPageFinished(recordingWebView, firstUrl)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000L))
        assertTrue(recordingWebView.evaluatedScripts.none { it.contains("'blank'") })
        shellClient.onPageStarted(recordingWebView, secondUrl, null)
        settleBlankDocumentProbe()

        assertTrue(recordingWebView.evaluatedScripts.none { it.contains("'blank'") })
        assertTrue(shellCallbacks.events.none { it == "error:BLANK_DOCUMENT" })
    }

    @Test
    fun finishedDocumentWithVisibleContentDoesNotReportBlankDocument() {
        val recordingWebView = RecordingJavascriptWebView(context, result = "\"content\"")
        val contentCallbacks = RecordingBrowserCallbacks()
        val contentClient = JuntaWebViewClient(
            callbacks = contentCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        contentClient.onPageFinished(recordingWebView, "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do")
        settleBlankDocumentProbe()

        assertTrue(contentCallbacks.events.none { it == "error:BLANK_DOCUMENT" })
    }

    @Test
    fun mainFrameNetworkErrorSuppressesSubsequentBlankDocumentError() {
        val failedUrl = "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert"
        val recordingWebView = RecordingJavascriptWebView(context, result = "\"blank\"", displayedUrl = failedUrl)
        val errorCallbacks = RecordingBrowserCallbacks()
        val errorClient = JuntaWebViewClient(
            callbacks = errorCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        errorClient.onPageStarted(recordingWebView, failedUrl, null)
        errorClient.onReceivedError(
            recordingWebView,
            request(failedUrl),
            TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "net::ERR_CONNECTION_TIMED_OUT"),
        )
        errorClient.onPageFinished(recordingWebView, failedUrl)
        settleBlankDocumentProbe()

        assertTrue(errorCallbacks.events.contains("error:NETWORK_ERROR"))
        assertTrue(errorCallbacks.events.none { it == "error:BLANK_DOCUMENT" })
        assertTrue(recordingWebView.evaluatedScripts.none { it.contains("'blank'") })
    }

    @Test
    fun staleFinishAndDelayedErrorFromSupersededNavigationNeverOverwriteVisiblePortal() {
        val ws235 = "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert"
        val ws104 = CARNE_JOVEN_INDEX
        val recordingWebView = RecordingJavascriptWebView(context, result = "\"blank\"", displayedUrl = ws235)
        val staleCallbacks = RecordingBrowserCallbacks()
        val staleClient = JuntaWebViewClient(
            callbacks = staleCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        staleClient.onPageStarted(recordingWebView, ws235, null)
        staleClient.onPageStarted(recordingWebView, ws104, null)
        staleCallbacks.events.clear()

        for (shown in listOf(ws235, null, ws104)) {
            recordingWebView.displayedUrl = shown
            staleClient.onReceivedError(
                recordingWebView,
                request(ws235),
                TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "net::ERR_CONNECTION_TIMED_OUT"),
            )
            staleClient.onPageFinished(recordingWebView, ws235)
            staleClient.onReceivedHttpError(
                recordingWebView, request(ws235),
                WebResourceResponse("text/html", "utf-8", 502, "Bad Gateway", emptyMap(), null),
            )
            val response = RecordingSafeBrowsingResponse()
            staleClient.onSafeBrowsingHit(recordingWebView, request(ws235), 0, response)
            assertTrue(response.backToSafetyCalled)
            settleBlankDocumentProbe()
        }

        assertTrue(staleCallbacks.events.isEmpty())
        assertTrue(recordingWebView.evaluatedScripts.none { it.contains("'blank'") })
    }


    @Test
    fun delayedSourceErrorWithLaggingOrNullDisplayPreservesClaimedTargetReservation() {
        for (shown in listOf(veaSourceUrl(), null)) {
            assertStaleSourceCallbacksPreserveClaim(shown, listOf(0, 1, 2, 3))
        }
    }

    @Test
    fun seededRetiredCallbacksNeverRetireClaimedGrantOrFailCurrentAttempt() {
        val random = Random(202612087)
        repeat(12) {
            val shown = if (random.nextBoolean()) veaSourceUrl() else null
            assertStaleSourceCallbacksPreserveClaim(shown, (0..3).shuffled(random))
        }
    }

    @Test
    fun redirectAliasLateCallbacksCannotRetireNewClaimWithLaggingOrNullDisplay() {
        val alias = "https://veaja.cloud.juntadeandalucia.es/redirect?ticketId=synthetic"
        for (shown in listOf(alias, null)) {
            assertStaleSourceCallbacksPreserveClaim(shown, listOf(0, 1, 2, 3), alias)
        }
    }

    @Test
    fun seededRedirectAliasesCannotRetireNewClaim() {
        val random = Random(0xDEC08)
        repeat(12) {
            val alias = "https://veaja.cloud.juntadeandalucia.es/redirect?ticketId=${random.nextLong()}"
            assertStaleSourceCallbacksPreserveClaim(
                if (random.nextBoolean()) alias else null, (0..3).shuffled(random), alias,
            )
        }
    }

    private fun assertStaleSourceCallbacksPreserveClaim(
        shown: String?,
        staleCallbacks: List<Int>,
        redirectAlias: String? = null,
    ) {
        val profile = ProfileId("junta-andalucia-vea-peg")
        val source = veaSourceUrl()
        val target = veaTargetUrl()
        val retired = redirectAlias ?: source
        val epoch = 40L
        var inject = false
        var injected = false
        var challenges = 0
        val events = RecordingBrowserCallbacks()
        val view = RecordingJavascriptWebView(context, result = "\"blank\"", displayedUrl = shown)
        lateinit var live: JuntaWebViewClient
        live = JuntaWebViewClient(
            callbacks = events,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = {
                // In-place grant has already been moved from pending into Dispatch.
                // A stale network callback must not clear that one-shot reservation.
                if (inject && !live.hasPendingClientAuth()) {
                    inject = false
                    injected = true
                    for (event in staleCallbacks) {
                        when (event) {
                            0 -> live.onReceivedError(
                                view, request(retired), TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "timeout"),
                            )
                            1 -> live.onPageFinished(view, retired)
                            2 -> live.onReceivedHttpError(
                                view, request(retired),
                                WebResourceResponse("text/html", "utf-8", 502, "Bad Gateway", emptyMap(), null),
                            )
                            else -> {
                                val response = RecordingSafeBrowsingResponse()
                                live.onSafeBrowsingHit(view, request(retired), 0, response)
                                assertTrue(response.backToSafetyCalled)
                            }
                        }
                    }
                    assertTrue(events.events.isEmpty())
                }
                profile
            },
            currentNavigationEpoch = { epoch },
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            onInPlaceClientAuthChallenge = { _, _, _, _ -> challenges++ },
        )
        assertTrue(live.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch), epoch, FIXTURE_CERTIFICATE_FINGERPRINT))
        live.onPageStarted(view, source, null)
        if (redirectAlias != null) {
            view.displayedUrl = redirectAlias
            live.onPageFinished(view, redirectAlias)
            view.displayedUrl = shown
        }
        live.shouldInterceptRequest(view, request(source))
        assertFalse(live.shouldOverrideUrlLoading(view, request(target)))
        live.onPageStarted(view, target, null)
        assertTrue(live.hasPendingClientAuth())
        events.events.clear()
        inject = true
        val certificate = RecordingClientCertRequest(java.net.URI(target).host)
        live.onReceivedClientCertRequest(view, certificate)
        assertTrue(injected)
        assertEquals(1, challenges)
        assertEquals(0, certificate.ignores)
        settleBlankDocumentProbe()
        assertTrue(view.evaluatedScripts.isEmpty())
        view.displayedUrl = target
        live.onPageCommitVisible(view, target)
        assertEquals(target, events.committedUrl)
        live.onPageFinished(view, target)
        settleBlankDocumentProbe()
        assertEquals(1, events.events.count { it == "error:BLANK_DOCUMENT" })
    }

    @Test
    fun finishBeforeStartAndRetiredPassiveInterceptDoNotPublishStaleErrors() {
        assertFinishAndInterceptOwnership(false, false)
        assertFinishAndInterceptOwnership(true, false)
    }

    @Test
    fun seededFinishAndRetiredInterceptOwnershipAndExplicitRevisit() {
        val random = Random(0xDEC081)
        repeat(16) {
            assertFinishAndInterceptOwnership(random.nextBoolean(), random.nextBoolean())
        }
    }

    private fun assertFinishAndInterceptOwnership(aliasFirst: Boolean, revisit: Boolean) {
        val a = CARNE_JOVEN_INDEX
        val b = CARNE_JOVEN_SOURCE
        val c = "$a?synthetic=alias"
        var epoch = 1L
        val view = RecordingJavascriptWebView(context, displayedUrl = a)
        val callbacks = RecordingBrowserCallbacks()
        val client = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            currentNavigationEpoch = { epoch },
        )
        client.onPageStarted(view, a, null)
        if (aliasFirst) {
            view.displayedUrl = c
            client.onPageFinished(view, c)
            epoch++
            client.onPageStarted(view, b, null)
            client.shouldInterceptRequest(view, request(c))
        } else {
            client.shouldInterceptRequest(view, request(b))
            view.displayedUrl = b
            client.onPageFinished(view, b)
        }
        val retired = if (aliasFirst) c else a
        view.displayedUrl = b
        callbacks.events.clear()
        client.onReceivedError(view, request(retired), TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "timeout"))
        client.onPageFinished(view, retired)
        assertTrue(callbacks.events.isEmpty())
        if (revisit) {
            client.admitExplicitNavigation(view, retired)
            client.onReceivedError(view, request(retired), TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "timeout"))
            assertTrue(callbacks.events.contains("error:NETWORK_ERROR"))
        }
    }

    @Test
    fun interveningMalagaSourceStartPreservesTargetPostErrorWithAndWithoutGrant() {
        for (grant in listOf(false, true)) {
            for (transfer in listOf(false, true)) {
                assertMalagaSuccessorFailure(grant, transfer)
            }
        }
    }

    @Test
    fun seededInterveningSourceStartPreservesLatestAdmittedTargetFailure() {
        val random = Random(0xDEC082)
        repeat(16) {
            assertMalagaSuccessorFailure(random.nextBoolean(), random.nextBoolean())
        }
    }

    private fun assertMalagaSuccessorFailure(grant: Boolean, transfer: Boolean) {
        val profile = ProfileId("diputacion-malaga-instancia-general")
        val a = MALAGA_CLAVE_SERVICE_PROVIDER_URL
        val b = MALAGA_CLAVE_SERVICE_REDIRECT
        val c = MALAGA_CLAVE_CERT_TARGET
        var epoch = 1L
        val view = RecordingJavascriptWebView(context, displayedUrl = a)
        val events = RecordingBrowserCallbacks()
        val callbacks = object : BrowserNavigationCallbacks by events {
            override fun onTopLevelNavigationStarted(url: String) {
                events.onTopLevelNavigationStarted(url)
                if (transfer) epoch++
            }
        }
        val client = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
            currentNavigationEpoch = { epoch },
            clientAuthAuthorizer = if (grant) ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry) else null,
        )
        client.onPageStarted(view, a, null)
        client.shouldInterceptRequest(view, request(b, "POST"))
        client.shouldInterceptRequest(view, request(c, "POST"))
        if (grant) assertTrue(client.hasPendingClientAuth())
        view.displayedUrl = b
        client.onPageStarted(view, b, null)
        events.events.clear()
        client.onReceivedError(view, request(a), TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "timeout"))
        assertTrue(events.events.isEmpty())
        client.onReceivedError(view, request(c, "POST"), TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "timeout"))
        assertTrue(events.events.contains("error:NETWORK_ERROR"))
    }

    @Test
    fun duplicatePageFinishEvaluatesBlankProbeAtMostOnce() {
        val url = "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do"
        val recordingWebView = RecordingJavascriptWebView(context, result = "\"blank\"", displayedUrl = url)
        val dupCallbacks = RecordingBrowserCallbacks()
        val dupClient = JuntaWebViewClient(
            callbacks = dupCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        dupClient.onPageStarted(recordingWebView, url, null)
        dupClient.onPageFinished(recordingWebView, url)
        dupClient.onPageFinished(recordingWebView, url)
        settleBlankDocumentProbe()

        dupClient.onPageFinished(recordingWebView, url)
        settleBlankDocumentProbe()

        assertEquals(1, recordingWebView.evaluatedScripts.count { it.contains("'blank'") })
        assertEquals(1, dupCallbacks.events.count { it == "error:BLANK_DOCUMENT" })
    }

    @Test
    fun inFlightBlankProbeIsInvalidatedWhenDuplicateFinishReschedulesProbe() {
        val url = "https://sedeelectronica.ifef.es/portalCiudadano/sede/buscador.do"
        val recordingWebView = RecordingJavascriptWebView(
            context, result = "\"blank\"", autoDeliverResult = false, displayedUrl = url,
        )
        val callbacksList = mutableListOf<ValueCallback<String>?>()
        val captureView = object : WebView(context) {
            override fun getUrl(): String = url
            override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
                callbacksList += resultCallback
            }
        }
        val dupCallbacks = RecordingBrowserCallbacks()
        val dupClient = JuntaWebViewClient(
            callbacks = dupCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
        )

        dupClient.onPageStarted(captureView, url, null)
        dupClient.onPageFinished(captureView, url)
        settleBlankDocumentProbe()
        assertEquals(1, callbacksList.size)

        // Second finish arrives while first JS evaluation is still in flight.
        dupClient.onPageFinished(captureView, url)
        callbacksList[0]?.onReceiveValue("\"blank\"")
        assertEquals(0, dupCallbacks.events.count { it == "error:BLANK_DOCUMENT" })

        settleBlankDocumentProbe()
        assertEquals(2, callbacksList.size)
        callbacksList[1]?.onReceiveValue("\"blank\"")
        callbacksList[1]?.onReceiveValue("\"blank\"")
        assertEquals(1, dupCallbacks.events.count { it == "error:BLANK_DOCUMENT" })
        assertEquals(0, recordingWebView.evaluatedScripts.size)
    }

    @Test
    fun seededBlankProbePropertyOnlyFiresForCleanCurrentUnfailedNavigations() {
        val random = kotlin.random.Random(202612081)
        val urls = listOf(
            CARNE_JOVEN_INDEX,
            "https://ws235.juntadeandalucia.es/authenticationFacade",
            "https://www.sevilla.org/ovweb/ov-web-certificado/index.xhtml",
        )
        repeat(36) { idx ->
            val targetUrl = urls[random.nextInt(urls.size)]
            val otherUrl = urls[(urls.indexOf(targetUrl) + 1) % urls.size]
            val mode = idx % 6
            val displayed = if (mode == 4) otherUrl else targetUrl
            val recordingWebView = RecordingJavascriptWebView(context, result = "\"blank\"", displayedUrl = displayed)
            val propCallbacks = RecordingBrowserCallbacks()
            val propClient = JuntaWebViewClient(
                callbacks = propCallbacks,
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia")),
            )

            propClient.onPageStarted(recordingWebView, targetUrl, null)
            when (mode) {
                0 -> propClient.onPageFinished(recordingWebView, targetUrl)
                1 -> {
                    propClient.onReceivedError(
                        recordingWebView,
                        request(targetUrl),
                        TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "net::ERR_CONNECTION_TIMED_OUT"),
                    )
                    propClient.onPageFinished(recordingWebView, targetUrl)
                }
                2 -> {
                    propClient.onReceivedHttpError(
                        recordingWebView,
                        request(targetUrl),
                        WebResourceResponse("text/html", "utf-8", 502, "Bad Gateway", emptyMap(), null),
                    )
                    propClient.onPageFinished(recordingWebView, targetUrl)
                }
                3 -> {
                    propClient.onPageFinished(recordingWebView, targetUrl)
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000L))
                    propClient.onReceivedError(
                        recordingWebView,
                        request(targetUrl),
                        TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "net::ERR_CONNECTION_TIMED_OUT"),
                    )
                }
                4 -> propClient.onPageFinished(recordingWebView, targetUrl)
                else -> {
                    propClient.onSafeBrowsingHit(
                        recordingWebView,
                        request(targetUrl),
                        0,
                        RecordingSafeBrowsingResponse(),
                    )
                    propClient.onPageFinished(recordingWebView, targetUrl)
                }
            }
            settleBlankDocumentProbe()

            repeat(random.nextInt(1, 4)) {
                propClient.onPageFinished(recordingWebView, targetUrl)
                settleBlankDocumentProbe()
            }
            val reportedBlank = propCallbacks.events.count { it == "error:BLANK_DOCUMENT" }
            assertEquals(if (mode == 0) 1 else 0, reportedBlank)
        }
    }

    @Test
    fun ofvirtualPageFinishInjectsMenuCompatibilityWithoutTouchingPortalData() {
        val recordingWebView = RecordingJavascriptWebView(context)
        val ofvirtualClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("junta-ofvirtual")),
            currentPageUrl = { OFVIRTUAL_PAGE },
        )

        ofvirtualClient.onPageFinished(recordingWebView, OFVIRTUAL_PAGE)

        val script = recordingWebView.evaluatedScripts.first { it.contains("classList.toggle('show'") }
        assertTrue(script.contains("MenÃº"))
        assertTrue(script.contains("Menú"))
        assertTrue(script.contains("data-toggle=\"collapse\""))
        assertTrue(script.contains("classList.toggle('show'"))
        assertFalse(script.contains("firmaB64"))
        assertFalse(script.contains("certificadoB64"))
        assertFalse(script.contains("document.cookie"))
    }

    @Test
    fun topLevelPageLifecycleUpdatesAddressWithoutLoggingTheUrl() {
        val rawUrl =
            "https://www.juntadeandalucia.es/path?secret-canary=value#fragment"

        client.onPageStarted(webView, rawUrl, null)
        client.onPageFinished(webView, rawUrl)

        assertEquals(
            listOf("start:$rawUrl", "url:$rawUrl", "url:$rawUrl"),
            callbacks.events,
        )
        assertFalse(logger.exportText().contains("secret-canary"))
    }

    @Test
    fun euskadiNavigationDoesNotImplicitlyAuthorizeCertificateUse() {
        listOf("GET", "POST").forEach { method ->
            var capturedAuthorizedTarget: AuthorizedClientAuthTarget? = null
            val euskadiCallbacks = RecordingBrowserCallbacks()
            val euskadiClient = JuntaWebViewClient(
                callbacks = euskadiCallbacks,
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(
                    ProfileId(EuskadiClientAuthPostBridgeAdapter.PROFILE_ID),
                ),
                currentPageUrl = { EuskadiClientAuthPostBridgeAdapter.SOURCE_PAGE },
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
                activeProfileId = { ProfileId(EuskadiClientAuthPostBridgeAdapter.PROFILE_ID) },
                currentNavigationEpoch = { 7L },
                onClientAuthTarget = { authorized, _ -> capturedAuthorizedTarget = authorized },
            )

            val overridden = euskadiClient.shouldOverrideUrlLoading(
                webView,
                request(EuskadiClientAuthPostBridgeAdapter.TARGET_URL, method),
            )

            assertFalse(overridden)
            assertEquals(null, capturedAuthorizedTarget)
            assertEquals(
                emptyList<String>(),
                euskadiCallbacks.events,
            )
        }
    }

    @Test
    fun pattexServerRedirectFromExactSourceRequestProducesOneGrantBeforeAnyPageCommits() {
        var epoch = 4L
        var captured: AuthorizedClientAuthTarget? = null
        val client = pattexClient({ epoch }) { captured = it }

        // Observed on 2026-11-06: externos.jsf answers 302 straight to accesoCertificadoSEDE.jsf, so no
        // source page ever commits and WebView.getUrl() is still null when the redirect is reported.
        client.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        assertTrue(client.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET)))
        assertEquals("/PATTEX/accesoCertificadoSEDE.jsf", captured?.target?.rawPath)
        assertEquals(PATTEX_SOURCE, captured?.source?.toASCIIString())

        captured = null
        epoch = 5L
        val fresh = pattexClient({ epoch }) { captured = it }
        fresh.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        epoch = 6L
        assertFalse(fresh.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET)))
        assertNull("a later navigation makes the source request stale", captured)
    }

    @Test
    fun consentedPortalKeepsOriginalAuthorizedGetAndWaitsForActualCertificateChallenge() {
        val view = TrustedJuntaWebView(context)
        try {
            view.loadUrl(PATTEX_SOURCE)
            val cookieSession = view.thirdPartyCookies
            cookieSession.confirm(checkNotNull(cookieSession.request(1L)), 1L)
            assertTrue(cookieSession.enabled)
            var preflightCalls = 0
            var actualChallenge: ClientCertRequest? = null
            val profile = ProfileId(PATTEX_PROFILE)
            val client = JuntaWebViewClient(
                callbacks = RecordingBrowserCallbacks(),
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(profile),
                currentPageUrl = { null },
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
                activeProfileId = { profile },
                currentNavigationEpoch = { 1L },
                onClientAuthTarget = { _, _ -> preflightCalls++ },
                onInPlaceClientAuthChallenge = { _, request, _, _ -> actualChallenge = request },
            )
            view.webViewClient = client
            client.shouldInterceptRequest(view, request(PATTEX_SOURCE))
            assertFalse(client.shouldOverrideUrlLoading(view, redirectRequest(PATTEX_TARGET)))
            assertEquals(0, preflightCalls)
            assertNull(actualChallenge)
            val challenge = RecordingClientCertRequest(requestHost = Uri.parse(PATTEX_TARGET).host!!)
            view.webViewClient.onReceivedClientCertRequest(view, challenge)
            assertSame(challenge, actualChallenge)
            assertEquals(0, challenge.ignores)
            assertTrue(cookieSession.enabled)
            assertFalse(view.isNativeReleased)
        } finally {
            view.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun pattexRedirectSourceIsOnlyTheExactRedirectingRequest() {
        var captured: AuthorizedClientAuthTarget? = null
        val notRedirect = pattexClient({ 1L }) { captured = it }
        notRedirect.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        notRedirect.shouldOverrideUrlLoading(webView, request(PATTEX_TARGET))
        assertNull("a non-redirect navigation never borrows the request URL", captured)

        val otherSource = pattexClient({ 1L }) { captured = it }
        otherSource.shouldInterceptRequest(webView, request(PATTEX_SOURCE.replace("info=060", "info=061")))
        otherSource.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET))
        assertNull(captured)

        val noRequest = pattexClient({ 1L }) { captured = it }
        noRequest.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET))
        assertNull(captured)

        // A main-frame POST after the source GET is the real redirecting request and does not match the source.
        val postAfterSource = pattexClient({ 1L }) { captured = it }
        postAfterSource.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        postAfterSource.shouldInterceptRequest(webView, request("https://pattex.juntaex.es/PATTEX/otro.jsf", "POST"))
        postAfterSource.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET))
        assertNull(captured)

        // In a chain the redirecting document is the previous hop, not the first request.
        val chained = pattexClient({ 1L }) { captured = it }
        chained.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        chained.shouldOverrideUrlLoading(webView, redirectRequest("https://pattex.juntaex.es/PATTEX/otro.jsf"))
        chained.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET))
        assertNull(captured)
    }

    @Test
    fun postRedirectNeverSuppliesOrPreservesPattexGetRedirectAuthority() {
        assertPattexRedirectMethodGate("POST", false, PATTEX_SOURCE)
        assertPattexRedirectMethodGate("POST", true, PATTEX_SOURCE)
        assertPattexRedirectMethodGate("POST", true, "https://pattex.juntaex.es/PATTEX/otro.jsf")
    }

    @Test
    fun seededNonGetRedirectsCannotBecomePattexGetSources() {
        val random = Random(0xB040602)
        repeat(64) {
            assertPattexRedirectMethodGate(
                nonGetMethods.random(random),
                random.nextBoolean(),
                listOf(PATTEX_SOURCE, "https://pattex.juntaex.es/PATTEX/otro.jsf").random(random),
            )
        }
    }

    private fun assertPattexRedirectMethodGate(method: String, hasGetSource: Boolean, hop: String) {
        val captured = mutableListOf<AuthorizedClientAuthTarget>()
        val client = pattexClient({ 10L }) { captured.add(it) }
        if (hasGetSource) client.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        client.shouldOverrideUrlLoading(webView, redirectRequest(hop, method))
        client.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET))
        assertTrue("A $method redirect cannot supply or preserve GET authority", captured.isEmpty())

        // An actual GET source can still arm a subsequent exact redirect.
        client.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        assertTrue(client.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET)))
        assertEquals(PATTEX_SOURCE, captured.single().source.toASCIIString())
    }

    private fun pattexClient(
        epoch: () -> Long,
        onTarget: (AuthorizedClientAuthTarget) -> Unit,
    ) = JuntaWebViewClient(
        callbacks = RecordingBrowserCallbacks(),
        logger = logger,
        navigationPolicy = JuntaNavigationPolicy(ProfileId(PATTEX_PROFILE)),
        currentPageUrl = { null },
        clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
        activeProfileId = { ProfileId(PATTEX_PROFILE) },
        currentNavigationEpoch = epoch,
        onClientAuthTarget = { authorized, _ -> onTarget(authorized) },
    )

    @Test
    fun carneJovenCertificateGrantRemainsSeparateFromOrdinaryNavigation() {
        var capturedAuthorizedTarget: AuthorizedClientAuthTarget? = null
        val carneJovenCallbacks = RecordingBrowserCallbacks()
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        val carneJovenClient = JuntaWebViewClient(
            callbacks = carneJovenCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("carne-joven-andalucia")),
            currentPageUrl = { "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet" },
            clientAuthAuthorizer = authorizer,
            activeProfileId = { ProfileId("carne-joven-andalucia") },
            currentNavigationEpoch = { 1L },
            onClientAuthTarget = { authorized, _ -> capturedAuthorizedTarget = authorized },
        )

        authorizer.observeTopLevelNavigation(
            activeProfileId = ProfileId("carne-joven-andalucia"),
            currentUrl = "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp",
            targetUrl = "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet",
            currentEpoch = 0L,
            isModernMainFrameRequest = true,
        )
        authorizer.onTopLevelPageStarted(
            "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet",
            1L,
        )

        val ws235Target =
            "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert&appId=IAJ.CARNETJOVEN&ticketId=synthetic-ticket&webSessionId=synthetic-session&comeBackURL=aHR0cHM6Ly93czEwNC5qdW50YWRlYW5kYWx1Y2lhLmVzL2Nhcm5lSm92ZW4vc2VydmxldC9SZXR1cm5BdXRoZW50aWNhdGlvblNlcnZsZXQ%3D"
        val authorizedResult = carneJovenClient.shouldOverrideUrlLoading(webView, request(ws235Target))

        assertTrue(authorizedResult)
        assertEquals("ws235.juntadeandalucia.es", capturedAuthorizedTarget?.target?.host)
        assertTrue(carneJovenCallbacks.events.isEmpty())

        val unauthorizedCallbacks = RecordingBrowserCallbacks()
        val unauthorizedClient = JuntaWebViewClient(
            callbacks = unauthorizedCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("carne-joven-andalucia")),
            currentPageUrl = { "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp" },
            clientAuthAuthorizer = authorizer,
            activeProfileId = { ProfileId("carne-joven-andalucia") },
            currentNavigationEpoch = { 2L },
        )
        val unauthorizedResult = unauthorizedClient.shouldOverrideUrlLoading(webView, request(ws235Target))

        assertFalse(unauthorizedResult)
        assertEquals(emptyList<String>(), unauthorizedCallbacks.events)
    }

    @Test
    fun subframeAndLegacyNavigationDoNotCreateCertificateAuthorization() {
        var capturedAuthorizedTarget: AuthorizedClientAuthTarget? = null
        val carneJovenCallbacks = RecordingBrowserCallbacks()
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        val carneJovenClient = JuntaWebViewClient(
            callbacks = carneJovenCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("carne-joven-andalucia")),
            currentPageUrl = { "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet" },
            clientAuthAuthorizer = authorizer,
            activeProfileId = { ProfileId("carne-joven-andalucia") },
            currentNavigationEpoch = { 1L },
            onClientAuthTarget = { authorized, _ -> capturedAuthorizedTarget = authorized },
        )

        authorizer.observeTopLevelNavigation(
            activeProfileId = ProfileId("carne-joven-andalucia"),
            currentUrl = "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp",
            targetUrl = "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet",
            currentEpoch = 0L,
            isModernMainFrameRequest = true,
        )
        authorizer.onTopLevelPageStarted(
            "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet",
            1L,
        )

        val ws235Target =
            "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert&appId=IAJ.CARNETJOVEN&ticketId=synthetic-ticket&webSessionId=synthetic-session&comeBackURL=aHR0cHM6Ly93czEwNC5qdW50YWRlYW5kYWx1Y2lhLmVzL2Nhcm5lSm92ZW4vc2VydmxldC9SZXR1cm5BdXRoZW50aWNhdGlvblNlcnZsZXQ%3D"

        val subframeResult = carneJovenClient.shouldOverrideUrlLoading(webView, subframeRequest(ws235Target))
        assertFalse(subframeResult)
        assertEquals(null, capturedAuthorizedTarget)
        assertEquals(emptyList<String>(), carneJovenCallbacks.events)

        val legacyCallbacks = RecordingBrowserCallbacks()
        val legacyClient = JuntaWebViewClient(
            callbacks = legacyCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(ProfileId("carne-joven-andalucia")),
            currentPageUrl = { "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp" },
            clientAuthAuthorizer = authorizer,
            activeProfileId = { ProfileId("carne-joven-andalucia") },
            currentNavigationEpoch = { 2L },
        )

        @Suppress("DEPRECATION")
        val legacyResult = legacyClient.shouldOverrideUrlLoading(webView, ws235Target)
        assertFalse(legacyResult)
        assertEquals(emptyList<String>(), legacyCallbacks.events)
    }

    @Test
    fun veaExactGetRedirectStopsBeforeTlsAndRequestsUserConfirmation() {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        val source = veaSourceUrl()
        val target = veaTargetUrl()
        var captured: AuthorizedClientAuthTarget? = null
        val veaCallbacks = RecordingBrowserCallbacks()
        val veaClient = JuntaWebViewClient(
            callbacks = veaCallbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            currentPageUrl = { VEA_AUTH_FACADE },
            clientAuthAuthorizer = authorizer,
            activeProfileId = { profileId },
            currentNavigationEpoch = { 20L },
            onClientAuthTarget = { authorized, _ -> captured = authorized },
        )

        assertFalse(veaClient.shouldOverrideUrlLoading(webView, request(source)))

        // /auth/login is only a server-side redirect hop. The ws235 TLS request is
        // stopped so BrowserScreen can ask the user before any private-key use.
        assertTrue(veaClient.shouldOverrideUrlLoading(webView, request(target)))

        assertEquals(profileId, captured?.profileId)
        assertEquals(target, captured?.target?.toASCIIString())
        assertTrue(veaCallbacks.events.none { it.startsWith("external:") })
    }

    @Test
    fun veaConfirmedTargetCanBeArmedInPlaceAfterUserConfirmation() {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        val source = veaSourceUrl()
        val confirmed = confirmedVeaTarget(40L)
        var epoch = 40L
        var challengeCount = 0
        val inPlaceClient = JuntaWebViewClient(
            callbacks = EpochAdvancingBrowserCallbacks { epoch++ },
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { epoch },
            onInPlaceClientAuthChallenge = { authorized, _, _, fingerprint ->
                assertEquals(FIXTURE_CERTIFICATE_FINGERPRINT, fingerprint)
                assertEquals(confirmed.profileId, authorized.profileId)
                assertEquals(confirmed.source, authorized.source)
                challengeCount++
            },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, epoch, FIXTURE_CERTIFICATE_FINGERPRINT))

        // Chromium may observe the main-frame request before onPageStarted. The
        // exact source start must rebind the preconfirmed state to the new epoch.
        inPlaceClient.shouldInterceptRequest(webView, request(source))
        inPlaceClient.onPageStarted(webView, source, null)
        val refreshedTarget = veaTargetUrl()
            .replace("ticketId=synthetic-ticket", "ticketId=synthetic-ticket-2")
            .replace("webSessionId=synthetic-session", "webSessionId=synthetic-session-2")
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(webView, request(refreshedTarget)))
        inPlaceClient.onPageStarted(webView, refreshedTarget, null)
        val request = RecordingClientCertRequest()
        inPlaceClient.onReceivedClientCertRequest(webView, request)

        assertEquals(42L, epoch)
        assertEquals(1, challengeCount)
        assertEquals(0, request.ignores)
    }

    @Test
    fun carneJovenConfirmedRedirectRefreshesTicketInsideOriginalWebView() {
        val profileId = ProfileId("carne-joven-andalucia")
        val index = "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp"
        val source = "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet"
        val target =
            "https://ws235.juntadeandalucia.es/authenticationFacade" +
                "?action=validateCert&appId=IAJ.CARNETJOVEN" +
                "&ticketId=synthetic-ticket&webSessionId=synthetic-session" +
                "&comeBackURL=aHR0cHM6Ly93czEwNC5qdW50YWRlYW5kYWx1Y2lhLmVzL2Nhcm5lSm92ZW4vc2VydmxldC9SZXR1cm5BdXRoZW50aWNhdGlvblNlcnZsZXQ%3D"
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        authorizer.observeTopLevelNavigation(profileId, index, source, 69L, true)
        authorizer.onTopLevelPageStarted(source, 70L)
        val confirmed = checkNotNull(
            authorizer.observeTopLevelNavigation(profileId, source, target, 70L, true),
        ).refreshedAfterUserConfirmation()
        var epoch = 70L
        var challenge: AuthorizedClientAuthTarget? = null
        val inPlaceClient = JuntaWebViewClient(
            callbacks = EpochAdvancingBrowserCallbacks { epoch++ },
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { epoch },
            onInPlaceClientAuthChallenge = { authorized, _, _, _ -> challenge = authorized },
        )

        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, epoch, FIXTURE_CERTIFICATE_FINGERPRINT))
        inPlaceClient.shouldInterceptRequest(webView, request(source))
        inPlaceClient.onPageStarted(webView, source, null)
        val refreshedTarget = target
            .replace("ticketId=synthetic-ticket", "ticketId=synthetic-ticket-2")
            .replace("webSessionId=synthetic-session", "webSessionId=synthetic-session-2")
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(webView, request(refreshedTarget)))
        inPlaceClient.onPageStarted(webView, refreshedTarget, null)
        val request = RecordingClientCertRequest()
        inPlaceClient.onReceivedClientCertRequest(webView, request)

        assertEquals(refreshedTarget, challenge?.target?.toASCIIString())
        assertEquals(0, request.ignores)
    }

    @Test
    fun carneJovenPreTlsTimeoutRetriesConfirmedFlowWithoutRetainingOldGrant() {
        assertCarneJovenPreTlsTimeout(beforeStart = false, retryHandled = true)
    }

    @Test
    fun carneJovenPreStartTimeoutRetriesDespiteLaggingPreviousDisplay() {
        assertCarneJovenPreTlsTimeout(beforeStart = true, retryHandled = true)
        assertCarneJovenPreTlsTimeout(beforeStart = true, retryHandled = false)
    }

    private fun assertCarneJovenPreTlsTimeout(beforeStart: Boolean, retryHandled: Boolean) {
        val profileId = ProfileId("carne-joven-andalucia")
        val source = CARNE_JOVEN_SOURCE
        val view = RecordingJavascriptWebView(context, displayedUrl = source)
        val confirmed = confirmedCarneJovenTarget(70L)
        val callbacks = RecordingBrowserCallbacks()
        var retryTarget: AuthorizedClientAuthTarget? = null
        var retryCount = 0
        val inPlaceClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 70L },
            onPreconfirmedClientAuthNetworkTimeout = { authorized, _, fingerprint ->
                assertEquals(FIXTURE_CERTIFICATE_FINGERPRINT, fingerprint)
                retryTarget = authorized
                retryCount++
                retryHandled
            },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, 70L, FIXTURE_CERTIFICATE_FINGERPRINT))
        inPlaceClient.shouldInterceptRequest(view, request(source))
        inPlaceClient.onPageStarted(view, source, null)
        val refreshedTarget = carneJovenTargetUrl(
            ticket = "synthetic-ticket-retry",
            session = "synthetic-session-retry",
        )
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(view, request(refreshedTarget)))
        if (!beforeStart) {
            view.displayedUrl = refreshedTarget
            inPlaceClient.onPageStarted(view, refreshedTarget, null)
        }

        inPlaceClient.onReceivedError(
            view,
            request(refreshedTarget),
            TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "synthetic connect timeout"),
        )

        assertEquals(1, retryCount)
        assertEquals(refreshedTarget, retryTarget?.target?.toASCIIString())
        assertEquals(!retryHandled, callbacks.events.contains("error:NETWORK_ERROR"))
        if (retryHandled) assertTrue(logger.exportText().contains("client-auth-pre-tls-timeout-retry"))

        // The failed target was consumed before retry; a late challenge cannot reuse it.
        val lateRequest = RecordingClientCertRequest()
        inPlaceClient.onReceivedClientCertRequest(view, lateRequest)
        assertEquals(1, lateRequest.ignores)
    }

    @Test
    fun nonGetTargetCannotPublishOrConsumePendingGetAuthorizerSource() {
        for (isRedirect in listOf(false, true)) {
            assertGetAuthorizerMethodGate("POST", isRedirect, isVea = true)
            assertGetAuthorizerMethodGate("POST", isRedirect, isVea = false)
        }
    }

    @Test
    fun seededNonGetTargetsLeaveGetAuthorizerSourceAvailable() {
        val random = Random(0xB040601)
        repeat(64) {
            assertGetAuthorizerMethodGate(nonGetMethods.random(random), random.nextBoolean(), random.nextBoolean())
        }
    }

    private fun assertGetAuthorizerMethodGate(method: String, isRedirect: Boolean, isVea: Boolean) {
        val profile = ProfileId(if (isVea) "junta-andalucia-vea-peg" else "carne-joven-andalucia")
        val source = if (isVea) veaSourceUrl() else CARNE_JOVEN_SOURCE
        val target = if (isVea) veaTargetUrl() else carneJovenTargetUrl()
        val currentPage = if (isVea) VEA_AUTH_FACADE else CARNE_JOVEN_INDEX
        val captured = mutableListOf<AuthorizedClientAuthTarget>()
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        val client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            currentPageUrl = { currentPage },
            clientAuthAuthorizer = authorizer,
            activeProfileId = { profile },
            currentNavigationEpoch = { 20L },
            onClientAuthTarget = { authorized, _ -> captured.add(authorized) },
        )
        assertFalse(client.shouldOverrideUrlLoading(webView, request(source)))
        val nonGet = if (isRedirect) redirectRequest(target, method) else request(target, method)
        client.shouldOverrideUrlLoading(webView, nonGet)
        assertTrue("A $method callback must not publish a fresh GET target", captured.isEmpty())
        assertFalse(client.hasPendingClientAuth())

        // No rearming: the exact GET must consume the original pending source.
        assertTrue(client.shouldOverrideUrlLoading(webView, redirectRequest(target)))
        assertEquals(source, captured.single().source.toASCIIString())
        assertEquals(target, captured.single().target.toASCIIString())
        client.shouldOverrideUrlLoading(webView, redirectRequest(target))
        assertEquals(1, captured.size)
    }

    @Test
    fun postToSameTargetCannotConsumeGetPreconfirmationOrRetry() {
        assertGetPreconfirmationMethodGate("POST", "POST", false)
        assertGetPreconfirmationMethodGate("POST", "GET", true)
    }

    @Test
    fun seededNonGetCallbacksCannotConsumeGetPreconfirmationOrRetry() {
        val random = Random(0xB040614)
        val nonGet = listOf("POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "UNKNOWN", "get ")
        repeat(64) {
            val rejectedMethod = nonGet.random(random)
            val retryMethod = (nonGet + listOf("GET", "get")).random(random)
            assertGetPreconfirmationMethodGate(
                rejectedMethod,
                retryMethod,
                retryMethod.equals("GET", ignoreCase = true),
            )
        }
    }

    private fun assertGetPreconfirmationMethodGate(
        rejectedMethod: String,
        timeoutMethod: String,
        expectRetry: Boolean,
    ) {
        val confirmed = confirmedCarneJovenTarget(70L)
        val profile = confirmed.profileId
        val events = RecordingBrowserCallbacks()
        var challenges = 0
        var retries = 0
        val client = JuntaWebViewClient(
            callbacks = events,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
            currentNavigationEpoch = { 70L },
            onInPlaceClientAuthChallenge = { _, _, _, _ -> challenges++ },
            onPreconfirmedClientAuthNetworkTimeout = { _, _, _ -> retries++; true },
        )
        val target = carneJovenTargetUrl()
        assertTrue(client.armConfirmedInPlaceClientAuth(confirmed, 70L, FIXTURE_CERTIFICATE_FINGERPRINT))
        client.shouldInterceptRequest(webView, request(CARNE_JOVEN_SOURCE))
        client.onPageStarted(webView, CARNE_JOVEN_SOURCE, null)

        client.shouldOverrideUrlLoading(webView, request(target, rejectedMethod))
        val premature = RecordingClientCertRequest()
        client.onReceivedClientCertRequest(webView, premature)
        assertEquals("Non-GET must not publish the GET grant: $rejectedMethod", 0, challenges)
        assertEquals(1, premature.ignores)
        assertTrue("GET preconfirmation must remain armed", client.hasPendingClientAuth())

        assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
        client.onPageStarted(webView, target, null)
        client.onReceivedError(
            webView,
            request(target, timeoutMethod),
            TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "synthetic connect timeout"),
        )
        assertEquals("Timeout method $timeoutMethod", if (expectRetry) 1 else 0, retries)
        assertEquals(!expectRetry, events.events.contains("error:NETWORK_ERROR"))
        assertFalse(client.hasPendingClientAuth())
        val late = RecordingClientCertRequest()
        client.onReceivedClientCertRequest(webView, late)
        assertEquals(1, late.ignores)
        assertEquals(0, challenges)
    }

    @Test
    fun confirmedContinuationOnlyResolvesForModernGet() {
        val confirmed = confirmedVeaTarget(70L).copy(target = java.net.URI(veaClusterContinuationUrl()))
        var resolutions = 0
        var challenges = 0
        val client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(confirmed.profileId, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { confirmed.profileId },
            currentNavigationEpoch = { 70L },
            resolveConfirmedClientAuthContinuationUrl = {
                resolutions++
                confirmed.takeIf { target -> it == target.target.toASCIIString() }?.let { it to FIXTURE_CERTIFICATE_FINGERPRINT }
            },
            onInPlaceClientAuthChallenge = { _, _, _, _ -> challenges++ },
        )
        val target = veaClusterContinuationUrl()
        for (method in listOf("POST", "HEAD", "PATCH")) {
            client.shouldOverrideUrlLoading(webView, request(target, method))
            assertFalse(client.hasPendingClientAuth())
        }
        assertEquals(0, resolutions)
        assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
        assertEquals(1, resolutions)
        client.onPageStarted(webView, target, null)
        val cert = RecordingClientCertRequest(requestHost = "ws235-4.juntadeandalucia.es")
        client.onReceivedClientCertRequest(webView, cert)
        assertEquals(1, challenges)
        assertEquals(0, cert.ignores)
    }

    @Test
    fun carneJovenChromiumConnectionTimedOutMappedAsConnectErrorStillRetries() {
        val profileId = ProfileId("carne-joven-andalucia")
        val confirmed = confirmedCarneJovenTarget(70L)
        val callbacks = RecordingBrowserCallbacks()
        var retryCount = 0
        val inPlaceClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 70L },
            onPreconfirmedClientAuthNetworkTimeout = { _, _, _ ->
                retryCount++
                true
            },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, 70L, FIXTURE_CERTIFICATE_FINGERPRINT))
        inPlaceClient.shouldInterceptRequest(webView, request(CARNE_JOVEN_SOURCE))
        inPlaceClient.onPageStarted(webView, CARNE_JOVEN_SOURCE, null)
        val target = carneJovenTargetUrl(
            ticket = "synthetic-ticket-connect-timeout",
            session = "synthetic-session-connect-timeout",
        )
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(webView, request(target)))
        inPlaceClient.onPageStarted(webView, target, null)

        inPlaceClient.onReceivedError(
            webView,
            request(target),
            TestWebResourceError(
                WebViewClient.ERROR_CONNECT,
                "net::ERR_CONNECTION_TIMED_OUT",
            ),
        )

        assertEquals(1, retryCount)
        assertFalse(callbacks.events.contains("error:NETWORK_ERROR"))
    }

    @Test
    fun carneJovenChromiumConnectionRefusedDoesNotRetry() {
        val profileId = ProfileId("carne-joven-andalucia")
        val confirmed = confirmedCarneJovenTarget(70L)
        val callbacks = RecordingBrowserCallbacks()
        var retryCount = 0
        val inPlaceClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 70L },
            onPreconfirmedClientAuthNetworkTimeout = { _, _, _ ->
                retryCount++
                true
            },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, 70L, FIXTURE_CERTIFICATE_FINGERPRINT))
        inPlaceClient.shouldInterceptRequest(webView, request(CARNE_JOVEN_SOURCE))
        inPlaceClient.onPageStarted(webView, CARNE_JOVEN_SOURCE, null)
        val target = carneJovenTargetUrl(
            ticket = "synthetic-ticket-refused",
            session = "synthetic-session-refused",
        )
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(webView, request(target)))
        inPlaceClient.onPageStarted(webView, target, null)

        inPlaceClient.onReceivedError(
            webView,
            request(target),
            TestWebResourceError(
                WebViewClient.ERROR_CONNECT,
                "net::ERR_CONNECTION_REFUSED",
            ),
        )

        assertEquals(0, retryCount)
        assertTrue(callbacks.events.contains("error:NETWORK_ERROR"))
    }

    @Test
    fun carneJovenTimeoutAfterClientCertChallengeNeverAutoRetries() {
        val profileId = ProfileId("carne-joven-andalucia")
        val confirmed = confirmedCarneJovenTarget(70L)
        val callbacks = RecordingBrowserCallbacks()
        var retryCount = 0
        var challengeCount = 0
        val inPlaceClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 70L },
            onPreconfirmedClientAuthNetworkTimeout = { _, _, _ ->
                retryCount++
                true
            },
            onInPlaceClientAuthChallenge = { _, _, _, _ -> challengeCount++ },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, 70L, FIXTURE_CERTIFICATE_FINGERPRINT))
        inPlaceClient.shouldInterceptRequest(webView, request(CARNE_JOVEN_SOURCE))
        inPlaceClient.onPageStarted(webView, CARNE_JOVEN_SOURCE, null)
        val target = carneJovenTargetUrl(
            ticket = "synthetic-ticket-post-cert",
            session = "synthetic-session-post-cert",
        )
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(webView, request(target)))
        inPlaceClient.onPageStarted(webView, target, null)
        inPlaceClient.onReceivedClientCertRequest(webView, RecordingClientCertRequest())
        assertEquals(1, challengeCount)

        inPlaceClient.onReceivedError(
            webView,
            request(target),
            TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "synthetic post-cert timeout"),
        )

        assertEquals(0, retryCount)
        assertTrue(callbacks.events.contains("error:NETWORK_ERROR"))
    }

    @Test
    fun carneJovenNonTimeoutNetworkFailureDoesNotRetryAndClearsPendingGrant() {
        val profileId = ProfileId("carne-joven-andalucia")
        val confirmed = confirmedCarneJovenTarget(70L)
        val callbacks = RecordingBrowserCallbacks()
        var retryCount = 0
        val inPlaceClient = JuntaWebViewClient(
            callbacks = callbacks,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 70L },
            onPreconfirmedClientAuthNetworkTimeout = { _, _, _ ->
                retryCount++
                true
            },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, 70L, FIXTURE_CERTIFICATE_FINGERPRINT))
        inPlaceClient.shouldInterceptRequest(webView, request(CARNE_JOVEN_SOURCE))
        inPlaceClient.onPageStarted(webView, CARNE_JOVEN_SOURCE, null)
        val target = carneJovenTargetUrl(
            ticket = "synthetic-ticket-connect-error",
            session = "synthetic-session-connect-error",
        )
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(webView, request(target)))
        inPlaceClient.onPageStarted(webView, target, null)

        inPlaceClient.onReceivedError(
            webView,
            request(target),
            TestWebResourceError(WebViewClient.ERROR_CONNECT, "synthetic connect failure"),
        )

        assertEquals(0, retryCount)
        assertTrue(callbacks.events.contains("error:NETWORK_ERROR"))
        val lateRequest = RecordingClientCertRequest()
        inPlaceClient.onReceivedClientCertRequest(webView, lateRequest)
        assertEquals(1, lateRequest.ignores)
    }

    @Test
    fun carneJovenRetryControllerIsExactBoundedAndResettable() {
        val authorized = confirmedCarneJovenTarget(70L)
        val controller = CarneJovenPreTlsRetryController(maxRetries = 2)

        assertEquals(java.net.URI(CARNE_JOVEN_SOURCE), controller.nextSource(authorized))
        assertEquals(java.net.URI(CARNE_JOVEN_SOURCE), controller.nextSource(authorized))
        assertNull(controller.nextSource(authorized))

        controller.reset()
        assertEquals(java.net.URI(CARNE_JOVEN_SOURCE), controller.nextSource(authorized))
        controller.reset()
        assertNull(
            controller.nextSource(
                authorized.copy(profileId = ProfileId("junta-andalucia-vea-peg")),
            ),
        )
        assertNull(
            controller.nextSource(
                authorized.copy(
                    target = java.net.URI(
                        "https://ws235.juntadeandalucia.es/not-authenticationFacade",
                    ),
                ),
            ),
        )
    }

    @Test
    fun veaPreconfirmedSourceAlsoRebindsWhenPageStartedPrecedesIntercept() {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        val source = veaSourceUrl()
        val confirmed = confirmedVeaTarget(50L)
        var epoch = 50L
        var challengeCount = 0
        var deliveredGrant: AuthorizedClientAuthTarget? = null
        val inPlaceClient = JuntaWebViewClient(
            callbacks = EpochAdvancingBrowserCallbacks { epoch++ },
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { epoch },
            onInPlaceClientAuthChallenge = { grant, _, _, _ ->
                deliveredGrant = grant
                challengeCount++
            },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, epoch, FIXTURE_CERTIFICATE_FINGERPRINT))

        // WebView callback order is not a security assumption: the reverse order
        // must reach the same exact source/epoch-bound state.
        inPlaceClient.onPageStarted(webView, source, null)
        inPlaceClient.shouldInterceptRequest(webView, request(source))
        val refreshedTarget = veaTargetUrl()
            .replace("ticketId=synthetic-ticket", "ticketId=synthetic-ticket-3")
            .replace("webSessionId=synthetic-session", "webSessionId=synthetic-session-3")
        assertFalse(inPlaceClient.shouldOverrideUrlLoading(webView, request(refreshedTarget)))
        inPlaceClient.onPageStarted(webView, refreshedTarget, null)
        val request = RecordingClientCertRequest()
        inPlaceClient.onReceivedClientCertRequest(webView, request)

        assertEquals(52L, epoch)
        assertEquals(1, challengeCount)
        assertEquals(java.net.URI(refreshedTarget), deliveredGrant?.originalRequestUri)
        assertEquals(0, request.ignores)
    }

    @Test
    fun veaPreconfirmedTargetFailsClosedAfterUnrelatedEpochChange() {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        val source = veaSourceUrl()
        val confirmed = confirmedVeaTarget(60L)
        var epoch = 60L
        var challengeCount = 0
        val inPlaceClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { epoch },
            onInPlaceClientAuthChallenge = { _, _, _, _ -> challengeCount++ },
        )
        assertTrue(inPlaceClient.armConfirmedInPlaceClientAuth(confirmed, epoch, FIXTURE_CERTIFICATE_FINGERPRINT))
        inPlaceClient.shouldInterceptRequest(webView, request(source))

        epoch++ // An unrelated navigation invalidates the preconfirmed source epoch.
        inPlaceClient.shouldOverrideUrlLoading(webView, request(veaTargetUrl()))
        val request = RecordingClientCertRequest()
        inPlaceClient.onReceivedClientCertRequest(webView, request)

        assertEquals(0, challengeCount)
        assertEquals(1, request.ignores)
    }

    @Test
    fun staleSameUrlPendingGrantCannotBeReboundAfterEpochAdvance() {
        var epoch = 60L
        var challenges = 0
        val client = veaEpochClient({ epoch }, { epoch++ }) { challenges++ }
        assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch), epoch, FIXTURE_CERTIFICATE_FINGERPRINT))
        client.shouldInterceptRequest(webView, request(veaSourceUrl()))
        assertFalse(client.shouldOverrideUrlLoading(webView, request(veaTargetUrl())))
        assertTrue(client.hasPendingClientAuth())

        epoch++
        client.onPageStarted(webView, veaTargetUrl(), null)
        val challenge = RecordingClientCertRequest()
        client.onReceivedClientCertRequest(webView, challenge)

        assertEquals(0, challenges)
        assertEquals(1, challenge.ignores)
        assertFalse(client.hasPendingClientAuth())
    }

    @Test
    fun unrelatedPageStartRevokesPreconfirmationEvenWithoutEpochAdvance() {
        var challenges = 0
        val client = veaEpochClient({ 60L }, {}) { challenges++ }
        val confirmed = confirmedVeaTarget(60L)
        assertTrue(client.armConfirmedInPlaceClientAuth(confirmed, 60L, FIXTURE_CERTIFICATE_FINGERPRINT))
        client.shouldInterceptRequest(webView, request(veaSourceUrl()))
        client.onPageStarted(webView, VEA_AUTH_FACADE, null)
        assertFalse(client.hasPendingClientAuth())

        client.onPageStarted(webView, veaSourceUrl(), null)
        client.shouldInterceptRequest(webView, request(veaSourceUrl()))
        client.shouldOverrideUrlLoading(webView, request(veaTargetUrl()))
        val challenge = RecordingClientCertRequest()
        client.onReceivedClientCertRequest(webView, challenge)
        assertEquals(0, challenges)
        assertEquals(1, challenge.ignores)
        assertFalse(client.armConfirmedInPlaceClientAuth(confirmed, 59L, FIXTURE_CERTIFICATE_FINGERPRINT))
    }

    @Test
    fun explicitClearDuringTargetCallbackCannotConsumePreconfirmation() {
        var challenges = 0
        val client = veaEpochClient({ 60L }, {}) { challenges++ }
        assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(60L), 60L, FIXTURE_CERTIFICATE_FINGERPRINT))
        client.shouldInterceptRequest(webView, request(veaSourceUrl()))
        client.shouldOverrideUrlLoading(
            webView,
            interleavedRequest(veaTargetUrl(), "GET") { client.clearPendingClientAuth() },
        )
        val challenge = RecordingClientCertRequest()
        client.onReceivedClientCertRequest(webView, challenge)
        assertEquals(0, challenges)
        assertEquals(1, challenge.ignores)
        assertFalse(client.hasPendingClientAuth())
    }

    @Test
    fun latePostObservationCannotStampNewEpochOrReplaceNewerGrant() {
        val profile = ProfileId("diputacion-malaga-instancia-general")
        var epoch = 205L
        var challenges = 0
        val client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
            currentNavigationEpoch = { epoch },
            onInPlaceClientAuthChallenge = { _, _, _, _ -> challenges++ },
        )
        client.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
        client.shouldInterceptRequest(
            webView,
            interleavedRequest(MALAGA_CLAVE_CERT_TARGET, "POST") { epoch++ },
        )
        assertFalse(client.hasPendingClientAuth())
        client.shouldInterceptRequest(
            webView,
            interleavedRequest(MALAGA_CLAVE_CERT_TARGET, "POST") {
                epoch++
                client.clearPendingClientAuth()
                client.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
                client.shouldInterceptRequest(webView, request(MALAGA_CLAVE_CERT_TARGET, "POST"))
            },
        )
        assertTrue(client.hasPendingClientAuth())
        client.onReceivedClientCertRequest(webView, RecordingClientCertRequest("pasarela-ident.clave.gob.es"))
        assertEquals(1, challenges)
        val replay = RecordingClientCertRequest("pasarela-ident.clave.gob.es")
        client.onReceivedClientCertRequest(webView, replay)
        assertEquals(1, challenges)
        assertEquals(1, replay.ignores)
    }

    @Test
    fun exactPostConsumptionAndPublicationCannotBeSplitBySameEpochDuplicate() {
        for (malaga in listOf(false, true)) {
            for (overrideFirst in listOf(false, true)) {
                assertAtomicExactPost(malaga, overrideFirst, 1)
            }
        }
    }

    @Test
    fun seededExactPostOverlapPublishesExactlyOneGrant() {
        val random = Random(0xB040642)
        repeat(24) {
            assertAtomicExactPost(random.nextBoolean(), random.nextBoolean(), random.nextInt(1, 5))
        }
    }

    private fun assertAtomicExactPost(malaga: Boolean, overrideFirst: Boolean, duplicates: Int) {
        val profile = ProfileId(
            if (malaga) "diputacion-malaga-instancia-general" else "diputacion-tarragona-sede",
        )
        val source = if (malaga) MALAGA_CLAVE_SERVICE_REDIRECT else TARRAGONA_VALID_SOURCE
        val target = if (malaga) MALAGA_CLAVE_CERT_TARGET else "https://cert.valid.aoc.cat/o/oauth2/cert"
        val consuming = CountDownLatch(1)
        val duplicateReady = CountDownLatch(1)
        val probe = AtomicBoolean(false)
        val firstClock = AtomicBoolean(true)
        val pool = Executors.newSingleThreadExecutor()
        var challenges = 0
        lateinit var client: JuntaWebViewClient
        val epoch: () -> Long = {
            // Every epoch-monitor entry after the authorizer's first clock read
            // must see the pending grant. This detects even a split that happens
            // to reacquire the monitor before the duplicate thread.
            if (probe.get()) assertTrue("Consumed exact POST must already be published", client.hasPendingClientAuth())
            205L
        }
        try {
            client = JuntaWebViewClient(
                callbacks = RecordingBrowserCallbacks(),
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(profile),
                currentPageUrl = { source },
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry) {
                    if (firstClock.compareAndSet(true, false)) {
                        assertTrue(Thread.holdsLock(epoch))
                        consuming.countDown()
                        assertTrue(duplicateReady.await(5, TimeUnit.SECONDS))
                        probe.set(true)
                    }
                    MonotonicSecurityTime.nowNanos()
                },
                activeProfileId = { profile },
                currentNavigationEpoch = epoch,
                onInPlaceClientAuthChallenge = { _, _, _, _ -> challenges++ },
            )
            client.onPageStarted(webView, source, null)
            val duplicate = pool.submit {
                assertTrue(consuming.await(5, TimeUnit.SECONDS))
                duplicateReady.countDown()
                repeat(duplicates) {
                    client.shouldInterceptRequest(webView, request(target, "POST"))
                }
            }
            if (overrideFirst) {
                assertFalse(client.shouldOverrideUrlLoading(webView, request(target, "POST")))
            } else {
                client.shouldInterceptRequest(webView, request(target, "POST"))
            }
            duplicate.get(5, TimeUnit.SECONDS)
            assertTrue(client.hasPendingClientAuth())
            probe.set(false)
            client.onReceivedClientCertRequest(webView, RecordingClientCertRequest(java.net.URI(target).host))
            client.onReceivedClientCertRequest(webView, RecordingClientCertRequest(java.net.URI(target).host))
            assertEquals(1, challenges)
        } finally {
            probe.set(false)
            duplicateReady.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun subframeLegacyAndInactiveCallbacksCannotEvictExactPostObservation() {
        assertNonOwnerCallbacksPreservePost(
            "diputacion-malaga-instancia-general",
            MALAGA_CLAVE_SERVICE_REDIRECT,
            MALAGA_CLAVE_CERT_TARGET,
            listOf(0, 1, 2, 3),
        )
        assertNonOwnerCallbacksPreservePost(
            "diputacion-tarragona-sede",
            TARRAGONA_VALID_SOURCE,
            "https://cert.valid.aoc.cat/o/oauth2/cert",
            listOf(0, 1, 2, 3),
        )
    }

    @Test
    fun seededNonOwnerCallbackInterleavingsPreserveExactPostGrant() {
        val random = Random(0xB040612)
        repeat(48) {
            val malaga = random.nextBoolean()
            assertNonOwnerCallbacksPreservePost(
                if (malaga) "diputacion-malaga-instancia-general" else "diputacion-tarragona-sede",
                if (malaga) MALAGA_CLAVE_SERVICE_REDIRECT else TARRAGONA_VALID_SOURCE,
                if (malaga) MALAGA_CLAVE_CERT_TARGET else "https://cert.valid.aoc.cat/o/oauth2/cert",
                List(random.nextInt(1, 10)) { random.nextInt(4) },
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun assertNonOwnerCallbacksPreservePost(
        profileName: String,
        source: String,
        target: String,
        interleavings: List<Int>,
    ) {
        val profile = ProfileId(profileName)
        var active = true
        var challenges = 0
        val client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile),
            currentPageUrl = { source },
            isActiveWebView = { active },
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
            currentNavigationEpoch = { 205L },
            onInPlaceClientAuthChallenge = { authorized, _, epoch, _ ->
                assertEquals(target, authorized.target.toASCIIString())
                assertEquals(205L, epoch)
                challenges++
            },
        )
        client.onPageStarted(webView, source, null)
        client.shouldInterceptRequest(webView, interleavedRequest(target, "POST") {
            for (event in interleavings) {
                when (event) {
                    0 -> client.shouldOverrideUrlLoading(webView, subframeRequest(source))
                    1 -> client.shouldOverrideUrlLoading(webView, source)
                    2 -> {
                        active = false
                        assertTrue(client.shouldOverrideUrlLoading(webView, request(source)))
                        assertTrue(client.shouldOverrideUrlLoading(webView, source))
                        active = true
                    }
                    else -> client.shouldInterceptRequest(webView, subframeRequest(source))
                }
            }
        })
        val cert = RecordingClientCertRequest(java.net.URI(target).host)
        client.onReceivedClientCertRequest(webView, cert)
        assertEquals(1, challenges)
        assertEquals(0, cert.ignores)
    }

    @Test
    fun pattexNonGetNativeRedirectRevokesSourceBeforeEarlyReturn() {
        val captured = mutableListOf<AuthorizedClientAuthTarget>()
        val client = pattexClient({ 10L }) { captured.add(it) }
        client.requireUnifiedNativeAdmission = true
        client.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        assertTrue(client.shouldOverrideUrlLoading(webView, redirectRequest(universalAfirmaTargets().first(), "POST")))
        assertNull(lastRedirectSource(client))
        client.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET))
        assertTrue(captured.isEmpty())
        client.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
        assertTrue(client.shouldOverrideUrlLoading(webView, redirectRequest(PATTEX_TARGET)))
        assertEquals(PATTEX_SOURCE, captured.single().source.toASCIIString())
    }

    @Test
    fun blockedAndUpgradedGetRedirectsAreNotRecordedAsSources() {
        val random = Random(0xB040622)
        val rejected = listOf("javascript:alert(1)", PATTEX_SOURCE.replace("https://", "http://"))
        repeat(24) {
            val client = pattexClient({ 10L }) { error("Rejected redirect must not authorize") }
            client.shouldInterceptRequest(webView, request(PATTEX_SOURCE))
            assertTrue(client.shouldOverrideUrlLoading(webView, redirectRequest(rejected.random(random))))
            assertNull(lastRedirectSource(client))
        }
        // The public browser policy actually upgrades this HTTP hop, rather
        // than merely rejecting it as an insecure profile-specific URL.
        val upgrading = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(null),
        )
        upgrading.shouldInterceptRequest(webView, request("https://example.org/source"))
        assertTrue(upgrading.shouldOverrideUrlLoading(webView, redirectRequest("http://example.org/help")))
        assertEquals("https://example.org/help", shadowOf(webView).lastLoadedUrl)
        assertNull(lastRedirectSource(upgrading))
        val allowed = pattexClient({ 10L }) { error("No client-auth target expected") }
        val hop = "https://pattex.juntaex.es/PATTEX/otro.jsf"
        assertFalse(allowed.shouldOverrideUrlLoading(webView, redirectRequest(hop)))
        assertTrue(lastRedirectSource(allowed) != null)
    }

    private fun lastRedirectSource(client: JuntaWebViewClient): Any? {
        val field = JuntaWebViewClient::class.java.getDeclaredField("lastMainFrameRequest")
        field.isAccessible = true
        return (field.get(client) as AtomicReference<*>).get()
    }

    @Test
    fun postToPublishedGetTargetRevokesBeforePageStartAndTlsChallenge() {
        assertPublishedGetRevocation("POST", false)
        assertPublishedGetRevocation("POST", true)
    }

    @Test
    fun seededNonGetMethodsRevokePublishedGetWithoutConsumingUnarmedSource() {
        val random = Random(0xB040633)
        repeat(48) {
            assertPublishedGetRevocation(nonGetMethods.random(random), random.nextBoolean())
        }
    }

    private fun assertPublishedGetRevocation(method: String, intercept: Boolean) {
        var epoch = 70L
        var challenges = 0
        val client = veaEpochClient({ epoch }, { epoch++ }) { challenges++ }
        val source = veaSourceUrl()
        val target = veaTargetUrl()
        assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch), epoch, FIXTURE_CERTIFICATE_FINGERPRINT))
        client.shouldInterceptRequest(webView, request(source))
        client.onPageStarted(webView, source, null)
        assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
        assertTrue(client.hasPendingClientAuth())
        if (intercept) client.shouldInterceptRequest(webView, request(target, method))
        else client.shouldOverrideUrlLoading(webView, request(target, method))
        assertFalse(client.hasPendingClientAuth())
        client.onPageStarted(webView, target, null)
        val cert = RecordingClientCertRequest()
        client.onReceivedClientCertRequest(webView, cert)
        assertEquals(0, challenges)
        assertEquals(1, cert.ignores)
    }

    @Test
    fun postDuringTargetPageStartRevokesSelectedGetRatherThanRebindingIt() {
        for (intercept in listOf(false, true)) {
            var epoch = 70L
            var inject = false
            var challenges = 0
            lateinit var client: JuntaWebViewClient
            client = veaEpochClient({ epoch }, {
                epoch++
                if (inject) {
                    val post = request(veaTargetUrl(), "POST")
                    if (intercept) client.shouldInterceptRequest(webView, post)
                    else client.shouldOverrideUrlLoading(webView, post)
                }
            }) { challenges++ }
            assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch), epoch, FIXTURE_CERTIFICATE_FINGERPRINT))
            client.shouldInterceptRequest(webView, request(veaSourceUrl()))
            client.onPageStarted(webView, veaSourceUrl(), null)
            assertFalse(client.shouldOverrideUrlLoading(webView, request(veaTargetUrl())))
            inject = true
            client.onPageStarted(webView, veaTargetUrl(), null)
            assertFalse(client.hasPendingClientAuth())
            val cert = RecordingClientCertRequest()
            client.onReceivedClientCertRequest(webView, cert)
            assertEquals(0, challenges)
            assertEquals(1, cert.ignores)
        }
    }

    @Test
    fun suspendedNonGetRevokesSelectedGetAcrossPageStartAndFinish() {
        for (intercept in listOf(false, true)) {
            for (duringFinish in listOf(false, true)) {
                assertSuspendedGetRevocation("POST", intercept, duringFinish, 1, true)
            }
        }
    }

    @Test
    fun seededSuspendedNonGetRevocationIsBoundToSelectedGrant() {
        val random = Random(0xB040643)
        repeat(32) {
            val transfers = random.nextInt(1, 3)
            val exact = random.nextBoolean()
            assertSuspendedGetRevocation(
                nonGetMethods.random(random), random.nextBoolean(), random.nextBoolean(), transfers, exact,
            )
        }
    }

    private fun assertSuspendedGetRevocation(
        method: String,
        intercept: Boolean,
        duringFinish: Boolean,
        transfers: Int,
        exact: Boolean,
    ) {
        val epoch = DedicatedOwnerEpoch()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        var challenges = 0
        var inject = false
        var worker: java.util.concurrent.Future<*>? = null
        lateinit var client: JuntaWebViewClient
        val target = veaTargetUrl()
        fun startRequest() {
            worker = pool.submit {
                val post = interleavedRequest(if (exact) target else "$target&other=1", method) {
                    assertFalse(Thread.holdsLock(epoch))
                    entered.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                }
                if (intercept) client.shouldInterceptRequest(webView, post)
                else client.shouldOverrideUrlLoading(webView, post)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
        }
        try {
            client = veaEpochClient(epoch, {
                epoch.advance { }
                if (inject) {
                    inject = false
                    startRequest()
                }
            }) { challenges++ }
            assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch()), epoch(), FIXTURE_CERTIFICATE_FINGERPRINT))
            client.shouldInterceptRequest(webView, request(veaSourceUrl()))
            client.onPageStarted(webView, veaSourceUrl(), null)
            assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
            assertTrue(client.hasPendingClientAuth())
            if (duringFinish) inject = true else startRequest()
            repeat(transfers) { client.onPageStarted(webView, target, null) }
            release.countDown()
            checkNotNull(worker).get(5, TimeUnit.SECONDS)
            val revoked = exact && transfers == 1
            assertEquals(!revoked, client.hasPendingClientAuth())
            client.onReceivedClientCertRequest(webView, RecordingClientCertRequest())
            assertEquals(if (revoked) 0 else 1, challenges)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun pageStartRejectsLatePostPublicationButRebindsPreviouslySelectedExactPost() {
        val profile = ProfileId("diputacion-malaga-instancia-general")
        var epoch = 205L
        var inject = true
        var challenges = 0
        lateinit var client: JuntaWebViewClient
        client = JuntaWebViewClient(
            callbacks = EpochAdvancingBrowserCallbacks {
                epoch++
                if (inject) {
                    client.shouldInterceptRequest(webView, request(MALAGA_CLAVE_CERT_TARGET, "POST"))
                    assertFalse(client.hasPendingClientAuth())
                }
            },
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
            currentNavigationEpoch = { epoch },
            onInPlaceClientAuthChallenge = { _, _, grantedEpoch, _ ->
                assertEquals(epoch, grantedEpoch)
                challenges++
            },
        )
        client.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
        assertFalse(client.hasPendingClientAuth())
        inject = false
        client.shouldInterceptRequest(webView, request(MALAGA_CLAVE_CERT_TARGET, "POST"))
        assertTrue(client.hasPendingClientAuth())
        client.onPageStarted(webView, MALAGA_CLAVE_CERT_TARGET, null)
        client.onReceivedClientCertRequest(webView, RecordingClientCertRequest("pasarela-ident.clave.gob.es"))
        assertEquals(1, challenges)
    }

    @Test
    fun ordinaryAndNativeMainFrameAdmissionSurviveBothBenignRevisionWindows() {
        for (target in benignAdmissionTargets()) {
            for (window in 1..2) assertBenignAdmission(target, window, 1, false)
            assertBenignAdmission(target, 2, 1, true)
        }
    }

    @Test
    fun seededOrdinaryAndNativeAdmissionIgnoresBenignRevisionButNotEpoch() {
        val random = Random(0xB040651)
        repeat(48) {
            assertBenignAdmission(
                benignAdmissionTargets().random(random), random.nextInt(1, 3),
                random.nextInt(1, 6), random.nextInt(4) == 0,
            )
        }
    }

    private fun benignAdmissionTargets() = listOf(
        "https://portal.synthetic.example/help",
        "afirma://save?dat=c3ludGhldGlj&filename=synthetic.txt",
        universalAfirmaTargets().first(),
    )

    private fun assertBenignAdmission(target: String, window: Int, duplicates: Int, retire: Boolean) {
        val epoch = DedicatedOwnerEpoch()
        var nativeCalls = 0
        var injected = false
        var armed = true
        lateinit var client: JuntaWebViewClient
        fun interleave() {
            if (!armed) return
            armed = false
            injected = true
            assertFalse(Thread.holdsLock(epoch))
            repeat(duplicates) {
                client.shouldInterceptRequest(webView, request("https://portal.synthetic.example/form"))
            }
            if (retire) epoch.advance { }
        }
        client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(null),
            currentPageUrl = { "https://portal.synthetic.example/form" },
            currentNavigationEpoch = epoch,
            isActiveWebView = { if (window == 1) interleave(); true },
            onNativeAfirmaInvocation = { owner, raw, _ ->
                assertFalse(Thread.holdsLock(epoch))
                assertSame(webView, owner)
                assertEquals(target, raw)
                nativeCalls++
                true
            },
        ).also { it.requireUnifiedNativeAdmission = true }
        val navigation = if (window == 2) interleavedRequest(target, "GET", ::interleave) else request(target)
        val native = target.startsWith("afirma:")
        assertEquals(retire || native, client.shouldOverrideUrlLoading(webView, navigation))
        assertTrue(injected)
        assertEquals(if (native && !retire) 1 else 0, nativeCalls)
    }

    @Test
    fun exactTlsClaimSurvivesBothPreClaimBenignRevisionWindows() {
        for (window in 1..2) {
            for (get in listOf(true, false)) assertPreClaimInterleaving(get, window, 2, 0)
            for (retirement in 1..4) assertPreClaimInterleaving(true, window, 1, retirement)
        }
    }

    @Test
    fun staleGrantAtFreshChallengeEntryIsRetiredWithoutSuppressingIndependentConsent() {
        val epoch = DedicatedOwnerEpoch()
        val profile = ProfileId("diputacion-malaga-instancia-general")
        var inPlaceCalls = 0
        var interactiveCalls = 0
        val client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            currentNavigationEpoch = epoch,
            activeProfileId = { profile },
            onInPlaceClientAuthChallenge = { _, _, _, _ -> inPlaceCalls++ },
            onInteractiveClientAuthChallenge = { _, _ ->
                assertFalse(Thread.holdsLock(epoch))
                interactiveCalls++
            },
        )
        client.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
        client.shouldInterceptRequest(webView, request(MALAGA_CLAVE_CERT_TARGET, "POST"))
        assertTrue(client.hasPendingClientAuth())
        epoch.advance { }
        client.onReceivedClientCertRequest(webView, RecordingClientCertRequest("pasarela-ident.clave.gob.es"))
        assertFalse(client.hasPendingClientAuth())
        assertEquals(0, inPlaceCalls)
        assertEquals(1, interactiveCalls)
        assertTrue(logger.exportText().contains("stage=client-auth-fallback-epoch"))
    }

    @Test
    fun seededTlsClaimIgnoresBenignRevisionButNotExactGrantRetirement() {
        val random = Random(0xB040652)
        repeat(48) {
            val get = random.nextBoolean()
            val retirement = random.nextInt(5)
            assertPreClaimInterleaving(
                get, random.nextInt(1, 3), random.nextInt(1, 6),
                if (!get && retirement == 2) 0 else retirement,
            )
        }
    }

    private fun assertPreClaimInterleaving(get: Boolean, window: Int, duplicates: Int, retirement: Int) {
        val epoch = DedicatedOwnerEpoch()
        val profile = ProfileId(if (get) "junta-andalucia-vea-peg" else "diputacion-malaga-instancia-general")
        val source = if (get) veaSourceUrl() else MALAGA_CLAVE_SERVICE_REDIRECT
        val target = if (get) veaTargetUrl() else MALAGA_CLAVE_CERT_TARGET
        var armed = false
        var ownerChecks = 0
        var injected = false
        var active = true
        var challenges = 0
        lateinit var client: JuntaWebViewClient
        client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            currentNavigationEpoch = epoch,
            activeProfileId = { profile },
            isActiveWebView = {
                if (armed && ++ownerChecks == window) {
                    armed = false
                    injected = true
                    assertFalse(Thread.holdsLock(epoch))
                    assertTrue("Injection must precede consumption", client.hasPendingClientAuth())
                    repeat(duplicates) { client.shouldInterceptRequest(webView, request(source)) }
                    when (retirement) {
                        1 -> epoch.advance { }
                        2 -> client.shouldInterceptRequest(webView, request(target, "POST"))
                        3 -> client.clearPendingClientAuth()
                        4 -> active = false
                    }
                }
                active
            },
            onInPlaceClientAuthChallenge = { grant, _, expectedEpoch, fingerprint ->
                assertFalse(Thread.holdsLock(epoch))
                assertEquals(target, grant.target.toASCIIString())
                assertEquals(0L, expectedEpoch)
                assertEquals(if (get) FIXTURE_CERTIFICATE_FINGERPRINT else null, fingerprint)
                challenges++
            },
        )
        if (get) {
            assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch()), epoch(), FIXTURE_CERTIFICATE_FINGERPRINT))
            client.shouldInterceptRequest(webView, request(source))
            assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
        } else {
            client.onPageStarted(webView, source, null)
            client.shouldInterceptRequest(webView, request(target, "POST"))
        }
        assertTrue(client.hasPendingClientAuth())
        armed = true
        val cert = RecordingClientCertRequest(java.net.URI(target).host)
        client.onReceivedClientCertRequest(webView, cert)
        assertTrue("Pre-claim interleaving must execute", injected)
        assertEquals(if (retirement == 0) 1 else 0, challenges)
        assertEquals(if (retirement == 0) 0 else 1, cert.ignores)
        if (retirement == 0) assertFalse(client.hasPendingClientAuth())
    }

    @Test
    fun claimedExactPostSurvivesDuplicatePostAndOrdinaryInterceptBeforeDelivery() {
        assertClaimedDelivery(false, listOf(0, 1), 0)
    }

    @Test
    fun claimedPreconfirmedGetSurvivesDuplicatesButNotMatchingRevocation() {
        assertClaimedDelivery(true, listOf(0, 1), 0)
        assertClaimedDelivery(true, listOf(0, 1), 1)
    }

    @Test
    fun claimedConfirmedContinuationSurvivesIdenticalOverrideWithoutRepublishing() {
        val epoch = DedicatedOwnerEpoch()
        val profile = ProfileId("junta-andalucia-vea-peg")
        val target = veaClusterContinuationUrl()
        val authorized = confirmedVeaTarget(epoch()).copy(target = java.net.URI(target))
        var inject = false
        var injected = false
        var challenges = 0
        lateinit var client: JuntaWebViewClient
        client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            currentNavigationEpoch = epoch,
            resolveConfirmedClientAuthContinuationUrl = { authorized.takeIf { grant -> grant.target.toString() == it }?.let { it to FIXTURE_CERTIFICATE_FINGERPRINT } },
            activeProfileId = {
                if (inject && !client.hasPendingClientAuth()) {
                    inject = false
                    injected = true
                    assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
                    assertFalse(client.hasPendingClientAuth())
                }
                profile
            },
            onInPlaceClientAuthChallenge = { grant, _, _, fingerprint ->
                assertEquals(authorized, grant)
                assertEquals(FIXTURE_CERTIFICATE_FINGERPRINT, fingerprint)
                challenges++
            },
        )
        assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
        assertTrue(client.hasPendingClientAuth())
        inject = true
        client.onReceivedClientCertRequest(webView, RecordingClientCertRequest(java.net.URI(target).host))
        assertTrue(injected)
        assertEquals(1, challenges)
        assertFalse(client.hasPendingClientAuth())
    }

    @Test
    fun mainFrameFailureRetiresClaimedAndConfirmationReservations() {
        assertClaimedDelivery(false, listOf(0), 7)
        assertClaimedDelivery(true, listOf(0), 7)
        assertConfirmationDelivery(PATTEX_PROFILE, listOf(0), 7)
    }

    @Test
    fun seededClaimedDeliverySurvivesBenignObservationsButNotRetirement() {
        val random = Random(0xB040646)
        repeat(64) {
            val get = random.nextBoolean()
            val retirement = random.nextInt(8)
            assertClaimedDelivery(
                get, List(random.nextInt(1, 8)) { random.nextInt(2) },
                if (!get && retirement == 1) 0 else retirement,
            )
        }
    }

    @Test
    fun preStartTargetFailureRetiresClaimWithPreviousPageStillDisplayed() {
        assertClaimedDelivery(false, listOf(0), 7, laggingDisplay = true)
        assertClaimedDelivery(true, listOf(0), 7, laggingDisplay = true)
        assertClaimedDelivery(true, listOf(0), 7, laggingDisplay = true, advanceBeforeAdmission = true)
    }

    @Test
    fun preStartHttpAndSafeBrowsingFailuresRetireClaimWithLaggingDisplay() {
        for (error in listOf(BrowserErrorCode.HTTP_ERROR, BrowserErrorCode.SAFE_BROWSING)) {
            assertClaimedDelivery(true, listOf(0), 7, laggingDisplay = true, failureCode = error)
        }
    }

    @Test
    fun previouslyRetiredUrlCanBeReadmittedAndFailBeforePageStart() {
        val profile = ProfileId("carne-joven-andalucia")
        val events = RecordingBrowserCallbacks()
        val a = CARNE_JOVEN_SOURCE
        val b = carneJovenTargetUrl()
        val view = RecordingJavascriptWebView(context, displayedUrl = b)
        val live = JuntaWebViewClient(
            callbacks = events,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
        )
        live.onPageStarted(view, a, null)
        live.onPageStarted(view, b, null)
        events.events.clear()
        live.shouldInterceptRequest(view, request(a))
        live.onReceivedError(view, request(a), TestWebResourceError(WebViewClient.ERROR_CONNECT, "failure"))
        assertFalse(events.events.contains("error:NETWORK_ERROR"))

        live.admitExplicitNavigation(view, a)
        live.onReceivedError(view, request(a), TestWebResourceError(WebViewClient.ERROR_CONNECT, "failure"))
        assertTrue(events.events.contains("error:NETWORK_ERROR"))
    }

    @Test
    fun admittedProvisionalTargetFailsAcrossExplicitEpochAdvanceBeforePageStart() {
        val profile = ProfileId("carne-joven-andalucia")
        val epoch = DedicatedOwnerEpoch()
        val events = RecordingBrowserCallbacks()
        val source = CARNE_JOVEN_SOURCE
        val target = carneJovenTargetUrl()
        val view = RecordingJavascriptWebView(context, displayedUrl = source)
        val live = JuntaWebViewClient(
            callbacks = events,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            currentNavigationEpoch = epoch,
            activeProfileId = { profile },
        )
        live.onPageStarted(view, source, null)
        epoch.advance { }
        live.shouldInterceptRequest(view, request(target))
        live.onReceivedError(view, request(target), TestWebResourceError(WebViewClient.ERROR_CONNECT, "failure"))
        assertTrue(events.events.contains("error:NETWORK_ERROR"))
    }

    private fun assertClaimedDelivery(
        get: Boolean,
        observations: List<Int>,
        retirement: Int,
        laggingDisplay: Boolean = false,
        advanceBeforeAdmission: Boolean = false,
        failureCode: BrowserErrorCode = BrowserErrorCode.NETWORK_ERROR,
    ) {
        val epoch = DedicatedOwnerEpoch()
        val profile = ProfileId(if (get) "junta-andalucia-vea-peg" else "diputacion-malaga-instancia-general")
        val source = if (get) veaSourceUrl() else MALAGA_CLAVE_SERVICE_REDIRECT
        val target = if (get) veaTargetUrl() else MALAGA_CLAVE_CERT_TARGET
        val method = if (get) "GET" else "POST"
        val events = RecordingBrowserCallbacks()
        val view = if (laggingDisplay) RecordingJavascriptWebView(context, displayedUrl = source) else webView
        var inject = false
        var active = true
        var challenges = 0
        var injected = false
        lateinit var client: JuntaWebViewClient
        client = JuntaWebViewClient(
            callbacks = events,
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            currentNavigationEpoch = epoch,
            isActiveWebView = { active },
            activeProfileId = {
                if (inject && !client.hasPendingClientAuth()) {
                    inject = false
                    injected = true
                    assertFalse(Thread.holdsLock(epoch))
                    for (event in observations) {
                        val duplicate = if (event == 0) request(target, method) else request(source)
                        client.shouldInterceptRequest(view, duplicate)
                    }
                    when (retirement) {
                        1 -> client.shouldInterceptRequest(view, request(target, "POST"))
                        2 -> epoch.advance { }
                        3 -> client.clearPendingClientAuth()
                        4 -> client.onPageStarted(view, target, null)
                        5 -> active = false
                        6 -> client.shouldOverrideUrlLoading(view, request(source))
                        7 -> when (failureCode) {
                            BrowserErrorCode.HTTP_ERROR -> client.onReceivedHttpError(
                                view, request(target),
                                WebResourceResponse("text/html", "utf-8", 502, "Bad Gateway", emptyMap(), null),
                            )
                            BrowserErrorCode.SAFE_BROWSING -> {
                                val response = RecordingSafeBrowsingResponse()
                                client.onSafeBrowsingHit(view, request(target), 0, response)
                                assertTrue(response.backToSafetyCalled)
                            }
                            else -> client.onReceivedError(
                                view, request(target), TestWebResourceError(WebViewClient.ERROR_CONNECT, "failure"),
                            )
                        }
                    }
                }
                profile
            },
            onInPlaceClientAuthChallenge = { authorized, _, expectedEpoch, fingerprint ->
                assertFalse(Thread.holdsLock(epoch))
                assertEquals(target, authorized.target.toASCIIString())
                assertEquals(0L, expectedEpoch)
                assertEquals(if (get) FIXTURE_CERTIFICATE_FINGERPRINT else null, fingerprint)
                challenges++
            },
        )
        if (get) {
            if (laggingDisplay) client.onPageStarted(view, source, null)
            if (advanceBeforeAdmission) epoch.advance { }
            assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(epoch()), epoch(), FIXTURE_CERTIFICATE_FINGERPRINT))
            client.shouldInterceptRequest(view, request(source))
            assertFalse(client.shouldOverrideUrlLoading(view, request(target)))
        } else {
            client.onPageStarted(view, source, null)
            client.shouldInterceptRequest(view, request(target, method))
        }
        assertTrue(client.hasPendingClientAuth())
        inject = true
        val cert = RecordingClientCertRequest(java.net.URI(target).host)
        client.onReceivedClientCertRequest(view, cert)
        assertTrue("Interleaving must execute after claim", injected)
        assertEquals(if (retirement == 0) 1 else 0, challenges)
        assertEquals(if (retirement == 0) 0 else 1, cert.ignores)
        if (retirement == 7) assertTrue(events.events.contains("error:${failureCode.name}"))
    }

    @Test
    fun consumedPattexExactGetSurvivesDuplicateInterceptBeforeConfirmation() {
        assertConfirmationDelivery(PATTEX_PROFILE, listOf(0, 1), 0)
    }

    @Test
    fun consumedVeaAndCarneJovenGetSurviveDuplicateInterceptBeforeConfirmation() {
        assertConfirmationDelivery("junta-andalucia-vea-peg", listOf(0, 1), 0)
        assertConfirmationDelivery("carne-joven-andalucia", listOf(0, 1), 0)
    }

    @Test
    fun seededConfirmationDeliveryIgnoresDuplicatesButNotRetiredAuthority() {
        val random = Random(0xB040647)
        val profiles = listOf(PATTEX_PROFILE, "junta-andalucia-vea-peg", "carne-joven-andalucia")
        repeat(64) {
            assertConfirmationDelivery(
                profiles.random(random), List(random.nextInt(1, 8)) { random.nextInt(2) }, random.nextInt(8),
            )
        }
    }

    private fun assertConfirmationDelivery(profileName: String, observations: List<Int>, retirement: Int) {
        val profile = ProfileId(profileName)
        val pattex = profileName == PATTEX_PROFILE
        val vea = profileName == "junta-andalucia-vea-peg"
        val source = when {
            pattex -> PATTEX_SOURCE
            vea -> veaSourceUrl()
            else -> CARNE_JOVEN_SOURCE
        }
        val target = when {
            pattex -> PATTEX_TARGET
            vea -> veaTargetUrl()
            else -> carneJovenTargetUrl()
        }
        val page = when {
            pattex -> null
            vea -> VEA_AUTH_FACADE
            else -> CARNE_JOVEN_INDEX
        }
        val epoch = DedicatedOwnerEpoch()
        val localLogger = SanitizedLogger(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
        val confirmed = mutableListOf<AuthorizedClientAuthTarget>()
        var inject = true
        var injected = false
        var active = true
        lateinit var client: JuntaWebViewClient
        client = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = localLogger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            currentPageUrl = { page },
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
            currentNavigationEpoch = epoch,
            isActiveWebView = {
                if (inject && localLogger.exportText().contains("client-auth-target-authorized")) {
                    inject = false
                    injected = true
                    assertFalse(Thread.holdsLock(epoch))
                    for (event in observations) {
                        client.shouldInterceptRequest(webView, request(if (event == 0) target else source))
                    }
                    when (retirement) {
                        1 -> client.shouldInterceptRequest(webView, request(target, "POST"))
                        2 -> epoch.advance { }
                        3 -> client.clearPendingClientAuth()
                        4 -> client.onPageStarted(webView, target, null)
                        5 -> active = false
                        6 -> client.shouldOverrideUrlLoading(webView, request(source))
                        7 -> client.onReceivedError(
                            webView, request(target), TestWebResourceError(WebViewClient.ERROR_CONNECT, "failure"),
                        )
                    }
                }
                active
            },
            onClientAuthTarget = { authorized, expectedEpoch ->
                assertFalse(Thread.holdsLock(epoch))
                assertEquals(0L, expectedEpoch)
                confirmed.add(authorized)
            },
        )
        if (pattex) client.shouldInterceptRequest(webView, request(source))
        else assertFalse(client.shouldOverrideUrlLoading(webView, request(source)))
        assertTrue(client.shouldOverrideUrlLoading(webView, redirectRequest(target)))
        assertTrue("Interleaving must execute after consumption", injected)
        assertEquals(if (retirement == 0) 1 else 0, confirmed.size)
        confirmed.singleOrNull()?.let { authorized ->
            assertEquals(source, authorized.source.toASCIIString())
            assertEquals(target, authorized.target.toASCIIString())
        }
        if (retirement == 0) {
            client.shouldOverrideUrlLoading(webView, redirectRequest(target))
            assertEquals(1, confirmed.size)
        }
    }

    @Test
    fun certificateDeliveryReentersAndAllowsConcurrentEpochMonitorAcquisition() {
        val epoch = DedicatedOwnerEpoch()
        val profile = ProfileId("diputacion-malaga-instancia-general")
        val pool = Executors.newSingleThreadExecutor()
        lateinit var client: JuntaWebViewClient
        var calls = 0
        try {
            client = JuntaWebViewClient(
                callbacks = RecordingBrowserCallbacks(),
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(profile),
                clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
                activeProfileId = { profile },
                currentNavigationEpoch = epoch,
                onInPlaceClientAuthChallenge = { _, request, expectedEpoch, _ ->
                    assertFalse(Thread.holdsLock(epoch))
                    assertEquals(0L, expectedEpoch)
                    val advance = pool.submit { epoch.advance { } }
                    advance.get(5, TimeUnit.SECONDS)
                    client.clearPendingClientAuth()
                    request.ignore()
                    calls++
                },
            )
            client.onPageStarted(webView, MALAGA_CLAVE_SERVICE_REDIRECT, null)
            client.shouldInterceptRequest(webView, request(MALAGA_CLAVE_CERT_TARGET, "POST"))
            client.onReceivedClientCertRequest(webView, RecordingClientCertRequest("pasarela-ident.clave.gob.es"))
            assertEquals(1, calls)
            assertFalse(client.hasPendingClientAuth())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun timeoutRetryCanRearmReentrantlyWithoutHoldingEpochMonitor() {
        val epoch = DedicatedOwnerEpoch().apply { advance() }
        val confirmed = confirmedCarneJovenTarget(epoch())
        val pool = Executors.newSingleThreadExecutor()
        lateinit var client: JuntaWebViewClient
        var retries = 0
        try {
            client = JuntaWebViewClient(
                callbacks = RecordingBrowserCallbacks(),
                logger = logger,
                navigationPolicy = JuntaNavigationPolicy(confirmed.profileId),
                activeProfileId = { confirmed.profileId },
                currentNavigationEpoch = epoch,
                onPreconfirmedClientAuthNetworkTimeout = { authorized, expectedEpoch, fingerprint ->
                    assertEquals(FIXTURE_CERTIFICATE_FINGERPRINT, fingerprint)
                    assertFalse(Thread.holdsLock(epoch))
                    pool.submit { synchronized(epoch) { assertEquals(expectedEpoch, epoch()) } }
                        .get(5, TimeUnit.SECONDS)
                    assertTrue(client.armConfirmedInPlaceClientAuth(authorized, expectedEpoch, fingerprint))
                    retries++
                    true
                },
            )
            val target = carneJovenTargetUrl()
            assertTrue(client.armConfirmedInPlaceClientAuth(confirmed, epoch(), FIXTURE_CERTIFICATE_FINGERPRINT))
            client.shouldInterceptRequest(webView, request(CARNE_JOVEN_SOURCE))
            client.onPageStarted(webView, CARNE_JOVEN_SOURCE, null)
            assertFalse(client.shouldOverrideUrlLoading(webView, request(target)))
            client.onPageStarted(webView, target, null)
            client.onReceivedError(
                webView, request(target), TestWebResourceError(WebViewClient.ERROR_TIMEOUT, "timeout"),
            )
            assertEquals(1, retries)
            assertTrue(client.hasPendingClientAuth())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun explicitInvalidationClearsBothHiddenGrantPhases() {
        for (consumed in listOf(false, true)) {
            var challenges = 0
            val client = veaEpochClient({ 60L }, {}) { challenges++ }
            assertTrue(client.armConfirmedInPlaceClientAuth(confirmedVeaTarget(60L), 60L, FIXTURE_CERTIFICATE_FINGERPRINT))
            client.shouldInterceptRequest(webView, request(veaSourceUrl()))
            if (consumed) assertFalse(client.shouldOverrideUrlLoading(webView, request(veaTargetUrl())))
            assertTrue(client.hasPendingClientAuth())
            client.clearPendingClientAuth()
            assertFalse(client.hasPendingClientAuth())
            client.onPageStarted(webView, if (consumed) veaTargetUrl() else veaSourceUrl(), null)
            client.shouldOverrideUrlLoading(webView, request(veaTargetUrl()))
            val challenge = RecordingClientCertRequest()
            client.onReceivedClientCertRequest(webView, challenge)
            assertEquals(0, challenges)
            assertEquals(1, challenge.ignores)
        }
    }

    private fun veaEpochClient(
        epoch: () -> Long,
        advance: () -> Unit,
        challenge: () -> Unit,
    ): JuntaWebViewClient {
        val profile = ProfileId("junta-andalucia-vea-peg")
        return JuntaWebViewClient(
            callbacks = EpochAdvancingBrowserCallbacks(advance),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profile, BuiltInSiteProfiles.qaRegistry),
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profile },
            currentNavigationEpoch = epoch,
            onInPlaceClientAuthChallenge = { _, _, _, _ -> challenge() },
        )
    }

    private fun interleavedRequest(rawUrl: String, method: String, interleave: () -> Unit): WebResourceRequest {
        val delegate = request(rawUrl, method)
        return object : WebResourceRequest by delegate {
            override fun getUrl(): Uri {
                interleave()
                return Uri.parse(rawUrl)
            }
        }
    }

    @Test
    fun veaReturnPageLoadsWithoutGrantingUnconfirmedClientAuth() {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        val returnUrl = "$VEA_API_RETURN?appId=CHIE.VEA&resCode=synthetic-result" +
            "&ticketId=synthetic-ticket&webSessionId=synthetic-session"
        val staticClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
        )
        assertFalse(staticClient.shouldOverrideUrlLoading(webView, request(returnUrl)))
        val unconfirmedCert = RecordingClientCertRequest()
        staticClient.onReceivedClientCertRequest(webView, unconfirmedCert)
        assertEquals(1, unconfirmedCert.ignores)

        val liveClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            isConfirmedClientAuthReturnUrl = { it == returnUrl },
        )
        assertFalse(liveClient.shouldOverrideUrlLoading(webView, request(returnUrl)))
    }

    @Test
    fun veaObservedClusterContinuationRequiresLiveSessionBindingAndArmsOnlyExactChallenge() {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        val confirmed = confirmedVeaTarget(70L)
        val exactContinuation = confirmed.copy(target = java.net.URI(veaClusterContinuationUrl()))
        val staticClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 70L },
        )
        assertFalse(staticClient.shouldOverrideUrlLoading(webView, request(veaClusterContinuationUrl())))
        val unconfirmedCert = RecordingClientCertRequest(requestHost = "ws235-4.juntadeandalucia.es")
        staticClient.onReceivedClientCertRequest(webView, unconfirmedCert)
        assertEquals(1, unconfirmedCert.ignores)

        var challenge: AuthorizedClientAuthTarget? = null
        val liveClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { 70L },
            resolveConfirmedClientAuthContinuationUrl = { raw ->
                exactContinuation.takeIf { raw == veaClusterContinuationUrl() }?.let { it to FIXTURE_CERTIFICATE_FINGERPRINT }
            },
            onInPlaceClientAuthChallenge = { authorized, _, _, fingerprint ->
                assertEquals(FIXTURE_CERTIFICATE_FINGERPRINT, fingerprint)
                challenge = authorized
            },
        )
        assertFalse(liveClient.shouldOverrideUrlLoading(webView, request(veaClusterContinuationUrl())))
        liveClient.onPageStarted(webView, veaClusterContinuationUrl(), null)
        val clientCert = RecordingClientCertRequest(requestHost = "ws235-4.juntadeandalucia.es")
        liveClient.onReceivedClientCertRequest(webView, clientCert)
        assertEquals(exactContinuation, challenge)
        assertEquals(0, clientCert.ignores)

        val nearMiss = veaClusterContinuationUrl()
            .replace("ticketId=synthetic-ticket", "ticketId=other-ticket")
        challenge = null
        assertFalse(liveClient.shouldOverrideUrlLoading(webView, request(nearMiss)))
        val nearMissCert = RecordingClientCertRequest(requestHost = "ws235-4.juntadeandalucia.es")
        liveClient.onReceivedClientCertRequest(webView, nearMissCert)
        assertEquals(1, nearMissCert.ignores)
        assertNull(challenge)
    }

    @Test
    fun veaClientCertChallengeIsNotArmedByDirectOrNearMissNavigation() {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        var currentUrl = VEA_START
        val veaClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            currentPageUrl = { currentUrl },
            clientAuthAuthorizer = authorizer,
            activeProfileId = { profileId },
            currentNavigationEpoch = { 30L },
        )
        val directTarget = veaTargetUrl()

        assertFalse(veaClient.shouldOverrideUrlLoading(webView, request(directTarget)))
        veaClient.shouldInterceptRequest(webView, request(directTarget))
        val request = RecordingClientCertRequest()
        veaClient.onReceivedClientCertRequest(webView, request)
        assertEquals(1, request.ignores)

        currentUrl = veaSourceUrl().replace("modoAcceso=afirma", "modoAcceso=clave")
        veaClient.shouldInterceptRequest(webView, request(directTarget))
        val nearMissRequest = RecordingClientCertRequest()
        veaClient.onReceivedClientCertRequest(webView, nearMissRequest)
        assertEquals(1, nearMissRequest.ignores)
    }

    private fun confirmedCarneJovenTarget(epoch: Long): AuthorizedClientAuthTarget {
        val profileId = ProfileId("carne-joven-andalucia")
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        authorizer.observeTopLevelNavigation(
            profileId,
            CARNE_JOVEN_INDEX,
            CARNE_JOVEN_SOURCE,
            epoch - 1,
            true,
        )
        authorizer.onTopLevelPageStarted(CARNE_JOVEN_SOURCE, epoch)
        return checkNotNull(
            authorizer.observeTopLevelNavigation(
                profileId,
                CARNE_JOVEN_SOURCE,
                carneJovenTargetUrl(),
                epoch,
                true,
            ),
        ).refreshedAfterUserConfirmation()
    }

    private fun carneJovenTargetUrl(
        ticket: String = "synthetic-ticket",
        session: String = "synthetic-session",
    ): String =
        "https://ws235.juntadeandalucia.es/authenticationFacade" +
            "?action=validateCert&appId=IAJ.CARNETJOVEN" +
            "&ticketId=$ticket&webSessionId=$session" +
            "&comeBackURL=aHR0cHM6Ly93czEwNC5qdW50YWRlYW5kYWx1Y2lhLmVzL2Nhcm5lSm92ZW4vc2VydmxldC9SZXR1cm5BdXRoZW50aWNhdGlvblNlcnZsZXQ%3D"

    private fun confirmedVeaTarget(epoch: Long): AuthorizedClientAuthTarget {
        val profileId = ProfileId("junta-andalucia-vea-peg")
        var captured: AuthorizedClientAuthTarget? = null
        val captureClient = JuntaWebViewClient(
            callbacks = RecordingBrowserCallbacks(),
            logger = logger,
            navigationPolicy = JuntaNavigationPolicy(profileId, BuiltInSiteProfiles.qaRegistry),
            currentPageUrl = { VEA_AUTH_FACADE },
            clientAuthAuthorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry),
            activeProfileId = { profileId },
            currentNavigationEpoch = { epoch },
            onClientAuthTarget = { authorized, _ -> captured = authorized },
        )
        assertFalse(captureClient.shouldOverrideUrlLoading(webView, request(veaSourceUrl())))
        assertTrue(captureClient.shouldOverrideUrlLoading(webView, request(veaTargetUrl())))
        return checkNotNull(captured).refreshedAfterUserConfirmation()
    }

    private fun veaSourceUrl(): String {
        val redirect = "$VEA_START?iniciarSolicitud=true&procedureId=123&versionId=456"
        return "$VEA_API_LOGIN?modoAcceso=afirma" +
            "&comeBackUrl=${encode(base64(VEA_AUTH_FACADE))}" +
            "&redirectUrl=${encode(base64(redirect))}" +
            "&codigoProcedimiento=PEG_VEA"
    }

    private fun veaTargetUrl(): String =
        "https://ws235.juntadeandalucia.es/authenticationFacade" +
            "?action=validateCert&appId=CHIE.VEA" +
            "&comeBackURL=${encode(base64(VEA_API_RETURN))}" +
            "&ticketId=synthetic-ticket&webSessionId=synthetic-session"

    private fun veaClusterContinuationUrl(): String =
        "https://ws235-4.juntadeandalucia.es/authenticationFacade/5" +
            "?action=validateCert&appId=CHIE.VEA" +
            "&comeBackURL=${encode(base64(VEA_API_RETURN))}" +
            "&ticketId=synthetic-ticket&webSessionId=synthetic-session"

    private fun base64(value: String): String = Base64.getEncoder().encodeToString(value.toByteArray())
    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun request(rawUrl: String, method: String = "GET") = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(rawUrl)
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = true
        override fun getMethod(): String = method
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private fun redirectRequest(rawUrl: String, method: String = "GET") = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(rawUrl)
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = true
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = method
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private fun subframeRequest(rawUrl: String) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(rawUrl)
        override fun isForMainFrame(): Boolean = false
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = true
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private fun settleBlankDocumentProbe() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3_000L))
    }

    private class RecordingJavascriptWebView(
        context: Context,
        private val result: String = "null",
        private val autoDeliverResult: Boolean = true,
        var displayedUrl: String? = null,
    ) : WebView(context) {
        val evaluatedScripts = mutableListOf<String>()
        private var pendingResultCallback: ValueCallback<String>? = null

        override fun getUrl(): String? = displayedUrl

        override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
            evaluatedScripts += script
            pendingResultCallback = resultCallback
            if (autoDeliverResult) {
                resultCallback?.onReceiveValue(result)
            }
        }

        fun deliverResult(value: String) {
            val callback = pendingResultCallback
            pendingResultCallback = null
            callback?.onReceiveValue(value)
        }
    }

    private class EpochAdvancingBrowserCallbacks(
        private val advanceEpoch: () -> Unit,
    ) : BrowserNavigationCallbacks {
        override fun openExternal(uri: Uri) = Unit
        override fun openOfficialAutoFirma(uri: Uri) = Unit
        override fun onAfirmaRequest(request: AfirmaRequest) = Unit
        override fun onNavigationBlocked(reason: NavigationBlockReason) = Unit
        override fun onBrowserError(error: BrowserErrorCode) = Unit
        override fun onTopLevelNavigationStarted(url: String) = advanceEpoch()
    }

    private class RecordingBrowserCallbacks : BrowserNavigationCallbacks {
        val events = mutableListOf<String>()
        var rendererView: WebView? = null
        var committedUrl: String? = null
        val feedbackEvents = mutableListOf<String>()
        var feedback = BrowserLoadFeedbackState()

        override fun onTopLevelLoadAdmitted(retryUrl: String?, redirect: Boolean) {
            feedbackEvents += "admitted:$retryUrl"
            feedback = (if (redirect) feedback.redirect(retryUrl) else feedback.begin(retryUrl))
                .copy(ownerEpoch = 0L)
        }

        override fun onTopLevelLoadStarted() = onTopLevelLoadStarted(null)

        override fun onTopLevelLoadStarted(retryGetUrl: String?) {
            feedbackEvents += "started"
            feedback = feedback.started(retryGetUrl).copy(ownerEpoch = 0L)
        }

        override fun onTopLevelLoadSettled() {
            feedbackEvents += "settled"
            feedback = feedback.retire()
        }

        override fun onTopLevelPageCommitted(view: WebView, url: String) {
            committedUrl = url
        }

        override fun openExternal(uri: Uri) {
            events += "external:${uri.host}"
        }

        override fun openOfficialAutoFirma(uri: Uri) {
            events += "official-autofirma:${uri.host}"
        }

        override fun onAfirmaRequest(request: AfirmaRequest) {
            events += "afirma:${request.operation.wireName}"
        }

        override fun onNavigationBlocked(reason: NavigationBlockReason) {
            events += "blocked:${reason.name}"
        }

        override fun onBrowserError(error: BrowserErrorCode) = onBrowserError(error, null)

        override fun onBrowserError(error: BrowserErrorCode, retryGetUrl: String?) {
            events += "error:${error.name}"
            feedback = feedback.copy(ownerEpoch = 0L).fail(failedRetryUrl = retryGetUrl)
        }

        override fun onRenderProcessGone(view: WebView) {
            rendererView = view
            events += "renderer"
        }

        override fun onTopLevelUrlChanged(url: String) {
            events += "url:$url"
        }

        override fun onTopLevelNavigationStarted(url: String) {
            events += "start:$url"
        }
    }

    private class RecordingRenderProcessGoneDetail(
        private val didCrashValue: Boolean,
    ) : RenderProcessGoneDetail() {
        override fun didCrash(): Boolean = didCrashValue

        override fun rendererPriorityAtExit(): Int = 0
    }

    private class RecordingSafeBrowsingResponse : SafeBrowsingResponse() {
        var backToSafetyCalled = false
        var proceedCalled = false
        var interstitialCalled = false

        override fun backToSafety(report: Boolean) {
            backToSafetyCalled = true
        }

        override fun proceed(report: Boolean) {
            proceedCalled = true
        }

        override fun showInterstitial(allowReporting: Boolean) {
            interstitialCalled = true
        }
    }

    private class RecordingClientCertRequest(
        private val requestHost: String = "ws235.juntadeandalucia.es",
        private val requestPort: Int = 443,
        private val requestKeyTypes: Array<String> = arrayOf("RSA"),
    ) : ClientCertRequest() {
        var ignores = 0
        var proceeds = 0
        var cancels = 0
        override fun getHost(): String = requestHost
        override fun getPort(): Int = requestPort
        override fun getKeyTypes(): Array<String> = requestKeyTypes
        override fun getPrincipals(): Array<Principal> = emptyArray()
        override fun proceed(privateKey: PrivateKey, chain: Array<X509Certificate>) {
            proceeds++
        }
        override fun ignore() {
            ignores++
        }
        override fun cancel() {
            cancels++
        }
    }

    private companion object {
        val nonGetMethods = listOf("POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "UNKNOWN", "get ")
        const val PATTEX_PROFILE = "extremadura-pattex-client-auth"
        const val PATTEX_SOURCE =
            "https://pattex.juntaex.es/PATTEX/externos.jsf?info=060~user~pass~SEDE_ALTA~https://pattex.juntaex.es~codigo"
        const val PATTEX_TARGET = "https://pattex.juntaex.es/PATTEX/accesoCertificadoSEDE.jsf"
        const val CARNE_JOVEN_INDEX =
            "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp"
        const val CARNE_JOVEN_SOURCE =
            "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet"
        const val VEA_ORIGIN = "https://veaja.cloud.juntadeandalucia.es"
        const val VEA_START = "$VEA_ORIGIN/inicio/procedimiento-detalle/PEG_VEA"
        const val VEA_AUTH_FACADE = "$VEA_ORIGIN/authFacade"
        const val VEA_API_LOGIN = "https://api-veaja.cloud.juntadeandalucia.es/auth/login"
        const val VEA_API_RETURN = "https://api-veaja.cloud.juntadeandalucia.es/auth/returnLogin"
        const val MALAGA_CLAVE_SERVICE_PROVIDER_URL =
            "https://pasarela.clave.gob.es/Proxy2/ServiceProvider"
        const val MALAGA_CLAVE_SERVICE_REDIRECT =
            "https://pasarela.clave.gob.es/Proxy2/ServiceRedirect"
        const val MALAGA_CLAVE_CERT_TARGET =
            "https://pasarela-ident.clave.gob.es/IdP2/AuthenticateCitizen"
        const val TARRAGONA_VALID_SOURCE =
            "https://valid.aoc.cat/o/oauth2/auth?response_type=code&client_id=valid.dipta.cat&" +
                "redirect_uri=https%3A%2F%2Fegovern.altanet.org%2Fvalid%2Fcode&" +
                "scope=autenticacio_usuari&state=synthetic-state&access_type=online&approval_prompt=auto"
        const val SEGURIDAD_SOCIAL_RETURN_PAGE =
            "https://sede.seg-social.gob.es/wps/myportal/sede/!ut/p/z1/portal-state/" +
                "?A=&N3=&idApp=826" +
                "&idContenido=a061f401-c3ed-426e-9428-82bd9198c223" +
                "&idPagina=com.ss.sede.RegistroElectronicoDeApoderamiento"
        const val TRUSTED_PAGE = "https://www.juntadeandalucia.es/portal"
        const val OFVIRTUAL_PAGE = "https://ws072.juntadeandalucia.es/ofvirtual/ovMisTramites/index"
    }
}

// SHA-256 of bundled fnmt_ac_componentes_informaticos.cer (DER); no key is used by this fixture.
private const val FIXTURE_CERTIFICATE_FINGERPRINT = "8DhCHwfyDWOiDTaR5aF4q4RZ6+VwwWR7dpBVTvI4dqs="
