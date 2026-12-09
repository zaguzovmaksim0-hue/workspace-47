package dev.junta.firmamobile.browser

import android.content.Context
import android.net.Uri
import android.os.Message
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class TrustedJuntaWebViewTest {
    @Test
    fun appliesHardenedSettingsAndEnablesFirstPartyWebFunctionality() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val webView = TrustedJuntaWebView(context)
        val settings = webView.settings

        assertTrue(settings.javaScriptEnabled)
        assertTrue(settings.domStorageEnabled)
        assertTrue(settings.mediaPlaybackRequiresUserGesture)
        assertFalse(settings.allowFileAccess)
        assertFalse(settings.allowContentAccess)
        assertFalse(settings.allowFileAccessFromFileURLs)
        assertFalse(settings.allowUniversalAccessFromFileURLs)
        assertFalse(settings.javaScriptCanOpenWindowsAutomatically)
        assertFalse(settings.supportMultipleWindows())
        assertTrue(settings.mixedContentMode == WebSettings.MIXED_CONTENT_NEVER_ALLOW)
        assertTrue(settings.useWideViewPort)
        assertTrue(settings.loadWithOverviewMode)

        val cookieManager = CookieManager.getInstance()
        assertTrue(cookieManager.acceptCookie())
        assertFalse(cookieManager.acceptThirdPartyCookies(webView))
        assertTrue(webView.webChromeClient is JuntaWebChromeClient)

        webView.destroy()
    }

    @Test
    fun scriptedWindowsRequireAnExplicitHostOptInAndAreDisabledWhenDetached() {
        val webView = TrustedJuntaWebView(ApplicationProvider.getApplicationContext<Context>())
        webView.setPopupListeners(create = { _, _, _, _ -> false }, close = null)
        assertTrue(webView.settings.supportMultipleWindows())
        assertFalse(webView.settings.javaScriptCanOpenWindowsAutomatically)

        webView.setPopupListeners(create = { _, _, _, _ -> false }, close = null, allowScriptedWindows = true)
        assertTrue(webView.settings.supportMultipleWindows())
        assertTrue(webView.settings.javaScriptCanOpenWindowsAutomatically)

        webView.setPopupListeners(create = null, close = null, allowScriptedWindows = true)
        assertFalse(webView.settings.supportMultipleWindows())
        assertFalse(webView.settings.javaScriptCanOpenWindowsAutomatically)
        webView.destroy()
    }

    @Test
    fun reportsBoundedPageProgressWithoutReplacingTheHardenedChromeClient() {
        val webView = TrustedJuntaWebView(ApplicationProvider.getApplicationContext<Context>())
        var progress = -1
        webView.setPageProgressListener { progress = it }

        checkNotNull(webView.webChromeClient).onProgressChanged(webView, 42)

        assertEquals(42, progress)
        assertTrue(webView.webChromeClient is JuntaWebChromeClient)
        webView.destroy()
    }
    @Test
    fun lateChromeEventsAfterDestroyCannotReachOwnerOrRebind() {
        val view = TrustedJuntaWebView(ApplicationProvider.getApplicationContext<Context>())
        val scenario = RetirementScenario(view)
        try {
            scenario.bind()
            scenario.route(0, 42)
            scenario.route(1, 1)
            view.destroy()
            scenario.active = false
            scenario.bind()
            scenario.assertRetired()
            scenario.route(0, 75)
            scenario.route(1, 1)
            scenario.route(2, 1)
            scenario.route(3, 0)
            view.destroy()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun cookieRetirementClearsChromeBeforeDestroyOrLateEvents() {
        val view = TrustedJuntaWebView(ApplicationProvider.getApplicationContext<Context>())
        val scenario = RetirementScenario(view)
        try {
            scenario.bind()
            scenario.route(0, 42)
            scenario.route(1, 1)
            assertTrue(view.blockForCookieRetirement())
            assertFalse(view.nativeDestroyed)
            scenario.active = false
            scenario.assertRetired()
            scenario.route(0, 75)
            scenario.route(1, 1)
            scenario.route(2, 1)
            scenario.route(3, 0)
            assertTrue(view.blockForCookieRetirement())
            scenario.assertRetired()
            view.destroy()
            scenario.assertRetired()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun seededChromeLifecycleRoutingMatchesReferenceAcross400Sequences() {
        val random = Random(2705)
        repeat(400) { sequence ->
            val view = TrustedJuntaWebView(ApplicationProvider.getApplicationContext<Context>())
            val scenario = RetirementScenario(view)
            try {
                scenario.bind()
                repeat(random.nextInt(1, 9)) {
                    scenario.route(random.nextInt(5), random.nextInt(-25, 126))
                }
                scenario.retire((sequence + random.nextInt(8)) % 8)
                scenario.assertRetired()
                repeat(random.nextInt(3, 12)) {
                    scenario.route(random.nextInt(5), random.nextInt(-25, 126))
                }
                view.destroy()
                view.destroy()
                scenario.assertRetired()
            } finally {
                scenario.close()
            }
        }
    }

    private class RetirementScenario(private val view: TrustedJuntaWebView) {
        private val chrome = view.webChromeClient as JuntaWebChromeClient
        private val params = retirementChooserParams()
        private val message = Message.obtain()
        private val calls = mutableListOf<String>()
        private var replies = 0
        private val callback = ValueCallback<Array<Uri>> { replies++ }
        private var generation = 0
        private var accept = false
        var active = true

        fun bind() {
            generation++
            accept = generation % 2 != 0
            val owner = generation
            val accepted = accept
            view.setPageProgressListener { calls.add("progress:$owner:$it") }
            view.setFileChooserListener { actual, reply, actualParams ->
                assertTrue(actual === view && reply === callback && actualParams === params)
                calls.add("chooser:$owner")
                accepted
            }
            view.setPopupListeners(
                create = { actual, _, _, msg ->
                    assertTrue(actual === view && msg === message)
                    calls.add("create:$owner")
                    accepted
                },
                close = { calls.add("close:$owner") },
            )
            view.popupBlockListener = { _, _ -> calls.add("blocked:$owner") }
        }

        fun route(event: Int, progress: Int) {
            calls.clear()
            val expected = if (active) when (event) {
                0 -> listOf("progress:$generation:${progress.coerceIn(0, 100)}")
                1 -> listOf("chooser:$generation")
                2 -> listOf("create:$generation")
                3 -> listOf("close:$generation")
                else -> emptyList()
            } else emptyList()
            when (event) {
                0 -> chrome.onProgressChanged(view, progress)
                1 -> assertEquals(active && accept, chrome.onShowFileChooser(view, callback, params))
                2 -> assertEquals(active && accept, chrome.onCreateWindow(view, false, false, message))
                3 -> chrome.onCloseWindow(view)
                else -> bind()
            }
            assertEquals(expected, calls)
            assertEquals(0, replies)
        }

        fun retire(mode: Int) {
            when (mode) {
                0 -> assertTrue(view.beginNativeRelease())
                1 -> view.destroy()
                2 -> rendererLoss()
                3 -> cookieCleanup()
                4 -> retireDuringProgress()
                5 -> retireDuringChooser()
                6 -> {
                    view.markRendererGone()
                    active = false
                    route(1, 0)
                }
                else -> {
                    assertTrue(view.blockForCookieRetirement())
                    assertFalse(view.nativeDestroyed)
                    active = false
                    assertRetired()
                    route(0, 100)
                }
            }
            active = false
            assertRetired()
            view.beginNativeRelease()
            assertFalse(view.beginNativeRelease())
        }

        private fun rendererLoss() {
            view.setWebViewClient(object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    assertNull(chrome.fileChooser)
                    assertNull(chrome.createWindow)
                    return true
                }
            })
            val detail = object : RenderProcessGoneDetail() {
                override fun didCrash() = true
                override fun rendererPriorityAtExit() = 0
            }
            assertTrue(checkNotNull(view.webViewClient).onRenderProcessGone(view, detail))
        }

        private fun cookieCleanup() {
            view.onCookieCleanupRetired = {
                assertNull(chrome.fileChooser)
                assertFalse(chrome.onShowFileChooser(view, callback, params))
            }
            assertTrue(view.destroyForCookieCleanup())
        }

        private fun retireDuringProgress() {
            var count = 0
            view.setPageProgressListener {
                count++
                view.beginNativeRelease()
                chrome.onProgressChanged(view, 20)
                assertFalse(chrome.onShowFileChooser(view, callback, params))
            }
            chrome.onProgressChanged(view, 10)
            assertEquals(1, count)
        }

        private fun retireDuringChooser() {
            var count = 0
            view.setFileChooserListener { _, _, _ ->
                count++
                view.beginNativeRelease()
                assertFalse(chrome.onShowFileChooser(view, callback, params))
                true
            }
            assertTrue(chrome.onShowFileChooser(view, callback, params))
            assertEquals(1, count)
        }

        fun assertRetired() {
            assertNull(chrome.fileChooser)
            assertNull(chrome.createWindow)
            assertNull(chrome.closeWindow)
            calls.clear()
            chrome.progressListener(55)
            chrome.onPopupBlocked(view, null)
            assertTrue(calls.isEmpty())
            assertEquals(0, replies)
        }

        fun close() {
            view.destroy()
            message.recycle()
        }
    }

    @Test
    fun desktopModeRestoresDefaultAndDoesNotChangeSecuritySettings() {
        val webView = TrustedJuntaWebView(ApplicationProvider.getApplicationContext<Context>())
        try {
            val original = webView.settings.userAgentString.orEmpty()
            webView.setDesktopSite(true)
            assertEquals(BrowserUserAgentPolicy.desktop(original), webView.settings.userAgentString)
            assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, webView.settings.mixedContentMode)
            assertFalse(webView.settings.allowFileAccess)
            assertFalse(webView.settings.allowContentAccess)
            assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(webView))
            webView.setDesktopSite(false)
            assertEquals(original, webView.settings.userAgentString)
        } finally {
            webView.destroy()
        }
    }
}
