package dev.junta.firmamobile

import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.ui.rememberCookieCompatibilityMenu
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Component E2E: real consent UI, native cookie policy and shared-jar cleanup, without a portal. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave34CookieCompatibilityCycleOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun explicitCompatibilityConsentDoesNotCarryOverAtEitherFontScale() {
        val original = shell("settings get system font_scale")
        check(original == "null" || original.toFloatOrNull()?.let { it.isFinite() && it > 0f } == true)
        val originalScale = instrumentation.targetContext.resources.configuration.fontScale
        wave22WithCleanup({
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals("font_scale restoration failed", original, shell("settings get system font_scale"))
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                instrumentation.targetContext.resources.configuration.fontScale == originalScale
            }
        }) {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    instrumentation.targetContext.resources.configuration.fontScale == scale
                }
                exerciseCycle(scale)
            }
        }
    }

    private fun exerciseCycle(scale: Float) {
        withSession(scale) { scenario, view ->
            enable(scenario, view)
            simulateSession(scenario)
            rule.onNodeWithTag(MENU).assertIsDisplayed().performClick()
            assertCleaned(scenario, view)
        }
        // A new native root in the same process must start with no consent or cookie carryover.
        withSession(scale) { scenario, view ->
            scenario.onActivity {
                assertTrue(CookieManager.getInstance().getCookie(URL).isNullOrEmpty())
            }
            enable(scenario, view)
            simulateSession(scenario)
            // The fixture's finally path must clean up even when the user has left compatibility on.
        }
    }

    private fun withSession(
        scale: Float,
        block: (ActivityScenario<ComponentActivity>, TrustedJuntaWebView) -> Unit,
    ) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var owned: TrustedJuntaWebView? = null
            wave22WithCleanup({
                owned?.let { view -> release(scenario, view) }
            }) {
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    var ready = false
                    scenario.onActivity { ready = it.resources.configuration.fontScale == scale }
                    ready
                }
                scenario.onActivity { activity ->
                    val view = TrustedJuntaWebView(activity)
                    owned = view
                    view.settings.blockNetworkLoads = true
                    view.settings.safeBrowsingEnabled = false
                    view.webViewClient = WebViewClient()
                    activity.setContent {
                        JuntaFirmaTheme {
                            Column {
                                rememberCookieCompatibilityMenu(view.thirdPartyCookies, { 1L }, { true })
                                    ?.let { menu ->
                                        TextButton(menu.onClick, modifier = Modifier.testTag(MENU)) {
                                            Text(stringResource(menu.label))
                                        }
                                    }
                                // Keep the native surface small on the API 36 high-resolution AVD.
                                // Cleanup removes the WebView from this container before destroying it.
                                AndroidView(
                                    factory = { context ->
                                        FrameLayout(context).apply {
                                            addView(view, FrameLayout.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                            ))
                                        }
                                    },
                                    modifier = Modifier.width(320.dp).height(240.dp),
                                )
                            }
                        }
                    }
                }
                val view = checkNotNull(owned)
                awaitCleanup(scenario)
                scenario.onActivity {
                    // The HTTPS identity is synthetic; the document bytes are supplied locally.
                    view.loadDataWithBaseURL(URL, HTML, "text/html", "UTF-8", URL)
                }
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    var ready = false
                    scenario.onActivity {
                        ready = view.isAttachedToWindow && view.url == URL &&
                            view.title == TITLE && view.progress == 100
                    }
                    ready
                }
                assertDefault(scenario, view)
                block(scenario, view)
            }
        }
    }

    private fun assertDefault(scenario: ActivityScenario<ComponentActivity>, view: TrustedJuntaWebView) {
        scenario.onActivity {
            assertTrue(view.thirdPartyCookies.available)
            assertFalse(view.thirdPartyCookies.enabled)
            assertFalse(view.thirdPartyCookies.acceptanceEnabled)
            assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(view))
        }
        assertMenu(scenario, R.string.browser_cookie_enable)
        rule.onNodeWithTag(CONFIRM).assertDoesNotExist()
    }

    private fun enable(scenario: ActivityScenario<ComponentActivity>, view: TrustedJuntaWebView) {
        rule.onNodeWithTag(MENU).performClick()
        rule.onNodeWithTag(CONFIRM).assertIsDisplayed()
        // Opening the disclosure alone is not consent.
        scenario.onActivity {
            assertFalse(view.thirdPartyCookies.enabled)
            assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(view))
        }
        rule.onNodeWithTag(CONFIRM).performClick()
        rule.onNodeWithTag(CONFIRM).assertDoesNotExist()
        scenario.onActivity {
            assertTrue(view.thirdPartyCookies.enabled)
            assertTrue(view.thirdPartyCookies.acceptanceEnabled)
            assertTrue(CookieManager.getInstance().acceptThirdPartyCookies(view))
        }
        assertMenu(scenario, R.string.browser_cookie_disable)
    }

    private fun assertMenu(scenario: ActivityScenario<ComponentActivity>, resource: Int) {
        var label = ""
        scenario.onActivity { label = it.getString(resource) }
        rule.onNodeWithTag(MENU).assertIsDisplayed().assertTextEquals(label)
    }

    private fun simulateSession(scenario: ActivityScenario<ComponentActivity>) {
        val stored = AtomicBoolean()
        val completed = CountDownLatch(1)
        scenario.onActivity {
            CookieManager.getInstance().setCookie(URL, "$COOKIE; Path=/; Secure; SameSite=None") { success ->
                stored.set(success)
                completed.countDown()
            }
        }
        assertTrue("Synthetic cookie write timed out", completed.await(TIMEOUT, TimeUnit.MILLISECONDS))
        assertTrue("Synthetic cookie was not accepted", stored.get())
        scenario.onActivity {
            assertTrue(CookieManager.getInstance().getCookie(URL).orEmpty().contains(COOKIE))
        }
    }

    private fun assertCleaned(scenario: ActivityScenario<ComponentActivity>, view: TrustedJuntaWebView) {
        awaitCleanup(scenario)
        scenario.onActivity {
            assertFalse(view.thirdPartyCookies.enabled)
            assertFalse(view.thirdPartyCookies.acceptanceEnabled)
            assertTrue("Old native root must be destroyed before re-entry", view.nativeDestroyed)
            assertTrue(SessionThirdPartyCookies.admitsNetwork())
            assertTrue(CookieManager.getInstance().getCookie(URL).isNullOrEmpty())
        }
        rule.onNodeWithTag(MENU).assertDoesNotExist()
    }

    private fun release(scenario: ActivityScenario<ComponentActivity>, view: TrustedJuntaWebView) {
        wave22WithCleanup({
            scenario.onActivity {
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
            awaitCleanup(scenario)
        }) {
            var wasEnabled = false
            scenario.onActivity {
                wasEnabled = view.thirdPartyCookies.enabled
                view.thirdPartyCookies.reset()
            }
            awaitCleanup(scenario)
            if (wasEnabled) {
                assertCleaned(scenario, view)
            } else {
                scenario.onActivity {
                    assertFalse(view.thirdPartyCookies.enabled)
                    assertFalse(view.thirdPartyCookies.acceptanceEnabled)
                    assertTrue(CookieManager.getInstance().getCookie(URL).isNullOrEmpty())
                }
            }
        }
    }

    private fun awaitCleanup(scenario: ActivityScenario<ComponentActivity>) {
        val completed = CountDownLatch(1)
        val success = AtomicBoolean()
        scenario.onActivity {
            SessionThirdPartyCookies.afterCleanup {
                success.set(it)
                completed.countDown()
            }
        }
        assertTrue("Compatibility cleanup timed out", completed.await(TIMEOUT, TimeUnit.MILLISECONDS))
        assertTrue("Compatibility cleanup did not succeed", success.get())
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText().trim() }
        }

    private companion object {
        const val TIMEOUT = 25_000L
        const val URL = "https://cookie-cycle.synthetic.example/session"
        const val TITLE = "OFFLINE_COOKIE_CYCLE"
        const val COOKIE = "wave34_session=synthetic"
        const val MENU = "wave34-cookie-menu"
        const val CONFIRM = "cookie-compatibility-confirm"
        const val HTML = """
            <!doctype html><html><head><title>OFFLINE_COOKIE_CYCLE</title>
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'">
            </head><body>Local simulated session</body></html>
        """
    }
}
