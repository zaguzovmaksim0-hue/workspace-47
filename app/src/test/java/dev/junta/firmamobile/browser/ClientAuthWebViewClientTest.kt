package dev.junta.firmamobile.browser

import dev.junta.firmamobile.certificate.certificateSelectionFingerprint

import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Looper
import android.webkit.ClientCertRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.browser.download.ClientTlsIdentity
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import java.net.URI
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@LooperMode(LooperMode.Mode.PAUSED)
class ClientAuthWebViewClientTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val webView = WebView(context)
    private val synthetic = nonExportableSyntheticIdentity()
    private val clock = Clock.fixed(synthetic.identity.summary.validFrom.plusSeconds(60), ZoneOffset.UTC)

    @Test
    fun safeBrowsingAlwaysRejectsEvenStaleOwnerAndSubframe() {
        val random = Random(0x5AFE01)
        repeat(32) {
            val epoch = AtomicInteger(9)
            var active = true
            val client = client(epoch, RecordingCallbacks {}, isActiveWebView = { active })
            val mainFrame = random.nextBoolean()
            val stale = random.nextBoolean()
            if (stale) active = false
            val response = RecordingSafeBrowsingResponse()
            client.onSafeBrowsingHit(webView, navigationRequest(TARGET, mainFrame), 1, response)
            assertEquals(listOf(true), response.backToSafetyReports)
            assertEquals(0, response.proceeds)
            assertEquals(0, response.interstitials)
        }
    }

    @Test
    fun sslRevocationSettlesActiveLoadWithoutFabricatingMainFrameError() {
        val random = Random(0x55103)
        repeat(24) { index ->
            val callbacks = RecordingCallbacks {}
            val client = client(AtomicInteger(9), callbacks)
            client.admitLoad(webView, TARGET)
            val staleView = random.nextBoolean()
            val mainFrame = random.nextBoolean()
            val failedView = if (staleView) WebView(context) else webView
            val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
            val cert = android.net.http.SslCertificate("CN=synthetic.invalid", "CN=synthetic.invalid", "", "")
            val url = if (mainFrame) TARGET else "https://example.org/asset/$index"
            client.onReceivedSslError(failedView, handler, SslError(SslError.SSL_UNTRUSTED, cert, url))
            assertTrue(shadowOf(handler).wasCancelCalled())
            assertFalse(shadowOf(handler).wasProceedCalled())
            val expected = if (mainFrame && !staleView) "failed:SSL_ERROR" else "settled"
            assertEquals(listOf("admitted:null", expected), callbacks.feedbackEvents)
            val request = RecordingRequest()
            client.onReceivedClientCertRequest(webView, request)
            assertEquals(0, request.proceeds)
            assertEquals(1, request.ignores)
            if (staleView) failedView.destroy()
        }
    }

    @Test
    fun interceptedDedicatedPostIsPresentedWithoutRetryAndCannotSurviveRevocation() {
        val callbacks = RecordingCallbacks {}
        val client = client(AtomicInteger(9), callbacks)
        assertEquals(null, interceptOnWorker(client, navigationRequest(TARGET, true, "POST")))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("admitted:null"), callbacks.feedbackEvents)
        callbacks.feedbackEvents.clear()
        assertEquals(null, interceptOnWorker(client, navigationRequest(RETURN, true, "POST")))
        client.abandon()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(callbacks.feedbackEvents.isEmpty())
    }


    @Test
    fun initialAuthorizedPageStartDoesNotInvalidateGrantBeforeClientCertificateRequest() {
        val epoch = AtomicInteger(9)
        val clears = AtomicInteger()
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        val client = client(epoch, callbacks, clears)

        client.onPageStarted(webView, TARGET, null)
        val request = RecordingRequest()
        client.onReceivedClientCertRequest(webView, request)

        assertEquals(9, epoch.get())
        assertEquals(listOf("url"), callbacks.events)
        assertEquals(1, request.proceeds)
        assertEquals(0, request.ignores)
        assertEquals(0, synthetic.encodedReads.get())
        assertEquals(0, clears.get())

        client.abandon()
        assertEquals(1, clears.get())

        client.abandon()
        assertEquals(1, clears.get())
    }

    @Test
    fun proceededClientAuthCanDelegatePreferenceCleanupAcrossReturnNavigation() {
        val clears = AtomicInteger()
        val handler = ClientAuthRequestHandler(
            grant = ClientAuthGrant(authorized(), 9L, checkNotNull(certificateSelectionFingerprint(synthetic.identity))),
            identityProvider = { synthetic.identity },
            currentNavigationEpoch = { 9L },
            clearClientCertPreferences = { clears.incrementAndGet() },
            clock = clock,
        )
        val request = RecordingRequest()

        handler.handle(request)

        assertEquals(1, request.proceeds)
        assertTrue(handler.hasProceeded())
        assertTrue(handler.delegatePreferenceCleanup())
        handler.abandon()
        assertEquals(0, clears.get())
    }

    @Test
    fun sslRevokesCapturedDownloadCredentialsButRetainsRendererRecovery() {
        val epoch = AtomicInteger(40)
        val callbacks = RecordingCallbacks {}
        val client = veaClient(epoch, callbacks)
        client.onPageStarted(webView, VEA_TARGET, null)
        val request = RecordingRequest()
        client.onReceivedClientCertRequest(webView, request)
        assertEquals(1, request.proceeds)
        assertEquals(synthetic.identity, client.identityForDownload(webView))

        val captured = ClientTlsIdentity("ws235.juntadeandalucia.es") {
            client.identityForDownload(webView)
        }
        assertTrue(captured.begin(URI(VEA_TARGET), "GET"))
        val manager = checkNotNull(captured.keyManager())
        val alias = checkNotNull(manager.chooseClientAlias(arrayOf("RSA"), null, null))
        assertTrue(manager.getPrivateKey(alias) != null)

        cancelSsl(client, webView)
        assertEquals(null, client.identityForDownload(webView))
        assertEquals(null, manager.getPrivateKey(alias))
        assertEquals(null, manager.getCertificateChain(alias))
        assertFalse(captured.isAuthorized())
        assertTrue(client.onRenderProcessGone(webView, RecordingRenderProcessGoneDetail()))
        assertEquals(1, callbacks.events.count { it == "renderer" })
    }

    @Test
    fun permittedNavigationClosesHandshakesButPreservesDownloadUntilTerminalReturn() {
        val terminal = "$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic"
        val client = veaClient(
            AtomicInteger(40), RecordingCallbacks {},
            isTerminalReturnUrl = { it == terminal },
        )
        client.onPageStarted(webView, VEA_TARGET, null)
        val first = RecordingRequest()
        client.onReceivedClientCertRequest(webView, first)
        assertEquals(1, first.proceeds)
        client.onPageStarted(webView, "$VEA_API_RETURN?resCode=1", null)
        val replay = RecordingRequest()
        client.onReceivedClientCertRequest(webView, replay)
        assertEquals(0, replay.proceeds)
        assertEquals(1, replay.ignores)
        assertEquals(synthetic.identity, client.identityForDownload(webView))
        client.onPageStarted(webView, terminal, null)
        assertEquals(null, client.identityForDownload(webView))
    }

    @Test
    fun seededDownloadGrantFollowsLiveOwnerAndSuccessfulHandshake() {
        val random = Random(0xB0103)
        val swapped = freshSyntheticIdentity()
        val terminal = "$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic"
        repeat(64) { sequence ->
            var selected = synthetic.identity
            var owned = true
            var handshakeOpen = true
            var downloadGranted = false
            val client = veaClient(
                AtomicInteger(40), RecordingCallbacks {},
                isTerminalReturnUrl = { it == terminal },
                isActiveWebView = { owned },
                identityProvider = { selected },
            )
            client.onPageStarted(webView, VEA_TARGET, null)
            val events = List(12) { random.nextInt(7) }
            // Exercise both successful initial handshakes and pre-proceed revocation.
            val trace = if (sequence % 2 == 0) listOf(0) + events else events
            trace.forEachIndexed { index, event ->
                when (event) {
                    0 -> {
                        val request = RecordingRequest()
                        client.onReceivedClientCertRequest(webView, request)
                        val success = handshakeOpen && owned && selected === synthetic.identity
                        assertEquals(if (success) 1 else 0, request.proceeds)
                        if (success) downloadGranted = true
                        handshakeOpen = false
                    }
                    1 -> {
                        client.onPageStarted(webView, "$VEA_API_RETURN?resCode=1", null)
                        handshakeOpen = false
                    }
                    2 -> {
                        cancelSsl(client, webView)
                        handshakeOpen = false
                        downloadGranted = false
                    }
                    3 -> {
                        client.abandon()
                        handshakeOpen = false
                        downloadGranted = false
                    }
                    4 -> {
                        owned = false
                        handshakeOpen = false
                        downloadGranted = false
                    }
                    5 -> selected = if (selected === synthetic.identity) swapped else synthetic.identity
                    6 -> {
                        client.onPageStarted(webView, terminal, null)
                        handshakeOpen = false
                        downloadGranted = false
                    }
                }
                val expected = downloadGranted && owned && selected === synthetic.identity
                assertEquals(
                    "sequence=$sequence index=$index event=$event",
                    expected,
                    client.identityForDownload(webView) != null,
                )
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun veaDedicatedTlsWebViewAllowsOnlyExactReturnContract() {
        val epoch = AtomicInteger(30)
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        val client = veaClient(epoch, callbacks)

        assertFalse(client.shouldOverrideUrlLoading(
            webView,
            navigationRequest("$VEA_API_RETURN?resCode=1", isMainFrame = true),
        ))
        assertFalse(client.shouldOverrideUrlLoading(
            webView,
            navigationRequest(
                "$VEA_API_RETURN?appId=CHIE.VEA&resCode=ok" +
                    "&ticketId=synthetic-ticket&webSessionId=synthetic-session",
                isMainFrame = true,
            ),
        ))
        assertTrue(client.shouldOverrideUrlLoading(
            webView,
            navigationRequest(
                "$VEA_API_RETURN?appId=CHIE.VEA&resCode=ok" +
                    "&ticketId=other-ticket&webSessionId=synthetic-session",
                isMainFrame = true,
            ),
        ))
        assertFalse(client.shouldOverrideUrlLoading(
            webView,
            navigationRequest(VEA_API_END, isMainFrame = true),
        ))
        assertFalse(client.shouldOverrideUrlLoading(
            webView,
            navigationRequest("$VEA_AUTH_FACADE?error=AUTH_ERROR&redirectUrl=synthetic", isMainFrame = true),
        ))
        assertFalse(client.shouldOverrideUrlLoading(
            webView,
            navigationRequest("$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic", isMainFrame = true),
        ))

        val blocked = veaClient(AtomicInteger(31), RecordingCallbacks {})
        assertTrue(blocked.shouldOverrideUrlLoading(
            webView,
            navigationRequest("https://api-veaja.cloud.juntadeandalucia.es/auth/other", isMainFrame = true),
        ))
    }

    @Test
    fun veaExplicitReturnChainHandsOffOnlyAtTerminalVeajaReturn() {
        val epoch = AtomicInteger(40)
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        val terminal = mutableListOf<String>()
        val client = veaClient(
            epoch = epoch,
            callbacks = callbacks,
            isTerminalReturnUrl = { it.startsWith(VEA_AUTH_FACADE) },
            onTerminalReturnUrl = terminal::add,
        )

        client.onPageStarted(webView, VEA_TARGET, null)
        assertEquals(null, client.shouldInterceptRequest(webView, navigationRequest("$VEA_API_RETURN?resCode=1", true)))
        client.onPageStarted(webView, "$VEA_API_RETURN?resCode=1", null)
        assertEquals(null, client.shouldInterceptRequest(webView, navigationRequest(VEA_API_END, true)))
        client.onPageStarted(webView, VEA_API_END, null)

        assertTrue(terminal.isEmpty())
        assertFalse(callbacks.events.contains("start"))

        val finalUrl = "$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic"
        assertEquals(null, client.shouldInterceptRequest(webView, navigationRequest(finalUrl, true)))
        client.onPageStarted(webView, finalUrl, null)
        assertTrue(terminal.isEmpty())
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(finalUrl), terminal)
        assertFalse(callbacks.events.contains("start"))
    }

    @Test
    fun valladolidDedicatedTlsWebViewPinsTheRequestPortAndAllowsOnlyTheDefaultPortReturn() {
        val epoch = AtomicInteger(15)
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        val client = valladolidClient(epoch, callbacks)

        assertFalse(
            client.shouldOverrideUrlLoading(
                webView, navigationRequest(VALLADOLID_TARGET, isMainFrame = true),
            ),
        )
        assertFalse(
            client.shouldOverrideUrlLoading(
                webView, navigationRequest(VALLADOLID_SOURCE, isMainFrame = true),
            ),
        )

        val adjacent = valladolidClient(AtomicInteger(16), RecordingCallbacks {})
        assertTrue(
            adjacent.shouldOverrideUrlLoading(
                webView,
                navigationRequest(
                    VALLADOLID_TARGET.replace(":21460", ":21461"),
                    isMainFrame = true,
                ),
            ),
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun staleClientTlsWebViewRejectsCertificateAndCannotMutateActiveBrowser() {
        val epoch = AtomicInteger(9)
        val clears = AtomicInteger()
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        var active = false
        val client = client(
            epoch = epoch,
            callbacks = callbacks,
            clears = clears,
            isActiveWebView = { active },
        )

        val request = RecordingRequest()
        client.onReceivedClientCertRequest(webView, request)
        assertTrue(client.shouldOverrideUrlLoading(webView, "https://example.org/"))
        client.onPageStarted(webView, TARGET, null)
        client.onPageFinished(webView, TARGET)

        assertEquals(0, request.proceeds)
        assertEquals(1, request.ignores)
        assertEquals(1, clears.get())
        assertTrue(callbacks.events.isEmpty())

        active = true
        val secondRequest = RecordingRequest()
        client.onReceivedClientCertRequest(webView, secondRequest)
        assertEquals(0, secondRequest.proceeds)
        assertEquals(1, secondRequest.ignores)
        assertEquals(1, clears.get())
    }

    @Test
    fun sslErrorCancelsAndAbandonsGrantWithoutUnownedApplicationError() {
        val epoch = AtomicInteger(20)
        val clears = AtomicInteger()
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        val client = client(epoch, callbacks, clears)
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        val sslError = Shadow.newInstanceOf(SslError::class.java)

        client.onReceivedSslError(webView, handler, sslError)

        val shadowHandler = shadowOf(handler)
        assertTrue(shadowHandler.wasCancelCalled())
        assertFalse(shadowHandler.wasProceedCalled())
        assertEquals(1, clears.get())
        assertEquals(emptyList<String>(), callbacks.events)

        val request = RecordingRequest()
        client.onReceivedClientCertRequest(webView, request)
        assertEquals(0, request.proceeds)
        assertEquals(1, request.ignores)
        assertEquals(1, clears.get())
    }

    @Test
    fun consentedDedicatedSslRevokesLookupButLateRendererStillRecovers() {
        val root = TrustedJuntaWebView(context)
        root.loadUrl(SOURCE)
        root.thirdPartyCookies.confirm(checkNotNull(root.thirdPartyCookies.request(20)), 20)
        assertTrue(root.thirdPartyCookies.enabled)
        val handoff = checkNotNull(root.thirdPartyCookies.beginRootHandoff(TARGET) { true })
        assertTrue(root.thirdPartyCookies.retireForHandoff(handoff))
        root.destroy()
        val view = TrustedJuntaWebView(context, null, handoff)
        try {
            view.loadUrl(TARGET)
            assertTrue(view.thirdPartyCookies.enabled)
            val cookies = android.webkit.CookieManager.getInstance()
            cookies.setCookie(TARGET, "state=synthetic")
            val lookup = dev.junta.firmamobile.browser.download.BrowserDownloadCapture(view).browserCookies()
            assertEquals("state=synthetic", lookup.cookieFor(TARGET))
            val callbacks = RecordingCallbacks {}
            val client = client(AtomicInteger(20), callbacks, owner = view)
            cancelSsl(client, view)
            assertNull(lookup.cookieFor(TARGET))
            assertFalse(view.thirdPartyCookies.enabled)
            assertFalse(view.thirdPartyCookies.acceptanceEnabled)
            assertEquals(403, client.shouldInterceptRequest(view, navigationRequest(TARGET, true))?.statusCode)
            client.onPageStarted(view, TARGET, null)
            assertTrue(callbacks.events.isEmpty())
            assertTrue(client.onRenderProcessGone(view, RecordingRenderProcessGoneDetail()))
            assertTrue(client.onRenderProcessGone(view, RecordingRenderProcessGoneDetail()))
            assertEquals(listOf("renderer"), callbacks.events)
            assertTrue(view.rendererGone)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(view.nativeDestroyed)
            assertNull(lookup.cookieFor(TARGET))
        } finally {
            view.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun sslRevokedOwnerStopsLateDisallowedPageStartWithoutCallbacks() {
        val view = StoppingWebView(context)
        val callbacks = RecordingCallbacks {}
        val client = client(AtomicInteger(20), callbacks, owner = view)
        cancelSsl(client, view)

        client.onPageStarted(view, "https://example.org/blocked", null)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, view.stops)
        assertTrue(callbacks.events.isEmpty())
        view.destroy()
    }

    @Test
    fun sslRevokedOwnerStopsPreviouslyAllowedTerminalReturnWithoutHandoff() {
        val view = StoppingWebView(context)
        val callbacks = RecordingCallbacks {}
        val terminal = mutableListOf<String>()
        val client = veaClient(
            AtomicInteger(20), callbacks,
            isTerminalReturnUrl = { it.startsWith(VEA_AUTH_FACADE) },
            onTerminalReturnUrl = terminal::add,
            owner = view,
        )
        val url = "$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic"
        assertEquals(null, client.shouldInterceptRequest(view, navigationRequest(url, true)))
        cancelSsl(client, view)

        client.onPageStarted(view, url, null)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, view.stops)
        assertTrue(callbacks.events.isEmpty())
        assertTrue(terminal.isEmpty())
        view.destroy()
    }

    @Test
    fun replacedSslRevokedOwnerDoesNotStopLatePageStart() {
        val view = StoppingWebView(context)
        val replacement = WebView(context)
        val ownership = DedicatedOwnerEpoch()
        ownership.bind(view)
        val epoch = ownership.advance()
        val callbacks = RecordingCallbacks {}
        val client = ownedClient(ownership, view, epoch, callbacks)
        cancelSsl(client, view)
        ownership.bind(replacement)

        client.onPageStarted(view, "https://example.org/blocked", null)
        client.onPageStarted(view, TARGET, null)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, view.stops)
        assertTrue(callbacks.events.isEmpty())
        view.destroy()
        replacement.destroy()
    }

    @Test
    fun seededRevokedPageStartsStopOnlyPhysicallyCurrentOwner() {
        val random = Random(0xB094)
        val view = StoppingWebView(context)
        val replacement = WebView(context)
        val cases = (0..3).flatMap { state ->
            listOf(TARGET, RETURN, "https://example.org/blocked").map { state to it }
        }
        repeat(3) {
            cases.shuffled(random).forEach { (state, url) ->
                val ownership = DedicatedOwnerEpoch()
                ownership.bind(view)
                val epoch = ownership.advance()
                val callbacks = RecordingCallbacks {}
                val client = ownedClient(ownership, view, epoch, callbacks)
                cancelSsl(client, view)
                when (state) {
                    1 -> ownership.advance()
                    2 -> ownership.bind(null)
                    3 -> ownership.bind(replacement)
                }
                val before = view.stops
                val count = random.nextInt(1, 4)
                repeat(count) { client.onPageStarted(view, url, null) }

                assertEquals(if (state < 2) count else 0, view.stops - before)
                assertTrue(callbacks.events.isEmpty())
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        view.destroy()
        replacement.destroy()
    }

    @Test
    fun queuedTerminalReturnCannotHandOffAfterSslCancellation() {
        val callbacks = RecordingCallbacks {}
        val terminal = mutableListOf<String>()
        val client = veaClient(
            AtomicInteger(20), callbacks,
            isTerminalReturnUrl = { it.startsWith(VEA_AUTH_FACADE) },
            onTerminalReturnUrl = terminal::add,
        )
        val url = "$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic"
        client.onPageStarted(webView, url, null)
        assertTrue(terminal.isEmpty())
        cancelSsl(client, webView)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(terminal.isEmpty())
        assertTrue(callbacks.events.isEmpty())
    }

    @Test
    fun seededQueuedReturnRequiresLiveUnchangedOwnerAndEpochAtDispatch() {
        val random = Random(0xB095)
        repeat(4) {
            (0..4).shuffled(random).forEach { state ->
                val epoch = AtomicInteger(random.nextInt(20, 100))
                var active = true
                val callbacks = RecordingCallbacks {}
                val terminal = mutableListOf<String>()
                val client = veaClient(
                    epoch, callbacks,
                    isTerminalReturnUrl = { it.startsWith(VEA_AUTH_FACADE) },
                    onTerminalReturnUrl = terminal::add,
                    isActiveWebView = { active },
                )
                val url = "$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic"
                client.onPageStarted(webView, url, null)
                assertTrue(terminal.isEmpty())
                when (state) {
                    1 -> cancelSsl(client, webView)
                    2 -> client.abandon()
                    3 -> epoch.incrementAndGet()
                    4 -> active = false
                }
                shadowOf(Looper.getMainLooper()).idle()

                assertEquals(if (state == 0) listOf(url) else emptyList<String>(), terminal)
                assertTrue(callbacks.events.isEmpty())
            }
        }
    }

    private fun cancelSsl(client: ClientAuthWebViewClient, view: WebView) {
        val handler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        client.onReceivedSslError(view, handler, Shadow.newInstanceOf(SslError::class.java))
        assertTrue(shadowOf(handler).wasCancelCalled())
    }

    @Test
    fun sslAbandonedOwnedRendererStillRecoversExactlyOnceWithoutReauthorizing() {
        val clears = AtomicInteger()
        val callbacks = RecordingCallbacks {}
        val client = client(AtomicInteger(20), callbacks, clears)
        val sslHandler = Shadow.newInstanceOf(SslErrorHandler::class.java)
        client.onReceivedSslError(webView, sslHandler, Shadow.newInstanceOf(SslError::class.java))

        assertTrue(shadowOf(sslHandler).wasCancelCalled())
        assertEquals(403, client.shouldInterceptRequest(webView, navigationRequest(TARGET, true))?.statusCode)
        assertTrue(client.onRenderProcessGone(webView, RecordingRenderProcessGoneDetail()))
        assertTrue(client.onRenderProcessGone(webView, RecordingRenderProcessGoneDetail()))
        assertEquals(listOf("renderer"), callbacks.events)
        val certificate = RecordingRequest()
        client.onReceivedClientCertRequest(webView, certificate)
        assertEquals(0, certificate.proceeds)
        assertEquals(1, certificate.ignores)
        assertEquals(1, clears.get())
    }

    @Test
    fun seededRendererRecoveryUsesPhysicalOwnerIndependentlyOfRevokedEpoch() {
        val random = Random(0xB093)
        val replacement = WebView(context)
        // Every combination runs, with randomized order and optional epoch advancement.
        val cases = (0..3).flatMap { state -> listOf(false, true).map { ssl -> state to ssl } }
        repeat(4) {
            cases.shuffled(random).forEach { (state, ssl) ->
                val ownership = DedicatedOwnerEpoch()
                ownership.bind(webView)
                val epoch = ownership.advance()
                val callbacks = RecordingCallbacks {}
                val client = ownedClient(ownership, webView, epoch, callbacks)
                if (ssl) {
                    client.onReceivedSslError(
                        webView,
                        Shadow.newInstanceOf(SslErrorHandler::class.java),
                        Shadow.newInstanceOf(SslError::class.java),
                    )
                }
                when (state) {
                    1 -> ownership.advance() // Stale authorization, same physical owner.
                    2 -> ownership.bind(null) // Retired owner.
                    3 -> ownership.bind(replacement) // Replaced owner, possibly same epoch.
                }
                if (random.nextBoolean()) ownership.advance()

                assertTrue(client.onRenderProcessGone(webView, RecordingRenderProcessGoneDetail()))
                assertTrue(client.onRenderProcessGone(webView, RecordingRenderProcessGoneDetail()))
                assertEquals(if (state < 2) listOf("renderer") else emptyList<String>(), callbacks.events)
                assertEquals(403, client.shouldInterceptRequest(webView, navigationRequest(TARGET, true))?.statusCode)
                val certificate = RecordingRequest()
                client.onReceivedClientCertRequest(webView, certificate)
                assertEquals(0, certificate.proceeds)
                assertEquals(1, certificate.ignores)
            }
        }
        replacement.destroy()
    }

    @Test
    fun rendererDeathAbandonsTheOneShotClientTlsGrant() {
        val epoch = AtomicInteger(20)
        val clears = AtomicInteger()
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        val client = client(epoch, callbacks, clears)
        client.onPageStarted(webView, TARGET, null)

        assertTrue(
            client.onRenderProcessGone(
                webView,
                RecordingRenderProcessGoneDetail(),
            ),
        )
        assertEquals(1, clears.get())

        val request = RecordingRequest()
        client.onReceivedClientCertRequest(webView, request)
        assertEquals(1, request.ignores)
        assertTrue(callbacks.events.contains("renderer"))
        assertEquals(403, client.shouldInterceptRequest(webView, navigationRequest(TARGET, true))?.statusCode)
        assertEquals(1, clears.get())
    }

    @Test
    fun dedicatedClientTlsNavigationConfinesSubframesAndOwnsUiOnlyForMainFrame() {
        val subframeEpoch = AtomicInteger(12)
        val subframeClears = AtomicInteger()
        val subframeCallbacks = RecordingCallbacks { subframeEpoch.incrementAndGet() }
        val subframeClient = client(subframeEpoch, subframeCallbacks, subframeClears)

        assertTrue(
            subframeClient.shouldOverrideUrlLoading(
                webView,
                navigationRequest("https://example.org/untrusted-frame", isMainFrame = false),
            ),
        )
        assertEquals(1, subframeClears.get())
        assertEquals(emptyList<String>(), subframeCallbacks.events)

        val allowedEpoch = AtomicInteger(12)
        val allowedClears = AtomicInteger()
        val allowedCallbacks = RecordingCallbacks { allowedEpoch.incrementAndGet() }
        val allowedClient = client(allowedEpoch, allowedCallbacks, allowedClears)

        assertFalse(
            allowedClient.shouldOverrideUrlLoading(
                webView,
                navigationRequest(RETURN, isMainFrame = false),
            ),
        )
        assertEquals(0, allowedClears.get())
        assertEquals(emptyList<String>(), allowedCallbacks.events)

        val mainFrameEpoch = AtomicInteger(12)
        val mainFrameClears = AtomicInteger()
        val mainFrameCallbacks = RecordingCallbacks { mainFrameEpoch.incrementAndGet() }
        val mainFrameClient = client(mainFrameEpoch, mainFrameCallbacks, mainFrameClears)

        assertTrue(
            mainFrameClient.shouldOverrideUrlLoading(
                webView,
                navigationRequest("https://example.org/untrusted-main", isMainFrame = true),
            ),
        )
        assertEquals(1, mainFrameClears.get())
        assertEquals(listOf("blocked:INVALID_URL"), mainFrameCallbacks.events)

        val legacyEpoch = AtomicInteger(12)
        val legacyClears = AtomicInteger()
        val legacyCallbacks = RecordingCallbacks { legacyEpoch.incrementAndGet() }
        val legacyClient = client(legacyEpoch, legacyCallbacks, legacyClears)

        @Suppress("DEPRECATION")
        val legacyBlocked = legacyClient.shouldOverrideUrlLoading(
            webView,
            "https://example.org/untrusted-legacy",
        )
        assertTrue(legacyBlocked)
        assertEquals(1, legacyClears.get())
        assertEquals(emptyList<String>(), legacyCallbacks.events)
    }

    @Test
    fun subsequentNavigationAbandonsGrantAndLegacyOffOriginNavigationStaysUiSilent() {
        val epoch = AtomicInteger(12)
        val clears = AtomicInteger()
        val callbacks = RecordingCallbacks { epoch.incrementAndGet() }
        val client = client(epoch, callbacks, clears)
        client.onPageStarted(webView, TARGET, null)

        client.onPageStarted(webView, RETURN, null)
        assertEquals(1, clears.get())

        val request = RecordingRequest()
        client.onReceivedClientCertRequest(webView, request)

        assertEquals(13, epoch.get())
        assertEquals(1, request.ignores)
        assertTrue(client.shouldOverrideUrlLoading(webView, "https://example.org/"))
        assertFalse(client.shouldOverrideUrlLoading(webView, RETURN))
        assertFalse(callbacks.events.contains("blocked:INVALID_URL"))
    }

    @Test
    fun mainFramePostAndRedirectAreBlockedSynchronouslyAndNotifyOnceOnMain() {
        val epoch = AtomicInteger(21)
        val clears = AtomicInteger()
        val callbacks = RecordingCallbacks {}
        val client = client(epoch, callbacks, clears)
        val blockedPost = navigationRequest("https://example.org/blocked", true, "POST")
        val redirect = navigationRequest("https://example.org/redirect", true, "GET", isRedirect = true)

        assertEquals(403, interceptOnWorker(client, blockedPost)?.statusCode)
        assertEquals(403, interceptOnWorker(client, redirect)?.statusCode)
        assertTrue(callbacks.events.isEmpty())
        assertEquals(1, clears.get())
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("blocked:INVALID_URL"), callbacks.events)
        assertEquals(Looper.getMainLooper(), callbacks.blockedOnLooper)
        client.onPageStarted(webView, "https://example.org/redirect", null)
        client.onPageFinished(webView, "https://example.org/redirect")
        assertEquals(listOf("blocked:INVALID_URL"), callbacks.events)
    }

    @Test
    fun unexpectedPageStartStopsLoadWithoutPublishingUrlOrReusingCertificateGrant() {
        val callbacks = RecordingCallbacks {}
        val clears = AtomicInteger()
        val blockedUrl = "https://example.org/unexpected"
        var stops = 0
        val stoppingView = object : WebView(context) {
            override fun stopLoading() {
                stops++
            }
        }
        val client = client(AtomicInteger(21), callbacks, clears, owner = stoppingView)
        client.onPageStarted(stoppingView, blockedUrl, null)
        client.onPageFinished(stoppingView, blockedUrl)
        assertEquals(1, stops)
        assertEquals(listOf("blocked:INVALID_URL"), callbacks.events)
        assertEquals(Looper.getMainLooper(), callbacks.blockedOnLooper)
        assertEquals(1, clears.get())
        val cert = RecordingRequest()
        client.onReceivedClientCertRequest(stoppingView, cert)
        assertEquals(0, cert.proceeds)
        assertEquals(1, cert.ignores)
    }

    @Test
    fun staleOwnerEpochAndExplicitRetirementSuppressQueuedNotification() {
        repeat(3) { revokeKind ->
            val epoch = AtomicInteger(21)
            val active = AtomicBoolean(true)
            val callbacks = RecordingCallbacks {}
            val client = client(epoch, callbacks, isActiveWebView = { active.get() })
            val denied = navigationRequest("https://example.org/blocked", true, "POST")
            assertEquals(403, interceptOnWorker(client, denied)?.statusCode)
            when (revokeKind) {
                0 -> active.set(false)
                1 -> epoch.incrementAndGet()
                else -> client.abandon()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(callbacks.events.isEmpty())
            assertEquals(403, interceptOnWorker(client, denied)?.statusCode)
            assertEquals(403, interceptOnWorker(client, navigationRequest(TARGET, true))?.statusCode)
            assertEquals(null, interceptOnWorker(client, navigationRequest(TARGET, false)))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(callbacks.events.isEmpty())
        }
    }

    @Test
    fun seededMainFrameAdmissionDoesNotConfineSubresources() {
        val random = Random(0xB09)
        val epoch = AtomicInteger(21)
        val callbacks = RecordingCallbacks {}
        val client = client(epoch, callbacks)
        repeat(64) {
            val mainFrame = random.nextBoolean()
            val allowed = random.nextBoolean()
            val method = if (random.nextBoolean()) "POST" else "GET"
            val url = if (allowed) RETURN else when (random.nextInt(5)) {
                0 -> "https://outside-${random.nextInt(10_000)}.example/path"
                1 -> RETURN.replace("https:", "http:")
                2 -> RETURN.replace("https://", "https://user@")
                3 -> RETURN.replace(".es/", ".es:8443/")
                else -> RETURN.replace(".es/", ".es.example/")
            }
            val response = client.shouldInterceptRequest(
                webView, navigationRequest(url, mainFrame, method, random.nextBoolean()),
            )
            assertEquals(if (mainFrame && !allowed) 403 else null, response?.statusCode)
        }
        assertEquals(listOf("blocked:INVALID_URL"), callbacks.events)
    }

    @Test
    fun profiledReturnRemainsAdmittedAfterOwnedNavigationEpochAdvance() {
        val epoch = AtomicInteger(21)
        lateinit var client: ClientAuthWebViewClient
        val callbacks = RecordingCallbacks {
            epoch.incrementAndGet()
            // The UI callback has advanced the epoch but has not returned yet.
            assertEquals(null, interceptOnWorker(client, navigationRequest(RETURN, true, "GET", true)))
        }
        client = client(epoch, callbacks)
        client.onPageStarted(webView, TARGET, null)
        assertEquals(null, interceptOnWorker(client, navigationRequest(RETURN, true, "POST", true)))
        client.onPageStarted(webView, RETURN, null)
        assertEquals(22, epoch.get())
        assertEquals(null, interceptOnWorker(client, navigationRequest(RETURN, true, "GET", true)))
        client.onPageFinished(webView, RETURN)
        assertEquals(listOf("url", "start", "url", "url"), callbacks.events)
    }

    @Test
    fun explicitReturnContractAlsoRejectsSessionMismatchAndWrongPathAtInterception() {
        val callbacks = RecordingCallbacks {}
        val client = veaClient(AtomicInteger(21), callbacks)
        val valid = "$VEA_API_RETURN?appId=CHIE.VEA&resCode=ok" +
            "&ticketId=synthetic-ticket&webSessionId=synthetic-session"
        assertEquals(null, interceptOnWorker(client, navigationRequest(valid, true, "GET", true)))
        listOf(
            valid.replace("synthetic-ticket", "different-ticket"),
            valid.replace("synthetic-session", "different-session"),
            valid.replace("/returnLogin", "/other"),
        ).forEach { url ->
            assertEquals(403, interceptOnWorker(client, navigationRequest(url, true, "GET", true))?.statusCode)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("blocked:INVALID_URL"), callbacks.events)
    }

    @Test
    fun exactEuskadiBridgePostAndClaveAuthorizedPostRemainAdmitted() {
        val profile = ProfileId(EuskadiClientAuthPostBridgeAdapter.PROFILE_ID)
        val adapter = EuskadiClientAuthPostBridgeAdapter(
            profileRegistry = BuiltInSiteProfiles.qaRegistry,
            activeProfileId = { profile },
        )
        val target = EuskadiClientAuthPostBridgeAdapter.TARGET_URL
        val source = EuskadiClientAuthPostBridgeAdapter.SOURCE_PAGE
        val raw = JSONObject()
            .put("type", "EUSKADI_CLIENT_AUTH_POST")
            .put("profileId", profile.value)
            .put("requestId", "9736cbef-2cf7-4d72-ae4e-c5efabc2a120")
            .put("method", "POST")
            .put("contentType", EuskadiClientAuthPostBridgeAdapter.FORM_CONTENT_TYPE)
            .put("targetUrl", target)
            .put("request", "synthetic.opaque.request")
            .put("x_correlation_id", "5df82aa2-af47-4f78-b67d-bd958e41ee81")
            .toString()
        val accepted = adapter.route(
            raw, Uri.parse(EuskadiClientAuthPostBridgeAdapter.IZENPE_ORIGIN), true, 21, source,
        ) as EuskadiClientAuthPostBridgeRouteResult.Accepted
        try {
            val callbacks = RecordingCallbacks {}
            val client = client(AtomicInteger(21), callbacks, authorized = accepted.request.authorized)
            assertEquals(null, interceptOnWorker(client, navigationRequest(target, true, "POST")))
            assertEquals(null, interceptOnWorker(client, navigationRequest(source, true, "GET", true)))
            assertTrue(callbacks.events.isEmpty())
        } finally {
            accepted.request.postBody.fill(0)
        }

        val claveSource = "https://pasarela.clave.gob.es/Proxy2/ServiceRedirect"
        val claveTarget = "https://pasarela-ident.clave.gob.es/IdP2/AuthenticateCitizen"
        val authorized = checkNotNull(
            ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry).observeTopLevelResourceRequest(
                ProfileId("dgoj-public-navigation"), claveSource, claveTarget, "POST", 21, true,
            ),
        )
        val callbacks = RecordingCallbacks {}
        val client = client(AtomicInteger(21), callbacks, authorized = authorized)
        assertEquals(null, interceptOnWorker(client, navigationRequest(claveTarget, true, "POST")))
        assertTrue(callbacks.events.isEmpty())
    }

    @Test
    fun veaInPlaceContinuationStillRequiresProceededSessionAndExactLinkedParameters() {
        val authorized = veaAuthorized()
        val handler = ClientAuthRequestHandler(
            grant = ClientAuthGrant(authorized, 21, checkNotNull(certificateSelectionFingerprint(synthetic.identity))),
            identityProvider = { synthetic.identity },
            currentNavigationEpoch = { 21 },
            clearClientCertPreferences = {},
            clock = clock,
        )
        val continuation = VEA_TARGET.replace(
            "ws235.juntadeandalucia.es/authenticationFacade",
            "ws235-4.juntadeandalucia.es/authenticationFacade/5",
        )
        assertEquals(null, handler.resolveRequestContinuation(continuation))
        val request = RecordingRequest()
        handler.handle(request)
        assertEquals(1, request.proceeds)
        val continued = checkNotNull(handler.resolveRequestContinuation(continuation))
        assertEquals(continuation, continued.target.toASCIIString())
        assertEquals(authorized.target, continued.originalRequestUri)
        assertEquals(null, handler.resolveRequestContinuation(continuation.replace("synthetic-ticket", "other-ticket")))

        val terminal = mutableListOf<String>()
        val client = veaClient(
            epoch = AtomicInteger(21),
            callbacks = RecordingCallbacks {},
            isTerminalReturnUrl = { it.startsWith(VEA_AUTH_FACADE) },
            onTerminalReturnUrl = terminal::add,
            authorized = continued,
        )
        client.onPageStarted(webView, continuation, null)
        val finalUrl = "$VEA_AUTH_FACADE?token=synthetic-token&redirectUrl=synthetic"
        assertEquals(null, client.shouldInterceptRequest(webView, navigationRequest(finalUrl, true)))
        client.onPageStarted(webView, finalUrl, null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(finalUrl), terminal)
    }

    @Test
    fun unicodeInitialTargetIsNotMistakenForPostHandshakeNavigation() {
        val initial = veaAuthorized()
        val host = "xn--bcher-kva.example"
        val origin = dev.junta.firmamobile.profile.ExactOrigin.parse("https://$host")
        val target = URI("https://$host/request?ticket=ok")
        val policy = initial.policy.copy(
            requestOrigins = setOf(origin), requestPath = "/request",
            fixedQueryParameters = emptyMap(), requiredEphemeralQueryParameters = setOf("ticket"),
            returnUrlConstraints = setOf(dev.junta.firmamobile.profile.ClientAuthUrlConstraint(
                origin, "/return", requiredEphemeralQueryParameters = setOf("ticket"),
            )),
        )
        val authorized = initial.copy(target = target, originalRequestUri = target, policy = policy)
        val client = client(AtomicInteger(21), RecordingCallbacks {}, authorized = authorized)
        client.onPageStarted(webView, "https://bücher.example/request?ticket=ok", null)
        val request = RecordingRequest(host)
        client.onReceivedClientCertRequest(webView, request)
        assertEquals(1, request.proceeds)
        assertEquals(0, request.ignores)
        assertEquals(null, client.shouldInterceptRequest(webView, navigationRequest(
            "https://bücher.example/return?ticket=ok", true,
        )))
    }

    @Test
    fun nonHandoffRetirementAdvancesGrantAndRejectsPriorView() {
        val ownership = DedicatedOwnerEpoch()
        ownership.bind(webView)
        val oldEpoch = ownership.advance()
        val oldClient = ownedClient(ownership, webView, oldEpoch)
        ownership.bind(null)
        val newEpoch = ownership.advance()
        val newView = WebView(context)
        ownership.bind(newView)
        val newClient = ownedClient(ownership, newView, newEpoch)

        assertEquals(oldEpoch + 1, newEpoch)
        for (method in listOf("GET", "POST")) {
            val request = navigationRequest(TARGET, true, method)
            assertEquals(403, interceptOnWorker(oldClient, request)?.statusCode)
            assertEquals(403, interceptOnWorker(newClient, request)?.statusCode)
            assertEquals(null, interceptOnWorker(newClient, request, newView))
        }
        val certificate = RecordingRequest()
        newClient.onReceivedClientCertRequest(newView, certificate)
        assertEquals(1, certificate.proceeds)
        assertEquals(0, certificate.ignores)
    }

    @Test
    fun seededInFlightAdmissionCannotCrossOwnerOrEpochTransition() {
        val random = Random(0xB091)
        val replacement = WebView(context)
        repeat(24) {
            val ownership = DedicatedOwnerEpoch()
            ownership.bind(webView)
            val epoch = ownership.advance()
            val client = ownedClient(ownership, webView, epoch)
            val entered = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val method = if (random.nextBoolean()) "GET" else "POST"
            val request = navigationRequest(TARGET, true, method, beforeUrl = {
                entered.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
            })
            val result = AtomicReference<Result<WebResourceResponse?>>()
            val worker = Thread {
                result.set(runCatching { client.shouldInterceptRequest(webView, request) })
            }
            worker.start()
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                when (it % 4) {
                    0 -> ownership.bind(replacement) // handoff, same epoch
                    1 -> ownership.advance() // same view, new epoch
                    2 -> {
                        ownership.bind(null)
                        ownership.advance()
                        ownership.bind(replacement)
                    }
                    else -> {
                        ownership.advance()
                        ownership.bind(replacement)
                    }
                }
            } finally {
                resume.countDown()
                worker.join(5_000)
            }
            assertFalse(worker.isAlive)
            assertEquals(403, checkNotNull(result.get()).getOrThrow()?.statusCode)
            assertEquals(403, interceptOnWorker(client, navigationRequest(TARGET, true, method))?.statusCode)
            val currentView = if (it % 4 == 1) webView else replacement
            val current = checkNotNull(ownership.current(currentView) { true })
            val currentClient = ownedClient(ownership, currentView, current.epoch)
            assertEquals(null, interceptOnWorker(currentClient, navigationRequest(TARGET, true, method), currentView))
        }
    }

    @Test
    fun admittedReturnDoesNotReauthorizeRequestFromPreviousEpoch() {
        val ownership = DedicatedOwnerEpoch()
        ownership.bind(webView)
        val epoch = ownership.advance()
        val callbacks = RecordingCallbacks { ownership.advance() }
        val client = ownedClient(ownership, webView, epoch, callbacks)
        client.onPageStarted(webView, TARGET, null)
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val request = navigationRequest(RETURN, true, "POST", beforeUrl = {
            entered.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
        })
        val result = AtomicReference<Result<WebResourceResponse?>>()
        val worker = Thread {
            result.set(runCatching { client.shouldInterceptRequest(webView, request) })
        }
        worker.start()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            client.onPageStarted(webView, RETURN, null)
            assertEquals(epoch + 1, ownership.current(webView) { true }?.epoch)
            // A fresh request in the admitted successor epoch must still work.
            assertEquals(null, interceptOnWorker(client, navigationRequest(RETURN, true, "GET")))
        } finally {
            resume.countDown()
            worker.join(5_000)
        }
        assertFalse(worker.isAlive)
        assertEquals(403, checkNotNull(result.get()).getOrThrow()?.statusCode)
        assertEquals(null, interceptOnWorker(client, navigationRequest(RETURN, true, "POST")))
        assertFalse(callbacks.events.contains("blocked:INVALID_URL"))
    }

    @Test
    fun queuedOldBlockCannotSuppressNewGenerationBlock() {
        val ownership = DedicatedOwnerEpoch()
        ownership.bind(webView)
        val epoch = ownership.advance()
        val callbacks = RecordingCallbacks { ownership.advance() }
        val client = ownedClient(ownership, webView, epoch, callbacks)
        val blocked = navigationRequest("https://example.org/blocked", true, "POST")
        client.onPageStarted(webView, TARGET, null)
        assertEquals(403, interceptOnWorker(client, blocked)?.statusCode)

        // The first IO notification remains queued while an admitted return advances the epoch.
        client.onPageStarted(webView, RETURN, null)
        assertEquals(403, interceptOnWorker(client, blocked)?.statusCode)
        assertEquals(403, interceptOnWorker(client, blocked)?.statusCode)
        assertFalse(callbacks.events.contains("blocked:INVALID_URL"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, callbacks.events.count { it == "blocked:INVALID_URL" })
    }

    @Test
    fun seededBlockedNotificationsRemainGenerationScoped() {
        val random = Random(0xB092)
        val ownership = DedicatedOwnerEpoch()
        ownership.bind(webView)
        val epoch = ownership.advance()
        val callbacks = RecordingCallbacks { ownership.advance() }
        val client = ownedClient(ownership, webView, epoch, callbacks)
        client.onPageStarted(webView, TARGET, null)
        var notifications = 0
        repeat(12) {
            repeat(random.nextInt(1, 5)) {
                val method = if (random.nextBoolean()) "GET" else "POST"
                val request = navigationRequest("https://example.org/blocked", true, method)
                assertEquals(403, interceptOnWorker(client, request)?.statusCode)
            }
            if (random.nextBoolean() || it == 11) {
                shadowOf(Looper.getMainLooper()).idle()
                notifications++
                assertEquals(notifications, callbacks.events.count { it == "blocked:INVALID_URL" })
            }
            client.onPageStarted(webView, RETURN, null)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(notifications, callbacks.events.count { it == "blocked:INVALID_URL" })
    }

    private fun ownedClient(
        ownership: DedicatedOwnerEpoch,
        owner: WebView,
        epoch: Long,
        callbacks: BrowserNavigationCallbacks = RecordingCallbacks {},
    ): ClientAuthWebViewClient {
        val grant = ClientAuthGrant(authorized(), epoch, checkNotNull(certificateSelectionFingerprint(synthetic.identity)))
        val handler = ClientAuthRequestHandler(
            grant = grant,
            identityProvider = { synthetic.identity },
            currentNavigationEpoch = { ownership.current(owner) { true }?.epoch ?: -1L },
            clearClientCertPreferences = {},
            clock = clock,
        )
        return ClientAuthWebViewClient(grant, handler, callbacks, { candidate ->
            if (candidate === owner) ownership.current(candidate) { true } else null
        })
    }

    private fun interceptOnWorker(
        client: ClientAuthWebViewClient,
        request: WebResourceRequest,
        view: WebView = webView,
    ): WebResourceResponse? {
        val result = AtomicReference<Result<WebResourceResponse?>>()
        val worker = Thread { result.set(runCatching { client.shouldInterceptRequest(view, request) }) }
        worker.start()
        worker.join(5_000)
        assertFalse("interception must return without waiting for UI", worker.isAlive)
        return checkNotNull(result.get()).getOrThrow()
    }

    private fun navigationRequest(
        rawUrl: String,
        isMainFrame: Boolean,
        method: String = "GET",
        isRedirect: Boolean = false,
        beforeUrl: () -> Unit = {},
    ) =
        object : WebResourceRequest {
            override fun getUrl(): Uri {
                beforeUrl()
                return Uri.parse(rawUrl)
            }
            override fun isForMainFrame(): Boolean = isMainFrame
            override fun isRedirect(): Boolean = isRedirect
            override fun hasGesture(): Boolean = true
            override fun getMethod(): String = method
            override fun getRequestHeaders(): Map<String, String> = emptyMap()
        }

    private fun veaClient(
        epoch: AtomicInteger,
        callbacks: BrowserNavigationCallbacks,
        clears: AtomicInteger = AtomicInteger(),
        isTerminalReturnUrl: (String) -> Boolean = { false },
        onTerminalReturnUrl: (String) -> Unit = {},
        owner: WebView = webView,
        isActiveWebView: (WebView) -> Boolean = { true },
        identityProvider: () -> UnlockedIdentity? = { synthetic.identity },
        authorized: AuthorizedClientAuthTarget = veaAuthorized(),
    ): ClientAuthWebViewClient {
        val grant = ClientAuthGrant(authorized, epoch.get().toLong(), checkNotNull(certificateSelectionFingerprint(synthetic.identity)))
        val handler = ClientAuthRequestHandler(
            grant = grant,
            identityProvider = identityProvider,
            currentNavigationEpoch = { epoch.get().toLong() },
            clearClientCertPreferences = { clears.incrementAndGet() },
            clock = clock,
        )
        return ClientAuthWebViewClient(
            grant = grant,
            requestHandler = handler,
            callbacks = callbacks,
            ownerBinding = { candidate ->
                if (candidate === owner && isActiveWebView(candidate)) {
                    DedicatedOwnerBinding(owner, epoch.get().toLong())
                } else null
            },
            isTerminalReturnUrl = isTerminalReturnUrl,
            onTerminalReturnUrl = onTerminalReturnUrl,
        )
    }

    private fun veaAuthorized(): AuthorizedClientAuthTarget {
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        authorizer.observeTopLevelNavigation(VEA_PROFILE, VEA_AUTH_FACADE, VEA_API_LOGIN, 4, true)
        return checkNotNull(
            authorizer.observeTopLevelNavigation(VEA_PROFILE, VEA_AUTH_FACADE, VEA_TARGET, 4, true),
        )
    }

    private fun valladolidClient(
        epoch: AtomicInteger,
        callbacks: BrowserNavigationCallbacks,
        clears: AtomicInteger = AtomicInteger(),
    ): ClientAuthWebViewClient {
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        authorizer.observeTopLevelNavigation(
            VALLADOLID_PROFILE, VALLADOLID_INDEX, VALLADOLID_SOURCE, 4, true,
        )
        authorizer.onTopLevelPageStarted(VALLADOLID_SOURCE, 5)
        val authorized = checkNotNull(
            authorizer.observeTopLevelNavigation(
                VALLADOLID_PROFILE, VALLADOLID_SOURCE, VALLADOLID_TARGET, 5, true,
            ),
        )
        val grant = ClientAuthGrant(authorized, epoch.get().toLong(), checkNotNull(certificateSelectionFingerprint(synthetic.identity)))
        val handler = ClientAuthRequestHandler(
            grant = grant,
            identityProvider = { synthetic.identity },
            currentNavigationEpoch = { epoch.get().toLong() },
            clearClientCertPreferences = { clears.incrementAndGet() },
            clock = clock,
        )
        return ClientAuthWebViewClient(grant, handler, callbacks, { candidate ->
            if (candidate === webView) DedicatedOwnerBinding(webView, epoch.get().toLong()) else null
        })
    }

    private fun client(
        epoch: AtomicInteger,
        callbacks: BrowserNavigationCallbacks,
        clears: AtomicInteger = AtomicInteger(),
        isActiveWebView: (WebView) -> Boolean = { true },
        authorized: AuthorizedClientAuthTarget = authorized(),
        owner: WebView = webView,
    ): ClientAuthWebViewClient {
        val grant = ClientAuthGrant(authorized, epoch.get().toLong(), checkNotNull(certificateSelectionFingerprint(synthetic.identity)))
        val handler = ClientAuthRequestHandler(
            grant = grant,
            identityProvider = { synthetic.identity },
            currentNavigationEpoch = { epoch.get().toLong() },
            clearClientCertPreferences = { clears.incrementAndGet() },
            clock = clock,
        )
        return ClientAuthWebViewClient(
            grant = grant,
            requestHandler = handler,
            callbacks = callbacks,
            ownerBinding = { candidate ->
                if (candidate === owner && isActiveWebView(candidate)) {
                    DedicatedOwnerBinding(owner, epoch.get().toLong())
                } else null
            },
        )
    }

    private fun authorized(): AuthorizedClientAuthTarget {
        val authorizer = ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.qaRegistry)
        authorizer.observeTopLevelNavigation(PROFILE, INDEX, SOURCE, 4, true)
        authorizer.onTopLevelPageStarted(SOURCE, 5)
        return checkNotNull(authorizer.observeTopLevelNavigation(PROFILE, SOURCE, TARGET, 5, true))
    }

    private class RecordingCallbacks(private val onStart: () -> Unit) : BrowserNavigationCallbacks {
        val events = mutableListOf<String>()
        val feedbackEvents = mutableListOf<String>()
        override fun onTopLevelLoadAdmitted(retryUrl: String?, redirect: Boolean) {
            feedbackEvents += "admitted:$retryUrl"
        }
        override fun onTopLevelLoadSettled() {
            feedbackEvents += "settled"
        }
        override fun onTopLevelLoadFailed(error: BrowserErrorCode) {
            feedbackEvents += "failed:${error.name}"
        }
        var blockedOnLooper: Looper? = null
        override fun openExternal(uri: Uri) = Unit
        override fun openOfficialAutoFirma(uri: Uri) = Unit
        override fun onAfirmaRequest(request: AfirmaRequest) = Unit
        override fun onNavigationBlocked(reason: NavigationBlockReason) {
            blockedOnLooper = Looper.myLooper()
            events += "blocked:${reason.name}"
        }
        override fun onBrowserError(error: BrowserErrorCode) {
            events += "error:${error.name}"
        }
        override fun onRenderProcessGone(view: WebView) {
            events += "renderer"
        }
        override fun onTopLevelNavigationStarted(url: String) {
            events += "start"
            onStart()
        }
        override fun onTopLevelUrlChanged(url: String) {
            events += "url"
        }
    }

    private class StoppingWebView(context: Context) : WebView(context) {
        var stops = 0
        override fun stopLoading() {
            stops++
        }
    }

    private class RecordingSafeBrowsingResponse : SafeBrowsingResponse() {
        val backToSafetyReports = mutableListOf<Boolean>()
        var proceeds = 0
        var interstitials = 0
        override fun backToSafety(report: Boolean) { backToSafetyReports += report }
        override fun proceed(report: Boolean) { proceeds++ }
        override fun showInterstitial(allowReporting: Boolean) { interstitials++ }
    }

    private class RecordingRenderProcessGoneDetail : RenderProcessGoneDetail() {
        override fun didCrash(): Boolean = true

        override fun rendererPriorityAtExit(): Int = 0
    }

    private class RecordingRequest(private val host: String = "ws235.juntadeandalucia.es") : ClientCertRequest() {
        var proceeds = 0
        var ignores = 0
        override fun getHost(): String = host
        override fun getPort(): Int = 443
        override fun getKeyTypes(): Array<String> = arrayOf("RSA")
        override fun getPrincipals(): Array<Principal> = emptyArray()
        override fun proceed(privateKey: PrivateKey, chain: Array<X509Certificate>) {
            proceeds++
        }
        override fun ignore() {
            ignores++
        }
        override fun cancel() = Unit
    }

    private companion object {
        val VEA_PROFILE = ProfileId("junta-andalucia-vea-peg")
        const val VEA_AUTH_FACADE = "https://veaja.cloud.juntadeandalucia.es/authFacade"
        const val VEA_API_LOGIN = "https://api-veaja.cloud.juntadeandalucia.es/auth/login?modoAcceso=afirma&codigoProcedimiento=PEG_VEA&comeBackUrl=aHR0cHM6Ly92ZWFqYS5jbG91ZC5qdW50YWRlYW5kYWx1Y2lhLmVzL2F1dGhGYWNhZGU=&redirectUrl=aHR0cHM6Ly92ZWFqYS5jbG91ZC5qdW50YWRlYW5kYWx1Y2lhLmVzL2luaWNpby9wcm9jZWRpbWllbnRvLWRldGFsbGUvUEVHX1ZFQT9pbmljaWFyU29saWNpdHVkPXRydWUmcHJvY2VkdXJlSWQ9MSZ2ZXJzaW9uSWQ9MQ=="
        const val VEA_API_RETURN = "https://api-veaja.cloud.juntadeandalucia.es/auth/returnLogin"
        const val VEA_API_END = "https://api-veaja.cloud.juntadeandalucia.es/auth/endLogin"
        const val VEA_TARGET = "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert&appId=CHIE.VEA&comeBackURL=aHR0cHM6Ly9hcGktdmVhamEuY2xvdWQuanVudGFkZWFuZGFsdWNpYS5lcy9hdXRoL3JldHVybkxvZ2lu&ticketId=synthetic-ticket&webSessionId=synthetic-session"
        val VALLADOLID_PROFILE = ProfileId("diputacion-valladolid-sede")
        const val VALLADOLID_INDEX = "https://www.sede.diputaciondevalladolid.es/tgauth/login"
        const val VALLADOLID_SOURCE = "https://www.sede.diputaciondevalladolid.es/c/portal/cert-login"
        const val VALLADOLID_TARGET =
            "https://www.sede.diputaciondevalladolid.es:21460/c/portal/cert-login"
        val PROFILE = ProfileId("carne-joven-andalucia")
        const val INDEX = "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp"
        const val SOURCE =
            "https://ws104.juntadeandalucia.es/carneJoven/servlet/CallAuthenticationServlet"
        const val RETURN =
            "https://ws104.juntadeandalucia.es/carneJoven/servlet/ReturnAuthenticationServlet"
        const val TARGET =
            "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert&ticketId=synthetic-ticket&appId=IAJ.CARNETJOVEN&webSessionId=synthetic-session&comeBackURL=aHR0cHM6Ly93czEwNC5qdW50YWRlYW5kYWx1Y2lhLmVzL2Nhcm5lSm92ZW4vc2VydmxldC9SZXR1cm5BdXRoZW50aWNhdGlvblNlcnZsZXQ%3D"
    }
}
