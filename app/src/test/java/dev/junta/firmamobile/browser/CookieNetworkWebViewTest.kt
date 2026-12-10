package dev.junta.firmamobile.browser

import android.content.Context
import android.os.Looper
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWebView

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [CookieNetworkWebViewTest.RecordingWebViewShadow::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CookieNetworkWebViewTest {
    @Implements(WebView::class)
    class RecordingWebViewShadow : ShadowWebView() {
        var postUrlCalls = 0
            private set
        var lastPostedUrl: String? = null
            private set

        @Implementation
        protected fun postUrl(url: String, postData: ByteArray?) {
            postUrlCalls++
            lastPostedUrl = url
        }
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun entryPointsGateOnAdmissionAndOnlyPlainLoadUrlSetsRestartUrl() {
        val plain = TrustedJuntaWebView(context)
        try {
            val view: CookieNetworkWebView = plain
            assertFalse(view.hasStartedNetwork)
            assertFalse(view.isCookieRetired)
            assertFalse(view.rendererGone)
            approveCookies(plain)
            assertTrue(view.hasStartedNetwork)
            view.loadUrl(UNRELATED)
            assertEquals(PORTAL, view.url)
            assertEquals(UNRELATED, plain.thirdPartyCookies.restartUrl)
            assertFalse(plain.thirdPartyCookies.enabled)
            assertTrue(plain.thirdPartyCookies.requiresReplacement)
            assertFalse(SessionThirdPartyCookies.admitsNetwork())
        } finally {
            plain.destroy()
            drainCleanup()
        }

        val withHeaders = TrustedJuntaWebView(context)
        try {
            val view: CookieNetworkWebView = withHeaders
            approveCookies(withHeaders)
            val allowedHeaders = mutableMapOf("X-Ok" to "1")
            view.loadUrl(PORTAL_NEXT, allowedHeaders)
            assertEquals(PORTAL_NEXT, shadowOf(view).lastLoadedUrl)
            assertEquals(allowedHeaders, shadowOf(view).lastAdditionalHttpHeaders)
            view.loadUrl(UNRELATED, mutableMapOf("X-Denied" to "1"))
            assertEquals(PORTAL_NEXT, shadowOf(view).lastLoadedUrl)
            assertEquals(allowedHeaders, shadowOf(view).lastAdditionalHttpHeaders)
            assertNull(withHeaders.thirdPartyCookies.restartUrl)
            assertFalse(withHeaders.thirdPartyCookies.enabled)
            assertTrue(withHeaders.thirdPartyCookies.requiresReplacement)
            assertFalse(SessionThirdPartyCookies.admitsNetwork())
        } finally {
            withHeaders.destroy()
            drainCleanup()
        }

        val posted = TrustedJuntaWebView(context)
        try {
            val view: CookieNetworkWebView = posted
            val shadow = Shadow.extract<RecordingWebViewShadow>(view)
            approveCookies(posted)
            view.postUrl(PORTAL_NEXT, "ok=1".toByteArray())
            assertEquals(1, shadow.postUrlCalls)
            assertEquals(PORTAL_NEXT, shadow.lastPostedUrl)
            view.postUrl(UNRELATED, "k=v".toByteArray())
            assertEquals(1, shadow.postUrlCalls)
            assertEquals(PORTAL_NEXT, shadow.lastPostedUrl)
            assertNull(posted.thirdPartyCookies.restartUrl)
            assertFalse(posted.thirdPartyCookies.enabled)
            assertTrue(posted.thirdPartyCookies.requiresReplacement)
            assertFalse(SessionThirdPartyCookies.admitsNetwork())
        } finally {
            posted.destroy()
            drainCleanup()
        }
    }

    @Test
    fun reloadAndGoBackDispatchOnlyBeforeRetirement() {
        val activeReload = TrustedJuntaWebView(context)
        try {
            val view: CookieNetworkWebView = activeReload
            val shadow = shadowOf(view)
            assertEquals(0, shadow.reloadInvocations)
            view.loadUrl(PORTAL)
            view.reload()
            assertEquals(1, shadow.reloadInvocations)
            assertTrue(view.hasStartedNetwork)
            assertTrue(view.blockForCookieRetirement())
            view.reload()
            assertEquals(1, shadow.reloadInvocations)
        } finally {
            activeReload.destroy()
            drainCleanup()
        }

        val activeBack = TrustedJuntaWebView(context)
        try {
            val view: CookieNetworkWebView = activeBack
            val shadow = shadowOf(view)
            view.loadUrl(PORTAL)
            view.loadUrl(PORTAL_NEXT)
            shadow.setCanGoBack(true)
            assertEquals(0, shadow.goBackInvocations)
            view.goBack()
            assertEquals(1, shadow.goBackInvocations)
            assertTrue(view.hasStartedNetwork)
            assertTrue(view.blockForCookieRetirement())
            view.goBack()
            assertEquals(1, shadow.goBackInvocations)
        } finally {
            activeBack.destroy()
            drainCleanup()
        }

        val retired = TrustedJuntaWebView(context)
        try {
            val view: CookieNetworkWebView = retired
            val shadow = Shadow.extract<RecordingWebViewShadow>(view)
            assertTrue(view.blockForCookieRetirement())
            assertTrue(view.isCookieRetired)
            assertTrue(view.settings.blockNetworkLoads)
            assertFalse(view.admitNetwork())
            view.reload()
            view.goBack()
            view.loadUrl(PORTAL)
            view.loadUrl(PORTAL_NEXT, mutableMapOf("X-Blocked" to "1"))
            view.postUrl(PORTAL_NEXT, "k=v".toByteArray())
            assertFalse(view.hasStartedNetwork)
            assertEquals(0, shadow.reloadInvocations)
            assertEquals(0, shadow.goBackInvocations)
            assertEquals(0, shadow.postUrlCalls)
            assertTrue(shadow.lastLoadedUrl.isNullOrEmpty())
        } finally {
            retired.destroy()
            drainCleanup()
        }
    }

    @Test
    fun markRendererGoneSkipsStopAndNetworkBlockWhileRetiringChrome() {
        val backing = TrustedJuntaWebView(context)
        val probe = ProbeCookieNetworkWebView(context, backing, failStopLoading = true)
        try {
            probe.chrome.closeWindow = {}
            probe.markRendererGone()
            assertTrue(probe.rendererGone)
            assertTrue(probe.isCookieRetired)
            assertFalse(probe.admitNetwork())
            assertTrue(probe.blockForCookieRetirement())
            assertFalse(probe.stopLoadingCalled)
            assertFalse(probe.settings.blockNetworkLoads)
            assertNull(probe.chrome.closeWindow)
            assertFalse(probe.chrome.acceptsOwnerCallbacks(probe))
        } finally {
            probe.destroy()
            backing.destroy()
            drainCleanup()
        }
    }

    @Test
    fun blockForCookieRetirementReportsStopFailureAndDestroyRetiresBaseState() {
        val backing = TrustedJuntaWebView(context)
        val failing = ProbeCookieNetworkWebView(context, backing, failStopLoading = true)
        try {
            failing.chrome.closeWindow = {}
            assertFalse(failing.blockForCookieRetirement())
            assertTrue(failing.stopLoadingCalled)
            assertTrue(failing.isCookieRetired)
            assertTrue(failing.settings.blockNetworkLoads)
            assertNull(failing.chrome.closeWindow)
            assertFalse(failing.admitNetwork())
        } finally {
            failing.destroy()
            backing.destroy()
            drainCleanup()
        }

        val backingDestroy = TrustedJuntaWebView(context)
        val destroyed = ProbeCookieNetworkWebView(context, backingDestroy, failStopLoading = false)
        try {
            destroyed.chrome.closeWindow = {}
            assertFalse(destroyed.isCookieRetired)
            destroyed.destroy()
            assertTrue(destroyed.isCookieRetired)
            assertNull(destroyed.chrome.closeWindow)
            assertFalse(destroyed.admitNetwork())
        } finally {
            backingDestroy.destroy()
            drainCleanup()
        }
    }

    @Test
    fun seededLifecycleOperationsPreserveMonotonicRetirementAndNetworkGate() {
        val random = Random(SEED)
        repeat(SEQUENCES) { seq ->
            val backing = TrustedJuntaWebView(context)
            val view: CookieNetworkWebView = backing
            val shadow = Shadow.extract<RecordingWebViewShadow>(view)
            var started = false
            var retired = false
            var gone = false
            var expectedPosts = 0
            var expectedReloads = 0
            var expectedBacks = 0
            try {
                shadow.setCanGoBack(true)
                repeat(random.nextInt(4, 14)) { step ->
                    val target = "https://portal.example/step-$seq-$step"
                    val wasRetired = retired
                    val urlBefore = shadow.lastLoadedUrl
                    val headersBefore = shadow.lastAdditionalHttpHeaders?.toMap()
                    when (random.nextInt(8)) {
                        0 -> {
                            val allowed = view.admitNetwork()
                            assertEquals(!retired, allowed)
                            if (allowed) started = true
                        }
                        1 -> {
                            view.loadUrl(target)
                            if (!retired) {
                                started = true
                                assertEquals(target, shadow.lastLoadedUrl)
                            }
                        }
                        2 -> {
                            val headers = mutableMapOf("X-Step" to step.toString())
                            view.loadUrl(target, headers)
                            if (!retired) {
                                started = true
                                assertEquals(target, shadow.lastLoadedUrl)
                                assertEquals(headers, shadow.lastAdditionalHttpHeaders)
                            }
                        }
                        3 -> {
                            view.postUrl(target, "step=$step".toByteArray())
                            if (!retired) {
                                started = true
                                expectedPosts++
                                assertEquals(target, shadow.lastPostedUrl)
                            }
                        }
                        4 -> {
                            view.reload()
                            if (!retired) {
                                started = true
                                expectedReloads++
                            }
                        }
                        5 -> {
                            view.goBack()
                            if (!retired) {
                                started = true
                                expectedBacks++
                            }
                        }
                        6 -> {
                            view.markRendererGone()
                            gone = true
                            retired = true
                        }
                        else -> {
                            assertTrue(view.blockForCookieRetirement())
                            retired = true
                        }
                    }
                    assertEquals(started, view.hasStartedNetwork)
                    assertEquals(retired, view.isCookieRetired)
                    assertEquals(gone, view.rendererGone)
                    assertEquals(expectedPosts, shadow.postUrlCalls)
                    assertEquals(expectedReloads, shadow.reloadInvocations)
                    assertEquals(expectedBacks, shadow.goBackInvocations)
                    if (wasRetired) {
                        assertEquals(urlBefore, shadow.lastLoadedUrl)
                        assertEquals(headersBefore, shadow.lastAdditionalHttpHeaders?.toMap())
                    }
                }
            } finally {
                backing.destroy()
                drainCleanup()
            }
        }
    }

    private fun approveCookies(view: TrustedJuntaWebView) {
        view.loadUrl(PORTAL)
        val session = view.thirdPartyCookies
        val consent = checkNotNull(session.request(1L))
        session.confirm(consent, 1L)
        assertTrue(session.enabled)
    }

    private fun drainCleanup() {
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(SessionThirdPartyCookies.admitsNetwork())
    }

    private class ProbeCookieNetworkWebView(
        context: Context,
        backing: TrustedJuntaWebView,
        private val failStopLoading: Boolean,
    ) : CookieNetworkWebView(context) {
        override val thirdPartyCookies: SessionThirdPartyCookies = backing.thirdPartyCookies
        override val chrome: JuntaWebChromeClient = JuntaWebChromeClient()
        var stopLoadingCalled: Boolean = false
            private set

        override fun stopLoading() {
            stopLoadingCalled = true
            if (failStopLoading) error("synthetic stopLoading failure")
            super.stopLoading()
        }
    }

    private companion object {
        const val SEED = 13027
        const val SEQUENCES = 64
        const val PORTAL = "https://portal.example/"
        const val PORTAL_NEXT = "https://portal.example/next"
        const val UNRELATED = "https://unrelated.example/"
    }
}
