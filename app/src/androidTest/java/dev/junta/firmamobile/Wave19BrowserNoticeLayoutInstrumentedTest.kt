package dev.junta.firmamobile

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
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
        val previous = shell("settings get system font_scale").trim()
        check(previous == "null" || previous.toFloatOrNull()?.isFinite() == true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var originalScale = 1f
            scenario.onActivity { originalScale = previous.toFloatOrNull() ?: it.resources.configuration.fontScale }
            var primary: Throwable? = null
            try {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0.01f)
                awaitFontScale(scenario, scale)
                exerciseLayout(scenario, scale, landscape)
            } catch (failure: Throwable) {
                primary = failure
                throw failure
            } finally {
                try {
                    shell(if (previous == "null") "settings delete system font_scale"
                        else "settings put system font_scale $previous")
                    val restored = shell("settings get system font_scale").trim()
                    if (previous == "null") assertEquals("null", restored)
                    else assertEquals(previous.toFloat(), restored.toFloat(), 0f)
                    awaitFontScale(scenario, originalScale)
                } catch (failure: Throwable) {
                    if (primary == null) throw failure
                    if (primary !== failure) primary.addSuppressed(failure)
                }
            }
        }
    }

    private fun awaitFontScale(scenario: ActivityScenario<ComponentActivity>, scale: Float) {
        rule.waitUntil(timeoutMillis = 25_000L) {
            var actual = 0f
            scenario.onActivity { actual = it.resources.configuration.fontScale }
            kotlin.math.abs(actual - scale) < 0.01f
        }
    }

    private fun exerciseLayout(
        scenario: ActivityScenario<ComponentActivity>,
        scale: Float,
        landscape: Boolean,
    ) {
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
                R.string.browser_change_certificate, R.string.browser_lock_certificate,
                R.string.browser_clear_session, R.string.browser_delete_all_data,
            ).associateWith { activity.getString(it) }
            activity.setContent {
                val configuration = Configuration(LocalConfiguration.current).apply {
                    if (landscape) screenHeightDp = minOf(screenHeightDp, 320)
                }
                CompositionLocalProvider(LocalConfiguration provides configuration) {
                    JuntaFirmaTheme {
                        val viewport = if (landscape) Modifier.width(640.dp).height(320.dp)
                        else Modifier.width(320.dp)
                        Box(viewport.clipToBounds().testTag("wave19-notice-viewport")) {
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
        assertEquals(scale, messageNode.fetchSemanticsNode().layoutInfo.density.fontScale, 0.01f)
        val messageBounds = messageNode.fetchSemanticsNode().boundsInRoot
        assertTrue(retry.fetchSemanticsNode().boundsInRoot.top >= messageBounds.bottom)
        expand.assertIsDisplayed().performClick()
        val layouts = mutableListOf<TextLayoutResult>()
        messageNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        assertEquals(message.length, layouts.single().let { it.getLineEnd(it.lineCount - 1) })
        if (landscape) {
            val viewport = rule.onNodeWithTag("wave19-notice-viewport").fetchSemanticsNode().boundsInRoot
            val maxHeightPx = rule.density.run { 320.dp.toPx() }
            assertTrue(viewport.height > 0f && viewport.height <= maxHeightPx + 1f)
            val range = messageNode.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val end = range.maxValue()
            assertTrue(end > 0f)
            messageNode.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
                assertTrue(scrollBy(0f, end))
            }
            rule.waitUntil(timeoutMillis = 5_000) { range.value() >= end - 1f }
            val retryBounds = retry.fetchSemanticsNode().boundsInRoot
            assertTrue(retryBounds.top >= viewport.top && retryBounds.bottom <= viewport.bottom)
            assertTrue(retryBounds.left >= viewport.left && retryBounds.right <= viewport.right)
        }
        retry.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        rule.runOnIdle { assertEquals(1, retries) }
        rule.onNodeWithText(labels.getValue(R.string.wave19_browser_notice_collapse)).performClick()

        rule.onNodeWithContentDescription(labels.getValue(R.string.browser_action_more)).performClick()
        if (landscape) {
            for (id in listOf(
                R.string.browser_change_certificate, R.string.browser_lock_certificate,
                R.string.browser_clear_current_site, R.string.browser_clear_session,
                R.string.browser_delete_all_data,
            )) {
                rule.onNodeWithText(labels.getValue(id)).performScrollTo()
                    .assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }
        }
        val menuLabel = labels.getValue(R.string.browser_clear_current_site)
        val item = rule.onNodeWithText(menuLabel, useUnmergedTree = true)
        item.performScrollTo().assertIsDisplayed()
        val itemLayouts = mutableListOf<TextLayoutResult>()
        item.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(itemLayouts) }
        val layout = itemLayouts.single()
        assertTrue(
            "Menu overflow: $menuLabel (width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight})",
            !layout.hasVisualOverflow,
        )
        assertEquals(menuLabel.length, layout.getLineEnd(layout.lineCount - 1))
        // The popup is a separate Compose window. Verify its real density, not
        // just a synthetic LocalDensity in the toolbar's parent composition.
        val input = layout.layoutInput
        assertEquals(scale, input.density.fontScale, 0.01f)
        val bounds = item.fetchSemanticsNode().boundsInRoot
        assertEquals(layout.size.width.toFloat(), bounds.width, 2f)
        assertEquals(layout.size.height.toFloat(), bounds.height, 2f)
        // API 36 scales fonts nonlinearly; a localized label may legitimately
        // fit on one line. Demand wrapping whenever its natural width cannot fit.
        val natural = TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection).measure(
            text = input.text, style = input.style, softWrap = false, maxLines = 1,
        )
        if (natural.size.width > layout.size.width) {
            assertTrue("Menu label must wrap to fit: $menuLabel", layout.lineCount > 1)
        }
        rule.onNodeWithText(menuLabel).assertHeightIsAtLeast(48.dp).performClick()
        rule.runOnIdle { assertEquals(1, clears) }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }
}
