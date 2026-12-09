package dev.junta.firmamobile

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.ExternalAppConsentDetails
import dev.junta.firmamobile.ui.ExternalAppConsentDialog
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ExternalAppConsentDialogInstrumentedTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun noAutomaticActionThenAppCallbackOnce() = withDialog(FALLBACK_HOST) { calls ->
        compose.onNodeWithTag("external-app-dialog").assertExists()
        compose.onNodeWithText(SOURCE_HOST, substring = true).assertExists()
        compose.onNodeWithText(SCHEME, substring = true).assertDoesNotExist()
        compose.onNodeWithText(PACKAGE_NAME, substring = true).assertDoesNotExist()
        compose.onNodeWithTag("handoff-details-toggle").performScrollTo().performClick()
        compose.onNodeWithText(SCHEME, substring = true).assertExists()
        compose.onNodeWithText(PACKAGE_NAME, substring = true).assertExists()
        assertCalls(calls)
        compose.onNodeWithTag("external-app-open").performScrollTo().performClick()
        assertCalls(calls, app = 1)
    }

    @Test
    fun webCallbackOnlyAfterExplicitClick() = withDialog(FALLBACK_HOST) { calls ->
        compose.onNodeWithText(FALLBACK_HOST, substring = true).assertExists()
        assertCalls(calls)
        compose.onNodeWithTag("external-app-web").performScrollTo().performClick()
        assertCalls(calls, web = 1)
    }

    @Test
    fun nullFallbackHasNoWebButtonAndExplicitCancelCallsOnce() = withDialog(null) { calls ->
        compose.onNodeWithTag("external-app-web").assertDoesNotExist()
        assertCalls(calls)
        compose.onNodeWithTag("external-app-cancel").performScrollTo().performClick()
        compose.onNodeWithTag("external-app-dialog").assertDoesNotExist()
        assertCalls(calls, cancel = 1)
    }

    @Test
    fun systemBackDismissesDialogAndOnlyCancelsOnce() = withDialog(FALLBACK_HOST) { calls ->
        val dialog = compose.onNodeWithTag("external-app-dialog")
        dialog.assertIsDisplayed()
        assertCalls(calls)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        dialog.assertDoesNotExist()
        assertCalls(calls, cancel = 1)
    }

    @Test
    fun contactDestinationAndSubjectAreVisibleBeforeApproval() = withDialog(
        fallbackHost = null,
        contact = ExternalAppConsentDetails(
            SOURCE_HOST, "mailto", null, null, "ayuda@sede.es", "Consulta",
        ),
    ) { calls ->
        compose.onNodeWithText("ayuda@sede.es", substring = true).assertExists()
        compose.onNodeWithText("Consulta", substring = true).assertExists()
        compose.onNodeWithTag("external-app-web").assertDoesNotExist()
        assertCalls(calls)
        compose.onNodeWithTag("external-app-open").performScrollTo().performClick()
        assertCalls(calls, app = 1)
    }

    private fun withDialog(
        fallbackHost: String?,
        contact: ExternalAppConsentDetails? = null,
        check: (Calls) -> Unit,
    ) {
        val calls = Calls()
        val visible = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        if (visible.value) {
                            ExternalAppConsentDialog(
                                details = contact ?: ExternalAppConsentDetails(
                                    SOURCE_HOST, SCHEME, PACKAGE_NAME, fallbackHost,
                                ),
                                onOpenApp = { calls.app.incrementAndGet() },
                                onOpenWeb = { calls.web.incrementAndGet() },
                                onCancel = {
                                    calls.cancel.incrementAndGet()
                                    visible.value = false
                                },
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()
            check(calls)
        }
    }

    private fun assertCalls(calls: Calls, app: Int = 0, web: Int = 0, cancel: Int = 0) {
        compose.runOnIdle {
            assertEquals(app, calls.app.get())
            assertEquals(web, calls.web.get())
            assertEquals(cancel, calls.cancel.get())
        }
    }

    private class Calls {
        val app = AtomicInteger()
        val web = AtomicInteger()
        val cancel = AtomicInteger()
    }

    private companion object {
        const val SOURCE_HOST = "source.example"
        const val SCHEME = "sampleapp"
        const val PACKAGE_NAME = "dev.example.synthetic"
        const val FALLBACK_HOST = "fallback.example"
    }
}
