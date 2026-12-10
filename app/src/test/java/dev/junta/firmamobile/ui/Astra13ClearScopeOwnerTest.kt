package dev.junta.firmamobile.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@ConscryptMode(ConscryptMode.Mode.OFF)
class Astra13ClearScopeOwnerTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val currentUrl = mutableStateOf("https://sede.administracion.gob.es/expedientes")
    private val clearOriginOnly = mutableStateOf(false)
    private val cleared = mutableListOf<String>()

    @Test fun browserLayoutRestoresOpenClearScopeDialogForSameCanonicalOriginAndClosesOnOriginChange() {
        val app = RuntimeEnvironment.getApplication()
        launchHost().use { scenario ->
            scenario.renderBrowser()
            rule.onNodeWithContentDescription(app.getString(R.string.browser_action_more)).performClick()
            rule.onNodeWithText(app.getString(R.string.browser_clear_current_site)).performClick()
            rule.onNodeWithTag("browser-clear-scope-dialog").assertIsDisplayed()

            // Same canonical HTTPS origin (explicit :443 matches implicit 443) survives Activity recreation.
            currentUrl.value = "https://sede.administracion.gob.es:443/otro"
            scenario.recreate()
            scenario.renderBrowser()
            rule.onNodeWithTag("browser-clear-scope-dialog").assertIsDisplayed()

            // Different effective port invalidates the saved review without executing any clear action.
            currentUrl.value = "https://sede.administracion.gob.es:8443/otro"
            scenario.recreate()
            scenario.renderBrowser()
            rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()

            // Navigating back later must not resurrect the invalidated review.
            currentUrl.value = "https://sede.administracion.gob.es/expedientes"
            rule.waitForIdle()
            rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
            assertTrue(cleared.isEmpty())
        }
    }

    @Test fun browserLayoutDismissedClearScopeDialogDoesNotReopenAfterRecreation() {
        val app = RuntimeEnvironment.getApplication()
        launchHost().use { scenario ->
            scenario.renderBrowser()
            rule.onNodeWithContentDescription(app.getString(R.string.browser_action_more)).performClick()
            rule.onNodeWithText(app.getString(R.string.browser_clear_current_site)).performClick()
            rule.onNodeWithTag("browser-clear-scope-cancel").performScrollTo().performClick()
            rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()

            scenario.recreate()
            scenario.renderBrowser()
            rule.onNodeWithTag("browser-clear-scope-dialog").assertDoesNotExist()
            assertTrue(cleared.isEmpty())
        }
    }

    @Test fun seededOwnerStateInvariantsAndSaverRoundTripHoldAcrossOriginsAndModes() {
        val rng = Random(13_713)
        val allowAll = SaverScope { true }
        assertNull(with(BrowserClearScopeOwnerStateSaver) { allowAll.save(null) })

        repeat(24) {
            val mode = BrowserClearScopeMode.entries.random(rng)
            val port = if (rng.nextBoolean()) 443 else rng.nextInt(1024, 9000)
            val host = "sede${rng.nextInt(1000)}.example.es"
            val url = if (port == 443) "https://$host/path" else "https://$host:$port/path"
            val originOnly = rng.nextBoolean()
            val cookieSession = rng.nextBoolean()

            val state = BrowserClearScopeOwnerState.forLiveScope(mode, url, originOnly, cookieSession)
            assertTrue(state.matches(url, originOnly, cookieSession))
            val saved = with(BrowserClearScopeOwnerStateSaver) { allowAll.save(state) }
            val restored = BrowserClearScopeOwnerStateSaver.restore(requireNotNull(saved))
            assertEquals(state, restored)

            if (mode == BrowserClearScopeMode.ALL_DATA) {
                assertTrue(state.matches("https://other.example.es/", !originOnly, !cookieSession))
            } else {
                assertFalse(state.matches("https://other.example.es/path", originOnly, cookieSession))
                assertFalse(state.matches(url, originOnly, !cookieSession))
                if (mode == BrowserClearScopeMode.SESSION) {
                    assertFalse(state.matches(url, !originOnly, cookieSession))
                }
            }
        }

        assertNull(BrowserClearScopeOwnerStateSaver.restore(listOf("UNKNOWN", "a", 443, false, false)))
        assertNull(BrowserClearScopeOwnerStateSaver.restore(listOf("ALL_DATA", "a", 443, false, false)))
        assertNull(BrowserClearScopeOwnerStateSaver.restore(listOf("CURRENT_SITE", "a", -1, false, false)))
        assertNull(BrowserClearScopeOwnerStateSaver.restore(listOf("CURRENT_SITE", "", 443, false, false)))
    }

    private fun launchHost(): ActivityScenario<ComponentActivity> {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        return ActivityScenario.launch(Intent().setComponent(component))
    }

    private fun ActivityScenario<ComponentActivity>.renderBrowser() = onActivity { activity ->
        activity.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    certificateOwner = "Ciudadano Ejemplo",
                    currentUrl = currentUrl.value,
                    onBack = {},
                    onHome = {},
                    onReload = {},
                    onChangeCertificate = {},
                    onLockCertificate = {},
                    onClearCurrentSite = { cleared += "site" },
                    onClearSession = { cleared += "session" },
                    onDeleteAllBrowserData = { cleared += "all" },
                    clearCurrentOriginOnly = clearOriginOnly.value,
                ) { modifier -> Box(modifier.fillMaxSize()) }
            }
        }
    }
}
