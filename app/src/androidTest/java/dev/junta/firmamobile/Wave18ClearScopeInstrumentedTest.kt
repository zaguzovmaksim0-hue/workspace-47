package dev.junta.firmamobile

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.ui.BrowserClearScopeDialog
import dev.junta.firmamobile.ui.BrowserClearScopeMode
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Local synthetic UI only; no browser, certificate, storage or network. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave18ClearScopeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun eachModeBackCancelsAndExplicitConfirmationCallsExactlyOnce() {
        val pending = mutableStateOf<BrowserClearScopeMode?>(null)
        val events = mutableListOf<String>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity {
                activity = it
                it.setContent {
                    JuntaFirmaTheme {
                        pending.value?.let { mode ->
                            BrowserClearScopeDialog(
                                mode = mode,
                                currentUrl = "https://portal.example/fixture",
                                onDismiss = { events += "cancel:$mode"; pending.value = null },
                                onConfirm = { events += "confirm:$mode"; pending.value = null },
                                currentOriginOnly = true,
                            )
                        }
                    }
                }
            }
            for (mode in BrowserClearScopeMode.entries) {
                val expected = if (mode == BrowserClearScopeMode.ALL_DATA) {
                    activity.getString(R.string.wave18_clear_scope_all)
                } else {
                    activity.getString(R.string.wave18_clear_scope_host, "portal.example")
                }
                rule.runOnIdle { pending.value = mode }
                rule.onNodeWithTag("browser-clear-scope-target").assertTextEquals(expected)
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                rule.waitForIdle()
                rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
                rule.runOnIdle { assertEquals("cancel:$mode", events.last()) }
                rule.runOnIdle { pending.value = mode }
                rule.onNodeWithTag("browser-clear-scope-confirm")
                    .assertIsDisplayed().performClick()
                rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
                rule.runOnIdle { assertEquals("confirm:$mode", events.last()) }
            }
            rule.runOnIdle {
                assertEquals(BrowserClearScopeMode.entries.flatMap { listOf("cancel:$it", "confirm:$it") }, events)
            }
        }
    }
}
