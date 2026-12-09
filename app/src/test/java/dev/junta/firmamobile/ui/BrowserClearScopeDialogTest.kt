package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "en-rGB-w412dp-h915dp-mdpi")
class BrowserClearScopeDialogTest {
    @get:Rule val rule = createComposeRule()

    private val longHost = List(3) { "a".repeat(63) }.joinToString(".") + "." + "b".repeat(61)
    private val cases = listOf(
        "" to null,
        "https://SEDE.example/private?token=sample" to "sede.example",
        "https://$longHost/" to longHost,
        "https://user@sede.example/" to null,
        "https://${"x".repeat(64)}.example/" to null,
    )

    @Test
    fun everyModeUsesOnlyValidatedHostAndRetainsOriginalConsequence() {
        val context = RuntimeEnvironment.getApplication()
        val mode = mutableStateOf(BrowserClearScopeMode.CURRENT_SITE)
        val url = mutableStateOf("")
        val originOnly = mutableStateOf(false)
        rule.setContent {
            JuntaFirmaTheme {
                BrowserClearScopeDialog(mode.value, url.value, {}, {}, originOnly.value)
            }
        }
        for (m in BrowserClearScopeMode.entries) for ((raw, expected) in cases) {
            for (origin in listOf(false, true)) {
                val host = if (m == BrowserClearScopeMode.ALL_DATA) null else expected
                assertEquals(host, m.host(raw))
                val scope = when {
                    m == BrowserClearScopeMode.ALL_DATA -> context.getString(R.string.wave18_clear_scope_all)
                    host == null -> context.getString(R.string.wave18_clear_scope_unknown)
                    else -> context.getString(R.string.wave18_clear_scope_host, host)
                }
                rule.runOnIdle {
                    mode.value = m
                    url.value = raw
                    originOnly.value = origin
                }
                rule.onNodeWithTag("browser-clear-scope-target").assertTextEquals(scope)
                val expectedCopy = when (m) {
                    BrowserClearScopeMode.CURRENT_SITE -> R.string.browser_clear_current_site_copy
                    BrowserClearScopeMode.ALL_DATA -> R.string.browser_delete_all_data_copy
                    BrowserClearScopeMode.SESSION -> if (origin) R.string.browser_clear_current_origin_session_copy
                        else R.string.browser_clear_session_copy
                }
                rule.onNodeWithTag("browser-clear-scope-consequence")
                    .assertTextEquals(context.getString(expectedCopy))
                val shared = rule.onNodeWithTag("browser-clear-scope-shared")
                val limitation = rule.onNodeWithTag("browser-clear-scope-limitation")
                if (m == BrowserClearScopeMode.SESSION && !origin) {
                    shared.assertTextEquals(context.getString(R.string.wave18_clear_scope_shared))
                } else {
                    shared.assertDoesNotExist()
                }
                if (m == BrowserClearScopeMode.SESSION) {
                    limitation.assertDoesNotExist()
                } else {
                    limitation.assertTextEquals(context.getString(R.string.wave18_clear_scope_local_limit))
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w915dp-h320dp-land-mdpi")
    fun twoHundredPercentLandscapeKeepsBothActionsReachableAndOnlyOneDecision() {
        val mode = mutableStateOf(BrowserClearScopeMode.CURRENT_SITE)
        val confirms = mutableListOf<BrowserClearScopeMode>()
        val cancels = mutableListOf<BrowserClearScopeMode>()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                JuntaFirmaTheme {
                    BrowserClearScopeDialog(
                        mode.value, "https://$longHost/",
                        onDismiss = { cancels += mode.value },
                        onConfirm = { confirms += mode.value },
                    )
                }
            }
        }
        for (m in BrowserClearScopeMode.entries) {
            rule.runOnIdle { mode.value = m }
            val confirm = rule.onNodeWithTag("browser-clear-scope-confirm")
            val cancel = rule.onNodeWithTag("browser-clear-scope-cancel")
            cancel.performScrollTo().assertIsDisplayed()
            confirm.performScrollTo().assertIsDisplayed().performClick()
            confirm.assertIsNotEnabled()
            cancel.assertIsNotEnabled()
        }
        for (m in BrowserClearScopeMode.entries) {
            rule.runOnIdle { mode.value = m }
            rule.onNodeWithTag("browser-clear-scope-cancel").performScrollTo().assertIsDisplayed().performClick()
            rule.onNodeWithTag("browser-clear-scope-confirm").assertIsNotEnabled()
        }
        rule.runOnIdle {
            assertEquals(BrowserClearScopeMode.entries.toList(), confirms)
            assertEquals(BrowserClearScopeMode.entries.toList(), cancels)
        }
    }
}
