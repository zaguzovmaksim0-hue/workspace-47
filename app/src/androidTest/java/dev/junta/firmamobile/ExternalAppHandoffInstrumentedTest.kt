package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.ExternalAppLink
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real MainActivity routing and platform launch call, intercepted by an
 * Instrumentation monitor before another application actually opens. */
@RunWith(AndroidJUnit4::class)
class ExternalAppHandoffInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val target = "sampleauth://login?state=a%2Fb&token=synthetic-only"

    @Test
    fun theOriginalUserRequestLaunchesOnlyAfterExplicitConfirmation() = withBrowser { scenario, view, launches ->
        offer(scenario, view, target)
        rule.onNodeWithTag("external-app-dialog").assertIsDisplayed()
        assertTrue(launches.isEmpty())
        rule.onNodeWithTag("external-app-open").performClick()
        rule.waitForIdle()
        assertEquals(1, launches.size)
        val intent = launches.single()
        assertEquals(target, intent.dataString); assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(setOf(Intent.CATEGORY_BROWSABLE), intent.categories)
        assertNull(intent.component)
        assertNull(intent.selector)
        assertNull(intent.clipData)
        assertNull(intent.extras)
        assertEquals(0, intent.flags)
        scenario.onActivity {
            assertSame(view, findWebView(it.window.decorView))
            assertEquals("EXTERNAL_LOCAL_READY", view.title)
        }
    }

    @Test fun fallbackRequiresItsOwnButtonAndIsNotPassedAsAnAppExtra() = withBrowser { scenario, view, launches ->
        val raw = "intent://login#Intent;scheme=sampleauth;" +
            "S.browser_fallback_url=https%3A%2F%2Ffallback.synthetic.example%2Fcontinue;end"
        val link = checkNotNull(ExternalAppLink.parse(raw)) { "Android must admit the synthetic fallback input" }
        assertEquals("https://fallback.synthetic.example/continue", link.webFallback.toString())
        assertNull(link.minimalIntent().extras)
        offer(scenario, view, raw)
        rule.onNodeWithTag("external-app-dialog").assertIsDisplayed()
        assertTrue(launches.isEmpty())
        rule.onNodeWithTag("external-app-web").performClick()
        rule.waitForIdle(); assertEquals(1, launches.size)
        val intent = launches.single()
        assertEquals("https://fallback.synthetic.example/continue", intent.dataString)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(setOf(Intent.CATEGORY_BROWSABLE), intent.categories)
        assertNull(intent.extras); assertNull(intent.`package`)
    }

    @Test fun cancellationAndNavigationNeverLaunchTheOldLink() = withBrowser { scenario, view, launches ->
        offer(scenario, view, target)
        rule.onNodeWithTag("external-app-cancel").performClick()
        rule.onNodeWithTag("external-app-dialog").assertDoesNotExist()
        assertTrue(launches.isEmpty())
        offer(scenario, view, target)
        rule.onNodeWithTag("external-app-dialog").assertIsDisplayed()
        scenario.onActivity { view.webViewClient.onPageStarted(view, "https://external.synthetic.example/next", null) }
        rule.waitForIdle()
        rule.onNodeWithTag("external-app-dialog").assertDoesNotExist()
        assertTrue(launches.isEmpty())
    }

    private fun offer(scenario: ActivityScenario<MainActivity>, view: WebView, raw: String) {
        // Removing a Compose dialog is not proof that WindowManager has
        // returned focus to the page. A real user click needs that focus;
        // await it BEFORE injecting the single synthetic navigation callback.
        checkNotNull(ExternalAppLink.parse(raw)) { "Synthetic app link must be admitted by the parser" }
        var stable = false
        rule.waitUntil(timeoutMillis = 15_000) {
            val chromeSettled = rule.onAllNodesWithTag("browser_loading").fetchSemanticsNodes().isEmpty()
            var ready = false
            scenario.onActivity { activity -> ready = readyForGesture(activity, view) }
            val settled = chromeSettled && ready
            val consecutive = stable && settled
            stable = settled
            consecutive
        }
        rule.waitForIdle()
        scenario.onActivity { activity ->
            assertTrue("Do not manufacture a user gesture before the page owns the window",
                readyForGesture(activity, view))
            assertTrue(view.webViewClient.shouldOverrideUrlLoading(view, object : WebResourceRequest {
                override fun getUrl() = Uri.parse(raw)
                override fun isForMainFrame() = true
                override fun isRedirect() = false
                override fun hasGesture() = true
                override fun getMethod() = "GET"
                override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
            }))
        }
        try {
            rule.waitUntil(timeoutMillis = 5_000) {
                runCatching { rule.onNodeWithTag("external-app-dialog").assertIsDisplayed() }.isSuccess
            }
        } catch (failure: ComposeTimeoutException) {
            var state = ""
            var navigationBlocked = "none"
            scenario.onActivity { activity ->
                val app = activity.application as JuntaFirmaApplication
                state = "lifecycle=${activity.lifecycle.currentState};shown=${view.isShown};" +
                    "focus=${view.hasWindowFocus()};barrier=${app.clientCertPreferenceCoordinator.state.value}"
                navigationBlocked = app.sanitizedLogger.snapshot()
                    .lastOrNull { it.contains("event=NAVIGATION_BLOCKED") }
                    ?: "none"
            }
            throw AssertionError(
                "External consent missing after one navigation callback: $state; $navigationBlocked", failure,
            )
        }
    }

    private fun readyForGesture(activity: MainActivity, view: WebView): Boolean {
        val app = activity.application as JuntaFirmaApplication
        // The address field's IME may still own the interaction while the new
        // WebView already reports window focus. Await the actual content viewport.
        val imeHidden = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == false
        return activity.activeBrowserSession != null && findWebView(activity.window.decorView) === view &&
            view.isAttachedToWindow && view.isShown && view.hasWindowFocus() && imeHidden &&
            view.isLaidOut && !view.isLayoutRequested && view.width > 0 && view.height > 0 &&
            view.url == FIXTURE_URL && view.title == "EXTERNAL_LOCAL_READY" && view.progress == 100 &&
            activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            app.clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
    }

    private fun withBrowser(test: (ActivityScenario<MainActivity>, WebView, List<Intent>) -> Unit) {
        val launches = Collections.synchronizedList(mutableListOf<Intent>())
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.data?.scheme == "sampleauth" || intent.data?.host == "fallback.synthetic.example") {
                    launches.add(Intent(intent))
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
                return null
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(monitor)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var browseWithoutCertificate = ""
                scenario.onActivity { browseWithoutCertificate = it.getString(R.string.browse_without_certificate) }
                rule.waitUntil(timeoutMillis = 15_000) {
                    rule.onAllNodes(androidx.compose.ui.test.hasText(browseWithoutCertificate))
                        .fetchSemanticsNodes().isNotEmpty()
                }
                rule.onNodeWithText(browseWithoutCertificate).performScrollTo().performClick()
                rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("public-web-address"))
                rule.onNodeWithTag("public-web-address").performTextReplacement("https://external.synthetic.example/")
                rule.onNodeWithTag("public-web-open-confirm").performClick()
                var current: WebView? = null
                rule.waitUntil(timeoutMillis = 15_000) {
                    scenario.onActivity { current = findWebView(it.window.decorView) }
                    current != null
                }
                val view = checkNotNull(current)
                val finished = AtomicBoolean(false)
                val intercepted = AtomicBoolean(false)
                val local = FIXTURE_URL
                rule.waitUntil(timeoutMillis = 15_000) {
                    var idle = false
                    scenario.onActivity { activity ->
                        val app = activity.application as JuntaFirmaApplication
                        idle = app.clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
                    }
                    idle
                }
                scenario.onActivity {
                    view.stopLoading()
                    view.webViewClient = PublicBrowserInstrumentedTest.LocalResponseClient(
                        view.webViewClient, local, finished, intercepted,
                        "<html><head><title>EXTERNAL_LOCAL_READY</title></head>" +
                            "<body><input value='retained draft'></body></html>",
                    )
                    view.loadUrl(local)
                }
                rule.waitUntil(timeoutMillis = 15_000) {
                    var ready = false
                    scenario.onActivity { activity ->
                        val app = activity.application as JuntaFirmaApplication
                        val barrier = app.clientCertPreferenceCoordinator.state.value
                        ready = view.url == local && view.title == "EXTERNAL_LOCAL_READY" && view.progress == 100 &&
                            view.hasWindowFocus() && barrier == ClientCertPreferenceBarrierState.IDLE
                    }
                    ready && finished.get() && intercepted.get()
                }
                test(scenario, view, launches)
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }
    private companion object {
        const val FIXTURE_URL = "https://external.synthetic.example/fixture"
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
        return null
    }
}
