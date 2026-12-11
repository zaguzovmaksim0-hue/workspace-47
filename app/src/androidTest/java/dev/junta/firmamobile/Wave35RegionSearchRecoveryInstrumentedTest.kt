package dev.junta.firmamobile

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Real API 36 display metrics, system font scaling and IME; synthetic local catalog callbacks. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave35RegionSearchRecoveryInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun portraitNormal() = exercise(1f, false)
    @Test fun portraitDouble() = exercise(2f, false)
    @Test fun landscapeNormal() = exercise(1f, true)
    @Test fun landscapeDouble() = exercise(2f, true)

    private fun exercise(scale: Float, landscape: Boolean) {
        val originalScale = shell("settings get system font_scale").trim()
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        val originalHardKeyboard = shell("settings get secure show_ime_with_hard_keyboard").trim()
        val automation = instrumentation.uiAutomation
        val originalFlags = automation.serviceInfo.flags
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        check(originalHardKeyboard in listOf("null", "0", "1"))
        var primary: Throwable? = null
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            shell("settings put system font_scale $scale")
            shell("settings put secure show_ime_with_hard_keyboard 1")
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            assertEquals("320x720", overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals("160", overrideValue("wm density", "Override density", Regex("[0-9]+")))
            assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
            assertEquals("1", shell("settings get secure show_ime_with_hard_keyboard").trim())
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                configure(scenario, scale, landscape)
                exercisePicker(scenario)
            }
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            val cleanup = mutableListOf<Throwable>()
            // Every restoration and every readback runs independently, even if a sibling fails.
            fun restore(action: () -> Unit) {
                try {
                    action()
                } catch (failure: Throwable) {
                    cleanup += failure
                }
            }
            restore { restoreSetting("system", "font_scale", originalScale) }
            restore { shell("wm size ${originalSize ?: "reset"}") }
            restore { shell("wm density ${originalDensity ?: "reset"}") }
            restore { restoreSetting("secure", "show_ime_with_hard_keyboard", originalHardKeyboard) }
            restore { automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags } }
            restore { assertEquals(originalScale, shell("settings get system font_scale").trim()) }
            restore { assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))) }
            restore { assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+"))) }
            restore {
                assertEquals(originalHardKeyboard, shell("settings get secure show_ime_with_hard_keyboard").trim())
            }
            restore { assertEquals(originalFlags, automation.serviceInfo.flags) }
            val failure = primary ?: cleanup.firstOrNull()
            if (failure != null) {
                cleanup.filter { it !== failure }.forEach { failure.addSuppressed(it) }
                if (primary == null) throw failure
            }
        }
    }

    private fun configure(scenario: ActivityScenario<ComponentActivity>, scale: Float, landscape: Boolean) {
        val orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE
        else Configuration.ORIENTATION_PORTRAIT
        scenario.onActivity {
            it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            var ready = false
            scenario.onActivity {
                val config = it.resources.configuration
                ready = config.orientation == orientation &&
                    kotlin.math.abs(config.fontScale - scale) < 0.01f &&
                    config.densityDpi == 160 && minOf(config.screenWidthDp, config.screenHeightDp) <= 320
            }
            ready
        }
    }

    private fun exercisePicker(scenario: ActivityScenario<ComponentActivity>) {
        val selections = mutableListOf<PortalRegionCode>()
        lateinit var change: String
        lateinit var madrid: String
        lateinit var melilla: String
        lateinit var basque: String
        lateinit var noMatches: String
        scenario.onActivity { activity ->
            change = activity.getString(R.string.catalog_region_change)
            madrid = activity.getString(R.string.region_madrid)
            melilla = activity.getString(R.string.region_melilla)
            basque = activity.getString(R.string.region_basque_country)
            noMatches = activity.getString(R.string.wave18_region_picker_no_matches)
            activity.setContent {
                JuntaFirmaTheme {
                    PortalCatalogScreen(
                        state = PortalCatalogUiState(selectedRegion = PortalRegionCode.MADRID),
                        onSearchTextChange = {},
                        onSelectRegion = { selections += it },
                        onUseLocation = { error("Unexpected location request") },
                        onOpenLocationSettings = {}, onOpenAppSettings = {}, onDismissLocationMessage = {},
                        onToggleFavorite = {}, onOpenPortal = { error("Unexpected portal request") },
                        onBackToCertificate = {}, onUserMessageShown = {},
                    )
                }
            }
        }
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasText(change))
        rule.onNodeWithText(change).performClick()
        val list = rule.onNodeWithTag("region-picker-list")
        // Start with the first option; search occupies its own fixed slot.
        list.performScrollToIndex(2)
        val search = rule.onNodeWithTag(SEARCH)
        search.assertIsDisplayed().performClick()
        awaitIme(true)
        // Move only forward, checking the pinned search and actual unobscured target geometry.
        scrollForwardTo(list, search, regionOption(melilla))
        assertVisibleRow(list, search, rule.onNode(regionOption(melilla)), TallRowAnchor.BOTTOM)
        search.assertIsFocused().assertIsDisplayed()
        awaitIme(true)
        search.performTextReplacement("Euskadi")
        search.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("Euskadi")))
        search.assertIsFocused()
        awaitIme(true)
        assertFilteredRowReachableWithIme(list, search, regionOption(basque))
        rule.runOnIdle { assertTrue(selections.isEmpty()) }

        search.performTextReplacement("xyz-no-region")
        search.assertIsFocused()
        assertFullBounds(search)
        awaitIme(true)
        // The message and selection can be inspected with the IME dismissed on very short displays.
        search.performImeAction()
        awaitIme(false)
        list.performScrollToNode(hasTestTag("region-picker-empty"))
        rule.onNodeWithText(noMatches, useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        search.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        rule.onNodeWithTag("region-picker-search-clear").assertIsDisplayed().performClick()
        search.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        rule.onNodeWithTag("region-picker-empty").assertDoesNotExist()
        val recovered = rule.onNode(regionOption(madrid))
        assertVisibleRow(list, search, recovered)
        recovered.assertIsSelected()
        rule.runOnIdle { assertTrue(selections.isEmpty()) }

        search.performClick().performTextReplacement("Euskadi")
        search.performImeAction()
        awaitIme(false)
        val filtered = rule.onNode(regionOption(basque))
        assertVisibleRow(list, search, filtered)
        filtered.performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf(PortalRegionCode.BASQUE_COUNTRY), selections) }
    }

    private fun assertFilteredRowReachableWithIme(
        list: SemanticsNodeInteraction,
        search: SemanticsNodeInteraction,
        target: SemanticsMatcher,
    ) {
        val row = rule.onNode(target)
        assertVisibleRow(list, search, row)
        if (unclippedBoundsPx(row).height > list.fetchSemanticsNode().boundsInRoot.height + 1f) {
            scrollForwardTo(list, search, target)
            assertVisibleRow(list, search, row, TallRowAnchor.BOTTOM)
        }
    }

    private fun awaitIme(visible: Boolean) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == visible
        }
    }

    private fun scrollForwardTo(
        list: SemanticsNodeInteraction,
        search: SemanticsNodeInteraction,
        target: SemanticsMatcher,
    ) {
        val anchor = assertPinnedHeader(list, search).top
        val range = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val initial = rule.runOnIdle { range.value() }
        var sawTallTop = false
        repeat(120) {
            val header = assertPinnedHeader(list, search)
            assertEquals("Search moved during forward scrolling", anchor, header.top, 1f)
            awaitIme(true)
            val viewport = list.fetchSemanticsNode().boundsInRoot
            val available = viewport.height
            assertTrue("No visible list area below search", available > 0f)
            val matches = rule.onAllNodes(target).fetchSemanticsNodes()
            val bounds = if (matches.isEmpty()) null else unclippedBoundsPx(rule.onNode(target)).takeIf {
                it.left.isFinite() && it.top.isFinite() && it.right.isFinite() && it.bottom.isFinite()
            }
            val distance = if (bounds == null) {
                // LazyColumn may prefetch a node before placing it (leaving NaN/Unspecified bounds).
                available / 2f
            } else if (bounds.height <= viewport.height + 1f) {
                if (bounds.top >= viewport.top && bounds.bottom <= viewport.bottom) {
                    assertTrue(
                        "Target reached without forward scrolling",
                        rule.runOnIdle { range.value() } > initial,
                    )
                    return
                }
                assertTrue("Target already above the results viewport: $bounds", bounds.top >= viewport.top)
                bounds.bottom - viewport.bottom
            } else {
                val clipped = rule.onNode(target).fetchSemanticsNode().boundsInRoot
                val (nextSawTop, nextDistance) = tallRowScrollStep(bounds, clipped, viewport, sawTallTop)
                sawTallTop = nextSawTop
                if (nextDistance == null) {
                    assertTrue(
                        "Target reached without forward scrolling",
                        rule.runOnIdle { range.value() } > initial,
                    )
                    return
                }
                nextDistance
            }
            val before = rule.runOnIdle { range.value() }
            list.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
                assertTrue(scrollBy(0f, distance.coerceAtLeast(1f)))
            }
            rule.waitUntil(timeoutMillis = TIMEOUT) { range.value() > before }
            rule.waitForIdle()
        }
        error("Target never became visible below the pinned search after forward scrolling")
    }

    // At 320dp landscape height with IME open and 200% font scale, a 2-line row exceeds viewport height;
    // verify both its top and bottom edges are reachable and unobscured via forward scrolling.
    private fun tallRowScrollStep(
        bounds: Rect,
        clipped: Rect,
        viewport: Rect,
        sawTallTop: Boolean,
    ): Pair<Boolean, Float?> {
        if (!sawTallTop) {
            assertTrue("Target top already above the results viewport: $bounds", bounds.top >= viewport.top - 1f)
            if (bounds.top <= viewport.top + 1f && bounds.bottom >= viewport.bottom - 1f) {
                assertExpectedViewportIntersection(bounds, clipped, viewport)
                val remaining = bounds.bottom - viewport.bottom
                return true to remaining.takeIf { it > 1f }
            }
            return false to (bounds.top - viewport.top)
        }
        if (bounds.bottom <= viewport.bottom + 1f && bounds.bottom > viewport.top) {
            assertExpectedViewportIntersection(bounds, clipped, viewport)
            return true to null
        }
        assertTrue("Target bottom scrolled above viewport: $bounds", bounds.bottom > viewport.top)
        return true to (bounds.bottom - viewport.bottom)
    }

    private fun assertExpectedViewportIntersection(full: Rect, clipped: Rect, viewport: Rect) {
        assertEquals("Tall row top unexpectedly clipped", maxOf(full.top, viewport.top), clipped.top, 1f)
        assertEquals("Tall row bottom unexpectedly clipped", minOf(full.bottom, viewport.bottom), clipped.bottom, 1f)
    }

    private fun assertPinnedHeader(list: SemanticsNodeInteraction, search: SemanticsNodeInteraction): Rect {
        search.assertIsFocused().assertIsDisplayed()
        val header = assertFullBounds(search)
        val viewport = list.fetchSemanticsNode().boundsInRoot
        if (header.right <= viewport.left) {
            // Wide landscape: search and results share the same top, without overlapping.
            assertEquals("Search is not aligned with results", viewport.top, header.top, 1f)
        } else {
            // Portrait: the fixed header ends exactly where the scrolling viewport starts.
            assertEquals("Search is not pinned above results", viewport.top, header.bottom, 1f)
        }
        return header
    }

    private enum class TallRowAnchor { TOP, BOTTOM }

    private fun assertVisibleRow(
        list: SemanticsNodeInteraction,
        search: SemanticsNodeInteraction,
        row: SemanticsNodeInteraction,
        tallRowAnchor: TallRowAnchor = TallRowAnchor.TOP,
    ) {
        search.assertIsDisplayed()
        row.assertIsDisplayed()
        val viewport = list.fetchSemanticsNode().boundsInRoot
        val headerBounds = assertFullBounds(search)
        val fullRow = unclippedBoundsPx(row)
        val clippedRow = row.fetchSemanticsNode().boundsInRoot
        assertTrue(clippedRow.width > 0f && clippedRow.height > 0f)
        assertEquals(fullRow.width, clippedRow.width, 1f)
        assertTrue(
            "Row overlaps fixed search: $clippedRow / $headerBounds",
            clippedRow.top >= headerBounds.bottom || clippedRow.left >= headerBounds.right,
        )
        assertTrue(
            "Row outside horizontal viewport",
            clippedRow.left >= viewport.left && clippedRow.right <= viewport.right,
        )
        if (fullRow.height <= viewport.height + 1f) {
            assertEquals(fullRow.height, clippedRow.height, 1f)
            assertTrue(
                "Row outside vertical viewport: $clippedRow / $viewport",
                clippedRow.top >= viewport.top && clippedRow.bottom <= viewport.bottom,
            )
        } else {
            assertExpectedViewportIntersection(fullRow, clippedRow, viewport)
            val anchored = when (tallRowAnchor) {
                TallRowAnchor.TOP -> {
                    val topPaddingPx = row.fetchSemanticsNode().layoutInfo.density.run { 4.dp.toPx() }
                    abs(fullRow.top - (viewport.top + topPaddingPx)) <= 2f
                }
                TallRowAnchor.BOTTOM -> abs(fullRow.bottom - viewport.bottom) <= 2f
            }
            assertTrue(
                "Tall row is not anchored ($tallRowAnchor) in visible viewport: $fullRow / $clippedRow / $viewport",
                clippedRow.top >= viewport.top && clippedRow.bottom <= viewport.bottom && anchored,
            )
        }
    }

    private fun unclippedBoundsPx(node: SemanticsNodeInteraction): Rect {
        val full = node.getUnclippedBoundsInRoot()
        return node.fetchSemanticsNode().layoutInfo.density.run {
            Rect(full.left.toPx(), full.top.toPx(), full.right.toPx(), full.bottom.toPx())
        }
    }

    private fun assertFullBounds(node: SemanticsNodeInteraction): Rect {
        val full = unclippedBoundsPx(node)
        val clipped = node.fetchSemanticsNode().boundsInRoot
        assertTrue(clipped.width > 0f && clipped.height > 0f)
        assertEquals(full.width, clipped.width, 1f)
        assertEquals(full.height, clipped.height, 1f)
        return clipped
    }

    private fun regionOption(name: String) =
        hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)

    private fun restoreSetting(namespace: String, key: String, value: String) {
        shell(if (value == "null") "settings delete $namespace $key" else "settings put $namespace $key $value")
    }

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        check(value == null || pattern.matches(value))
        return value
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private companion object {
        const val SEARCH = "region-picker-search"
        const val TIMEOUT = 30_000L
    }
}
