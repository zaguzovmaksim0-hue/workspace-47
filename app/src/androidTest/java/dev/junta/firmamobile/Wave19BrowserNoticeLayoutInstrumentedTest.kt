package dev.junta.firmamobile

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.ui.BrowserNoticeBanner
import dev.junta.firmamobile.ui.IndustrialBrowserTopBar
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave19BrowserNoticeLayoutInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun portraitNormal() = exercise(1f, false)
    @Test fun portraitDouble() = exercise(2f, false)
    @Test fun compactLandscapeNormal() = exercise(1f, true)
    @Test fun compactLandscapeDouble() = exercise(2f, true)

    private fun exercise(scale: Float, landscape: Boolean) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE
            else Configuration.ORIENTATION_PORTRAIT
            scenario.onActivity {
                if (it.resources.configuration.orientation != orientation) {
                    it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
            }
            rule.waitUntil(timeoutMillis = 5_000) {
                var ready = false
                scenario.onActivity { ready = it.resources.configuration.orientation == orientation }
                ready
            }
            val message = "No se pudo cargar el portal. " + "Compruebe la conexión. ".repeat(30) + "Fin."
            var retries = 0
            var clears = 0
            lateinit var labels: Map<Int, String>
            scenario.onActivity { activity ->
                labels = listOf(
                    R.string.browser_retry, R.string.browser_action_more, R.string.browser_clear_current_site,
                    R.string.wave19_browser_notice_expand, R.string.wave19_browser_notice_collapse,
                ).associateWith { activity.getString(it) }
                activity.setContent {
                    val density = LocalDensity.current
                    val configuration = Configuration(LocalConfiguration.current).apply {
                        if (landscape) screenHeightDp = minOf(screenHeightDp, 320)
                    }
                    CompositionLocalProvider(
                        LocalConfiguration provides configuration,
                        LocalDensity provides Density(density.density, scale),
                    ) {
                        JuntaFirmaTheme {
                            Box(Modifier.width(if (landscape) 600.dp else 320.dp)) {
                                Column {
                                    IndustrialBrowserTopBar(
                                        host = "sede.example",
                                        onBack = {}, onHome = {}, onReload = {},
                                        onChangeCertificate = {}, onLockCertificate = {},
                                        onClearCurrentSiteRequested = { clears++ },
                                        onClearSessionRequested = {}, onDeleteAllBrowserDataRequested = {},
                                    )
                                    BrowserNoticeBanner(message, { retries++ })
                                }
                            }
                        }
                    }
                }
            }
            val retry = rule.onNodeWithContentDescription(labels.getValue(R.string.browser_retry))
            val expand = rule.onNodeWithText(labels.getValue(R.string.wave19_browser_notice_expand))
            val messageNode = rule.onNodeWithText(message, useUnmergedTree = true)
            val messageBounds = messageNode.fetchSemanticsNode().boundsInRoot
            assertTrue(retry.fetchSemanticsNode().boundsInRoot.top >= messageBounds.bottom)
            expand.assertIsDisplayed().performClick()
            val layouts = mutableListOf<TextLayoutResult>()
            messageNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue(layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            assertEquals(message.length, layouts.single().let { it.getLineEnd(it.lineCount - 1) })
            retry.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            rule.runOnIdle { assertEquals(1, retries) }
            rule.onNodeWithText(labels.getValue(R.string.wave19_browser_notice_collapse)).performClick()

            rule.onNodeWithContentDescription(labels.getValue(R.string.browser_action_more)).performClick()
            val menuLabel = labels.getValue(R.string.browser_clear_current_site)
            val item = rule.onNodeWithText(menuLabel, useUnmergedTree = true)
            item.performScrollTo().assertIsDisplayed()
            val itemLayouts = mutableListOf<TextLayoutResult>()
            item.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(itemLayouts) }
            val layout = itemLayouts.single()
            assertTrue(!layout.hasVisualOverflow)
            assertEquals(menuLabel.length, layout.getLineEnd(layout.lineCount - 1))
            if (scale == 2f) assertTrue(layout.lineCount > 1)
            rule.onNodeWithText(menuLabel).assertHeightIsAtLeast(48.dp).performClick()
            rule.runOnIdle { assertEquals(1, clears) }
        }
    }
}
