package dev.junta.firmamobile.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.security.SanitizedLogger
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class JuntaNavigationDispatcherTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val fixedClock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
    private val trackedWebViews = mutableListOf<WebView>()

    @After
    fun tearDown() {
        trackedWebViews.forEach { webView -> runCatching { webView.destroy() } }
        trackedWebViews.clear()
    }

    @Test
    fun navigationRequestModernGetRequiresMainFrameAndCaseInsensitiveGet() {
        assertTrue(navRequest(HTTPS_PAGE, isMainFrame = true, method = "GET").modernGet)
        assertTrue(navRequest(HTTPS_PAGE, isMainFrame = true, method = "get").modernGet)
        assertTrue(navRequest(HTTPS_PAGE, isMainFrame = true, method = "GeT").modernGet)

        assertFalse(navRequest(HTTPS_PAGE, isMainFrame = false, method = "GET").modernGet)
        assertFalse(navRequest(HTTPS_PAGE, isMainFrame = true, method = "POST").modernGet)
        assertFalse(navRequest(HTTPS_PAGE, isMainFrame = true, method = "HEAD").modernGet)
        assertFalse(navRequest(HTTPS_PAGE, isMainFrame = true, method = "").modernGet)
        assertFalse(navRequest(HTTPS_PAGE, isMainFrame = true, method = "GET ").modernGet)
    }

    @Test
    fun allowInWebViewReturnsFalseAndLogsOnlyForMainFrame() {
        val callbacks = RecordingCallbacks()
        val logger = SanitizedLogger(fixedClock)
        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, JuntaNavigationPolicy(null))
        val view = createWebView()

        assertFalse(dispatcher.dispatch(view, navRequest(HTTPS_PAGE, true, "GET"), null, false))
        assertFalse(dispatcher.dispatch(view, navRequest(HTTPS_PAGE, true, "POST"), null, false))
        assertFalse(dispatcher.dispatch(view, navRequest(HTTPS_PAGE, false, "GET"), null, false))

        assertTrue(callbacks.events.isEmpty())
        assertTrue(view.loadedUrls.isEmpty())
        val logs = logger.snapshot()
        assertEquals(2, logs.size)
        assertTrue(logs[0].contains("event=NAVIGATION_ALLOWED") && logs[0].contains("method=GET"))
        assertTrue(logs[0].contains("main_frame=true"))
        assertTrue(logs[1].contains("event=NAVIGATION_ALLOWED") && logs[1].contains("method=POST"))
    }

    @Test
    fun httpsUpgradeLoadsUpgradedUrlAndAdmitsExplicitNavigationOnlyForModernGet() {
        val callbacks = RecordingCallbacks()
        val logger = SanitizedLogger(fixedClock)
        val policy = JuntaNavigationPolicy(null)
        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, policy)
        val view = createWebView()
        view.webViewClient = JuntaWebViewClient(callbacks, logger, policy)

        assertTrue(dispatcher.dispatch(view, navRequest(HTTP_UPGRADEABLE, true, "get"), null, false))
        assertEquals(listOf(HTTPS_UPGRADED), view.loadedUrls)
        assertEquals(listOf("admitted:$HTTPS_UPGRADED:false"), callbacks.events)
        assertTrue(logger.snapshot().single().contains("event=NAVIGATION_ALLOWED"))
        assertTrue(logger.snapshot().single().contains("scheme=https"))
        assertTrue(logger.snapshot().single().contains("method=GET"))

        callbacks.events.clear()
        view.loadedUrls.clear()
        logger.clear()

        assertTrue(dispatcher.dispatch(view, navRequest(HTTP_UPGRADEABLE, true, "POST"), null, false))
        assertTrue(view.loadedUrls.isEmpty())
        assertEquals(listOf("blocked:INSECURE_HTTP"), callbacks.events)
        assertTrue(logger.snapshot().single().contains("event=NAVIGATION_BLOCKED"))
        assertTrue(logger.snapshot().single().contains("reason=INSECURE_HTTP"))
        assertTrue(logger.snapshot().single().contains("main_frame=true"))

        callbacks.events.clear()
        logger.clear()

        assertTrue(dispatcher.dispatch(view, navRequest(HTTP_UPGRADEABLE, false, "GET"), null, false))
        assertTrue(view.loadedUrls.isEmpty())
        assertTrue(callbacks.events.isEmpty())
        assertTrue(logger.snapshot().single().contains("event=NAVIGATION_BLOCKED"))
        assertTrue(logger.snapshot().single().contains("reason=INSECURE_HTTP"))
        assertTrue(logger.snapshot().single().contains("main_frame=false"))
    }

    @Test
    fun officialAutoFirmaOpensOnlyWhenModernGetAndUnifiedAdmissionNotRequired() {
        val callbacks = RecordingCallbacks()
        val logger = SanitizedLogger(fixedClock)
        val policy = JuntaNavigationPolicy(ProfileId("seguridad-social-sede-autofirma"))
        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, policy)
        val view = createWebView()

        assertTrue(
            dispatcher.dispatch(
                view = view,
                request = navRequest(AFIRMA_SIGN_URI, true, "GET"),
                currentUrl = SEGURIDAD_SOCIAL_SOURCE,
                requireUnifiedNativeAdmission = false,
            ),
        )
        assertEquals(listOf("official-autofirma:sign"), callbacks.events)
        assertTrue(logger.snapshot().single().contains("event=EXTERNAL_NAVIGATION"))

        val blockedCases = listOf(
            Triple(true, "GET", true),
            Triple(true, "POST", false),
            Triple(false, "GET", false),
        )
        for ((mainFrame, method, unified) in blockedCases) {
            callbacks.events.clear()
            logger.clear()
            assertTrue(
                dispatcher.dispatch(
                    view = view,
                    request = navRequest(AFIRMA_SIGN_URI, mainFrame, method),
                    currentUrl = SEGURIDAD_SOCIAL_SOURCE,
                    requireUnifiedNativeAdmission = unified,
                ),
            )
            assertTrue("mainFrame=$mainFrame method=$method unified=$unified", callbacks.events.isEmpty())
            val record = logger.snapshot().single()
            assertTrue(record.contains("event=NAVIGATION_BLOCKED"))
            assertTrue(record.contains("reason=UNSUPPORTED_EXTERNAL_INTENT"))
            assertTrue(record.contains("main_frame=$mainFrame"))
        }
    }

    @Test
    fun legacyAfirmaDispatchesOnlyForMainFrameWithoutUnifiedAdmission() {
        val callbacks = RecordingCallbacks()
        val logger = SanitizedLogger(fixedClock)
        val policy = JuntaNavigationPolicy(ProfileId("junta-andalucia"))
        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, policy)
        val view = createWebView()

        for (method in listOf("GET", "POST")) {
            callbacks.events.clear()
            logger.clear()
            assertTrue(
                dispatcher.dispatch(
                    view = view,
                    request = navRequest(AFIRMA_SIGN_URI, true, method),
                    currentUrl = JUNTA_TRUSTED_PAGE,
                    requireUnifiedNativeAdmission = false,
                ),
            )
            assertEquals(listOf("afirma:${AfirmaOperation.SIGN.wireName}"), callbacks.events)
            assertTrue(logger.snapshot().single().contains("event=AFIRMA_REQUEST_OBSERVED"))
        }

        val blockedCases = listOf(
            Triple(true, "GET", true),
            Triple(false, "GET", false),
            Triple(false, "POST", true),
        )
        for ((mainFrame, method, unified) in blockedCases) {
            callbacks.events.clear()
            logger.clear()
            assertTrue(
                dispatcher.dispatch(
                    view = view,
                    request = navRequest(AFIRMA_SIGN_URI, mainFrame, method),
                    currentUrl = JUNTA_TRUSTED_PAGE,
                    requireUnifiedNativeAdmission = unified,
                ),
            )
            assertTrue(callbacks.events.isEmpty())
            val record = logger.snapshot().single()
            assertTrue(record.contains("event=NAVIGATION_BLOCKED"))
            assertTrue(record.contains("reason=UNTRUSTED_AFIRMA_ORIGIN"))
            assertTrue(record.contains("main_frame=false"))
        }
    }

    @Test
    fun blockedNavigationLogsPlayStoreFallbackDistinctlyAndNotifiesOnlyMainFrame() {
        val callbacks = RecordingCallbacks()
        val logger = SanitizedLogger(fixedClock)
        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, JuntaNavigationPolicy(null))
        val view = createWebView()

        assertTrue(dispatcher.dispatch(view, navRequest(PLAY_STORE_URI, true, "GET"), HTTPS_PAGE, false))
        assertEquals(listOf("blocked:PLAY_STORE_FALLBACK"), callbacks.events)
        assertTrue(logger.snapshot().single().contains("event=PLAY_STORE_FALLBACK_INTERCEPTED"))
        assertTrue(logger.snapshot().single().contains("reason=PLAY_STORE_FALLBACK"))

        callbacks.events.clear()
        logger.clear()
        assertTrue(dispatcher.dispatch(view, navRequest(PLAY_STORE_URI, false, "GET"), HTTPS_PAGE, false))
        assertTrue(callbacks.events.isEmpty())
        assertTrue(logger.snapshot().single().contains("event=PLAY_STORE_FALLBACK_INTERCEPTED"))
        assertTrue(logger.snapshot().single().contains("main_frame=false"))

        callbacks.events.clear()
        logger.clear()
        assertTrue(dispatcher.dispatch(view, navRequest("javascript:alert(1)", true, "GET"), HTTPS_PAGE, false))
        assertEquals(listOf("blocked:UNSUPPORTED_SCHEME"), callbacks.events)
        assertTrue(logger.snapshot().single().contains("event=NAVIGATION_BLOCKED"))
        assertTrue(logger.snapshot().single().contains("reason=UNSUPPORTED_SCHEME"))

        callbacks.events.clear()
        logger.clear()
        assertTrue(dispatcher.dispatch(view, navRequest("javascript:alert(1)", false, "GET"), HTTPS_PAGE, false))
        assertTrue(callbacks.events.isEmpty())
        assertTrue(logger.snapshot().single().contains("event=NAVIGATION_BLOCKED"))
        assertTrue(logger.snapshot().single().contains("main_frame=false"))
    }

    @Test
    fun externalNavigationHandlerRequiresModernGetAndBlocksNonGetOrSubframe() {
        val callbacks = RecordingCallbacks()
        val logger = SanitizedLogger(fixedClock)
        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, JuntaNavigationPolicy(null))
        val method = JuntaNavigationDispatcher::class.java.getDeclaredMethod(
            "handleExternalNavigation",
            NavigationRequest::class.java,
            Uri::class.java,
        ).apply { isAccessible = true }
        val targetUri = Uri.parse("https://external.example/open")

        assertEquals(true, method.invoke(dispatcher, navRequest(targetUri.toString(), true, "GET"), targetUri))
        assertEquals(listOf("external:external.example"), callbacks.events)
        assertTrue(logger.snapshot().single().contains("event=EXTERNAL_NAVIGATION"))

        for ((mainFrame, httpMethod) in listOf(true to "POST", false to "GET")) {
            callbacks.events.clear()
            logger.clear()
            assertEquals(
                true,
                method.invoke(dispatcher, navRequest(targetUri.toString(), mainFrame, httpMethod), targetUri),
            )
            assertTrue(callbacks.events.isEmpty())
            val record = logger.snapshot().single()
            assertTrue(record.contains("event=NAVIGATION_BLOCKED"))
            assertTrue(record.contains("reason=UNTRUSTED_EXTERNAL_NAVIGATION"))
            assertTrue(record.contains("main_frame=false"))
        }
    }

    @Test
    fun seededPropertyRandom13023EnforcesDispatcherInvariantsAcrossModesAndMethods() {
        val random = Random(13023)
        val methods = listOf("GET", "get", "POST", "HEAD", "PUT")
        val publicPolicy = JuntaNavigationPolicy(null)
        val juntaPolicy = JuntaNavigationPolicy(ProfileId("junta-andalucia"))
        val ssPolicy = JuntaNavigationPolicy(ProfileId("seguridad-social-sede-autofirma"))

        repeat(80) { step ->
            val isMainFrame = random.nextBoolean()
            val httpMethod = methods[random.nextInt(methods.size)]
            val hasGesture = random.nextBoolean()
            val isRedirect = random.nextBoolean()
            val requireUnified = random.nextBoolean()
            val modernGet = isMainFrame && httpMethod.equals("GET", ignoreCase = true)
            val callbacks = RecordingCallbacks()
            val logger = SanitizedLogger(fixedClock)
            val view = RecordingLoadWebView(context)
            try {
                when (step % 6) {
                    0 -> {
                        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, publicPolicy)
                        val url = "https://public$step.example/doc"
                        val req = NavigationRequest(url, isMainFrame, httpMethod, hasGesture, isRedirect, null)
                        assertFalse(dispatcher.dispatch(view, req, null, requireUnified))
                        assertTrue(callbacks.events.isEmpty())
                        assertEquals(if (isMainFrame) 1 else 0, logger.snapshot().size)
                    }
                    1 -> {
                        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, publicPolicy)
                        val url = "http://public$step.example/form"
                        val req = NavigationRequest(url, isMainFrame, httpMethod, hasGesture, isRedirect, null)
                        assertTrue(dispatcher.dispatch(view, req, null, requireUnified))
                        if (modernGet) {
                            assertEquals(listOf("https://public$step.example/form"), view.loadedUrls)
                            assertTrue(callbacks.events.isEmpty())
                            assertTrue(logger.snapshot().single().contains("event=NAVIGATION_ALLOWED"))
                        } else {
                            assertTrue(view.loadedUrls.isEmpty())
                            assertEquals(
                                if (isMainFrame) listOf("blocked:INSECURE_HTTP") else emptyList(),
                                callbacks.events,
                            )
                            assertTrue(logger.snapshot().single().contains("reason=INSECURE_HTTP"))
                        }
                    }
                    2 -> {
                        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, ssPolicy)
                        val req = NavigationRequest(
                            AFIRMA_SIGN_URI,
                            isMainFrame,
                            httpMethod,
                            hasGesture,
                            isRedirect,
                            null,
                        )
                        assertTrue(dispatcher.dispatch(view, req, SEGURIDAD_SOCIAL_SOURCE, requireUnified))
                        if (!requireUnified && modernGet) {
                            assertEquals(listOf("official-autofirma:sign"), callbacks.events)
                            assertTrue(logger.snapshot().single().contains("event=EXTERNAL_NAVIGATION"))
                        } else {
                            assertTrue(callbacks.events.isEmpty())
                            assertTrue(logger.snapshot().single().contains("reason=UNSUPPORTED_EXTERNAL_INTENT"))
                        }
                    }
                    3 -> {
                        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, juntaPolicy)
                        val req = NavigationRequest(
                            AFIRMA_SIGN_URI,
                            isMainFrame,
                            httpMethod,
                            hasGesture,
                            isRedirect,
                            null,
                        )
                        assertTrue(dispatcher.dispatch(view, req, JUNTA_TRUSTED_PAGE, requireUnified))
                        if (!requireUnified && isMainFrame) {
                            assertEquals(listOf("afirma:sign"), callbacks.events)
                            assertTrue(logger.snapshot().single().contains("event=AFIRMA_REQUEST_OBSERVED"))
                        } else {
                            assertTrue(callbacks.events.isEmpty())
                            val record = logger.snapshot().single()
                            assertTrue(record.contains("reason=UNTRUSTED_AFIRMA_ORIGIN"))
                            assertTrue(record.contains("main_frame=false"))
                        }
                    }
                    4 -> {
                        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, publicPolicy)
                        val req = NavigationRequest(
                            PLAY_STORE_URI,
                            isMainFrame,
                            httpMethod,
                            hasGesture,
                            isRedirect,
                            null,
                        )
                        assertTrue(dispatcher.dispatch(view, req, HTTPS_PAGE, requireUnified))
                        assertEquals(
                            if (isMainFrame) listOf("blocked:PLAY_STORE_FALLBACK") else emptyList(),
                            callbacks.events,
                        )
                        assertTrue(logger.snapshot().single().contains("event=PLAY_STORE_FALLBACK_INTERCEPTED"))
                    }
                    else -> {
                        val dispatcher = JuntaNavigationDispatcher(callbacks, logger, publicPolicy)
                        val req = NavigationRequest(
                            "file:///etc/hosts$step",
                            isMainFrame,
                            httpMethod,
                            hasGesture,
                            isRedirect,
                            null,
                        )
                        assertTrue(dispatcher.dispatch(view, req, HTTPS_PAGE, requireUnified))
                        assertEquals(
                            if (isMainFrame) listOf("blocked:UNSUPPORTED_SCHEME") else emptyList(),
                            callbacks.events,
                        )
                        assertTrue(logger.snapshot().single().contains("event=NAVIGATION_BLOCKED"))
                    }
                }
            } finally {
                view.destroy()
            }
        }
    }

    private fun createWebView(): RecordingLoadWebView =
        RecordingLoadWebView(context).also { trackedWebViews += it }

    private fun navRequest(
        targetUrl: String,
        isMainFrame: Boolean,
        method: String,
    ): NavigationRequest = NavigationRequest(
        targetUrl = targetUrl,
        isModernMainFrame = isMainFrame,
        method = method,
        hasUserGesture = true,
        isRedirect = false,
        observation = null,
    )

    private class RecordingLoadWebView(context: Context) : WebView(context) {
        val loadedUrls = mutableListOf<String>()

        override fun loadUrl(url: String) {
            loadedUrls += url
            super.loadUrl(url)
        }
    }

    private class RecordingCallbacks : BrowserNavigationCallbacks {
        val events = mutableListOf<String>()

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

        override fun onBrowserError(error: BrowserErrorCode) {
            events += "error:${error.name}"
        }

        override fun onTopLevelLoadAdmitted(retryUrl: String?, redirect: Boolean) {
            events += "admitted:$retryUrl:$redirect"
        }
    }

    private companion object {
        const val HTTPS_PAGE = "https://public.example/tramite"
        const val HTTP_UPGRADEABLE = "http://public.example/form?q=1"
        const val HTTPS_UPGRADED = "https://public.example/form?q=1"
        const val AFIRMA_SIGN_URI = "afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj"
        const val PLAY_STORE_URI = "market://details?id=es.gob.afirma"
        const val JUNTA_TRUSTED_PAGE =
            "https://www.juntadeandalucia.es/empleoformacionytrabajoautonomo/ovorion/"
        const val SEGURIDAD_SOCIAL_SOURCE =
            "https://sede.seg-social.gob.es/wps/myportal/sede/!ut/p/z1/portal-state/" +
                "?A=&N3=&idApp=826" +
                "&idContenido=a061f401-c3ed-426e-9428-82bd9198c223" +
                "&idPagina=com.ss.sede.RegistroElectronicoDeApoderamiento"
    }
}
