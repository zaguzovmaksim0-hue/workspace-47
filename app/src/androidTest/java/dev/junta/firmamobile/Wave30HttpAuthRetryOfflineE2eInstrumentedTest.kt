package dev.junta.firmamobile

import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.view.inspector.WindowInspector
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withTagValue
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.browser.HttpAuthReply
import dev.junta.firmamobile.browser.HttpAuthWebViewClient
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.hamcrest.Matchers.`is`
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Native dialog and WebView history; both challenges are synthetic adapter replies. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave30HttpAuthRetryOfflineE2eInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun cancelRetryAndReturnAtNormalFont() = withCompactDisplay(1f)

    @Test
    fun cancelRetryAndReturnAtDoubleFont() = withCompactDisplay(2f)

    private fun withCompactDisplay(scale: Float) {
        val originalScale = shell("settings get system font_scale")
        val originalSize = displayOverride("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = displayOverride("wm density", "Override density", Regex("[0-9]+"))
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            shell("settings put system font_scale $scale")
            assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
            waitUntil("Compact system configuration") {
                val configuration = instrumentation.targetContext.resources.configuration
                configuration.fontScale == scale && configuration.screenWidthDp == 320
            }
            exercise(scale)
        } finally {
            try {
                shell(if (originalScale == "null") "settings delete system font_scale"
                    else "settings put system font_scale $originalScale")
            } finally {
                try {
                    shell("wm size ${originalSize ?: "reset"}")
                } finally {
                    shell("wm density ${originalDensity ?: "reset"}")
                }
            }
            assertEquals(originalScale, shell("settings get system font_scale"))
            assertEquals(originalSize, displayOverride("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals(originalDensity, displayOverride("wm density", "Override density", Regex("[0-9]+")))
        }
    }

    private fun exercise(scale: Float) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val fixture = Fixture()
            try {
                scenario.onActivity { activity ->
                    assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                    assertEquals(320, activity.resources.configuration.screenWidthDp)
                    fixture.attach(activity)
                }
                // WebView registration may start persisted cookie recovery; wait before the first loadUrl.
                awaitCookieCleanup(scenario)
                waitUntil("Attached and focused WebView") {
                    var ready = false
                    scenario.onActivity {
                        val web = fixture.web()
                        ready = web.isAttachedToWindow && web.hasWindowFocus() && web.width > 0 && web.height > 0
                    }
                    ready
                }
                scenario.onActivity { fixture.navigate(FIRST) }
                awaitPage(scenario, fixture, FIRST)
                val cancelled = Reply()
                val confirmed = Reply()
                cancelFirst(scenario, fixture, cancelled)
                awaitPage(scenario, fixture, FIRST)
                retry(scenario, fixture, cancelled, confirmed)
                awaitPage(scenario, fixture, FIRST)
                navigateAndReturn(scenario, fixture)
                scenario.onActivity {
                    cancelled.assertCancelled()
                    confirmed.assertConfirmed()
                }
                assertNoPrompt()
            } finally {
                scenario.onActivity { fixture.close() }
            }
        }
    }

    private fun awaitCookieCleanup(scenario: ActivityScenario<ComponentActivity>) {
        val done = CountDownLatch(1)
        val success = AtomicBoolean()
        scenario.onActivity {
            SessionThirdPartyCookies.afterCleanup {
                success.set(it)
                done.countDown()
            }
        }
        assertTrue("Cookie cleanup timed out", done.await(TIMEOUT, TimeUnit.MILLISECONDS))
        assertTrue("Cookie cleanup failed", success.get())
        assertTrue("Network admission remains closed", SessionThirdPartyCookies.admitsNetwork())
    }

    private fun cancelFirst(scenario: ActivityScenario<ComponentActivity>, fixture: Fixture, reply: Reply) {
        scenario.onActivity { fixture.challenge(reply) }
        enter(USER, OLD_USER)
        enter(PASSWORD, OLD_PASSWORD)
        scenario.onActivity { reply.assertUntouched() }
        action(scenario, R.string.http_auth_cancel)
        scenario.onActivity { reply.assertCancelled() }
    }

    private fun retry(
        scenario: ActivityScenario<ComponentActivity>,
        fixture: Fixture,
        cancelled: Reply,
        confirmed: Reply,
    ) {
        assertNoPrompt()
        // Same host and realm: a distinct reply must not inherit either credential.
        scenario.onActivity { fixture.challenge(confirmed) }
        assertField(USER, "")
        assertField(PASSWORD, "")
        enter(USER, NEW_USER)
        enter(PASSWORD, NEW_PASSWORD)
        scenario.onActivity {
            cancelled.assertCancelled()
            confirmed.assertUntouched()
        }
        action(scenario, R.string.http_auth_confirm)
        scenario.onActivity {
            cancelled.assertCancelled()
            confirmed.assertConfirmed()
        }
    }

    private fun navigateAndReturn(scenario: ActivityScenario<ComponentActivity>, fixture: Fixture) {
        assertNoPrompt()
        scenario.onActivity { fixture.navigate(NEXT) }
        awaitPage(scenario, fixture, NEXT)
        assertNoPrompt()
        scenario.onActivity { assertTrue("Expected real WebView history", fixture.web().canGoBack()) }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        awaitPage(scenario, fixture, FIRST)
        scenario.onActivity {
            assertEquals(1, fixture.backActions)
            assertTrue("Expected next page in forward history", fixture.web().canGoForward())
        }
    }

    private fun enter(tag: String, value: String) {
        field(tag).perform(scrollTo(), replaceText(value))
        assertField(tag, value)
    }

    private fun assertField(tag: String, expected: String) {
        field(tag).check { view, missing ->
            if (missing != null) throw missing
            assertEquals(expected, (view as EditText).text.toString())
        }
    }

    private fun field(tag: String) = onView(withTagValue(`is`<Any>(tag))).inRoot(isDialog())

    private fun action(scenario: ActivityScenario<ComponentActivity>, resource: Int) {
        lateinit var label: String
        scenario.onActivity { label = it.getString(resource) }
        // The last credential field may still own the IME at 200% font scale.
        // Dismiss only the keyboard, then exercise the actual native button.
        field(PASSWORD).perform(closeSoftKeyboard())
        var diagnostic = "uninspected"
        waitUntil({ "IME hidden and dialog action visible ($diagnostic)" }) {
            var ready = false
            scenario.onActivity { activity ->
                val state = inspectDialogAction(activity, label)
                diagnostic = state.diagnostic
                ready = state.ready
            }
            ready
        }
        onView(withText(label)).inRoot(isDialog()).perform(click())
    }

    private fun inspectDialogAction(activity: ComponentActivity, label: String): DialogActionState {
        val dialog = WindowInspector.getGlobalWindowViews().singleOrNull {
            it !== activity.window.decorView && it.isShown && it.hasWindowFocus()
        }
        val imeVisible = dialog?.rootWindowInsets?.isVisible(WindowInsets.Type.ime())
        return when {
            dialog == null -> DialogActionState(false, "no focused dialog window")
            imeVisible != false -> {
                if (imeVisible == true) hideDialogIme(activity, dialog)
                DialogActionState(false, "imeVisible=$imeVisible")
            }
            else -> inspectDialogButton(dialog, label)
        }
    }

    private fun hideDialogIme(activity: ComponentActivity, dialog: View) {
        dialog.windowInsetsController?.hide(WindowInsets.Type.ime())
        val token = dialog.findFocus()?.windowToken ?: dialog.windowToken
        activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(token, 0)
    }

    private fun inspectDialogButton(dialog: View, label: String): DialogActionState {
        val matches = ArrayList<View>()
        dialog.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT)
        val button = matches.singleOrNull { it is Button && it.text?.toString() == label }
            ?: return DialogActionState(false, "button='$label' matches=${matches.size}")
        val area = button.width.toLong() * button.height.toLong()
        val visible = Rect()
        val hasVisibleRect = button.isShown && area > 0L && button.getGlobalVisibleRect(visible)
        val visibleArea = if (hasVisibleRect) visible.width().toLong() * visible.height().toLong() else 0L
        return if (hasVisibleRect && visibleArea * 10L >= area * 9L) {
            DialogActionState(true, "ready")
        } else {
            val scrolled = button.requestRectangleOnScreen(Rect(0, 0, button.width, button.height), true)
            val parent = button.parent as? View
            DialogActionState(
                false,
                "shown=${button.isShown} size=${button.width}x${button.height} visible=$visible " +
                    "scrolled=$scrolled parent=${parent?.javaClass?.simpleName}:${parent?.width}x${parent?.height}",
            )
        }
    }

    private data class DialogActionState(val ready: Boolean, val diagnostic: String)

    private fun assertNoPrompt() {
        // Called only after the underlying WebView has regained window focus.
        onView(withTagValue(`is`<Any>(USER))).check(doesNotExist())
        onView(withTagValue(`is`<Any>(PASSWORD))).check(doesNotExist())
    }

    private fun awaitPage(scenario: ActivityScenario<ComponentActivity>, fixture: Fixture, page: String) {
        waitUntil("Local page $page") {
            var ready = false
            scenario.onActivity {
                val web = fixture.web()
                ready = web.isAttachedToWindow && web.hasWindowFocus() &&
                    web.progress == 100 && web.title == page && web.url == "$ORIGIN/$page"
            }
            ready
        }
    }

    private fun waitUntil(description: String, condition: () -> Boolean) =
        waitUntil({ description }, condition)

    private fun waitUntil(description: () -> String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(25)
        }
        val passed = condition()
        assertTrue(description(), passed)
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText().trim() }
        }

    private fun displayOverride(command: String, label: String, pattern: Regex): String? =
        shell(command).lineSequence().firstOrNull { it.startsWith("$label:") }?.let {
            val value = it.substringAfter(':').trim()
            check(pattern.matches(value)) { "Unexpected $label: $value" }
            value
        }

    private class Fixture {
        private var view: TrustedJuntaWebView? = null
        private var back: OnBackPressedCallback? = null
        var backActions = 0
            private set

        fun web(): TrustedJuntaWebView = checkNotNull(view)

        fun attach(activity: ComponentActivity) {
            val web = TrustedJuntaWebView(activity)
            view = web
            // Bound the native surface and use actual intercepted GETs, not a data URL
            // with a synthetic history identity. Every request gets an in-memory response.
            val container = FrameLayout(activity)
            val height = (240 * activity.resources.displayMetrics.density).toInt()
            container.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
            activity.setContentView(container)
            web.settings.safeBrowsingEnabled = false
            web.webViewClient = OfflineClient()
            back = object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    assertTrue(web.canGoBack())
                    backActions++
                    web.goBack()
                }
            }.also { activity.onBackPressedDispatcher.addCallback(activity, it) }
        }

        fun navigate(page: String) {
            val url = "$ORIGIN/$page"
            web().loadUrl(url)
        }

        fun challenge(reply: Reply) {
            val web = web()
            val client = web.webViewClient as HttpAuthWebViewClient
            assertTrue(client.request(web, HOST, "Synthetic retry area", reply))
        }

        fun close() {
            back?.remove()
            view?.let { web ->
                try {
                    web.stopLoading()
                    (web.parent as? ViewGroup)?.removeView(web)
                } finally {
                    web.destroy()
                }
            }
            view = null
        }
    }

    private class OfflineClient : WebViewClient() {
        private fun fixturePage(request: WebResourceRequest): String? =
            listOf(FIRST, NEXT).firstOrNull {
                request.url.toString() == "$ORIGIN/$it" && request.method == "GET"
            }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            fixturePage(request) == null

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val page = fixturePage(request)
            val body = page?.let(::html).orEmpty()
            // Serve only the two in-memory documents if Chromium revisits history.
            return WebResourceResponse(
                "text/html", "UTF-8", if (page == null) 404 else 200,
                if (page == null) "Not Found" else "OK",
                mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)),
            )
        }
    }

    private class Reply : HttpAuthReply {
        private var proceeds = 0
        private var cancels = 0
        private var value: Pair<String, String>? = null

        override fun proceed(username: String, password: String) {
            proceeds++
            value = username to password
        }

        override fun cancel() {
            cancels++
        }

        fun assertUntouched() {
            assertEquals(0, cancels)
            assertEquals(0, proceeds)
            assertNull(value)
        }

        fun assertCancelled() {
            assertEquals(1, cancels)
            assertEquals(0, proceeds)
            assertNull(value)
        }

        fun assertConfirmed() {
            assertEquals(0, cancels)
            assertEquals(1, proceeds)
            assertEquals(NEW_USER to NEW_PASSWORD, value)
        }
    }

    private companion object {
        const val TIMEOUT = 15_000L
        const val HOST = "auth.synthetic.example"
        const val ORIGIN = "https://$HOST"
        const val FIRST = "LOCAL_HTTP_AUTH_START"
        const val NEXT = "LOCAL_HTTP_AUTH_NEXT"
        const val USER = "http-auth-username"
        const val PASSWORD = "http-auth-password"
        const val OLD_USER = "synthetic-old-user"
        const val OLD_PASSWORD = "synthetic-old-secret"
        const val NEW_USER = "synthetic-new-user"
        const val NEW_PASSWORD = "synthetic-new-secret"

        fun html(page: String) = "<html><head><title>$page</title></head><body>$page</body></html>"
    }
}
