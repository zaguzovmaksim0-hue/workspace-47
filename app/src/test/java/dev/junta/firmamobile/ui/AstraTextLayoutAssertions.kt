package dev.junta.firmamobile.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment

private const val LAYOUT_TOLERANCE_PX = 1f
private const val BOUNDS_TOLERANCE_DP = 1f

/**
 * Verifies complete text coverage and physical line geometry on API 36 without relying on
 * [TextLayoutResult.hasVisualOverflow], which can report false positives from fractional metrics.
 */
internal fun assertTextLayoutReadable(
    layout: TextLayoutResult,
    expectedText: String? = null,
    requireBoundedWidth: Boolean = false,
    expectedFontScale: Float? = null,
) {
    val text = layout.layoutInput.text.text
    if (expectedText != null) assertEquals(expectedText, text)
    if (expectedFontScale != null) {
        assertEquals(expectedFontScale, layout.layoutInput.density.fontScale, 0f)
    }
    if (requireBoundedWidth) {
        assertTrue("Unbounded text width: $text", layout.layoutInput.constraints.hasBoundedWidth)
        assertTrue("Soft wrap disabled: $text", layout.layoutInput.softWrap)
    }
    if (text.isEmpty()) return
    assertTrue("Expected at least one line: $text", layout.lineCount > 0)
    assertEquals("Incomplete text coverage: $text", text.length, layout.getLineEnd(layout.lineCount - 1))
    for (line in 0 until layout.lineCount) {
        assertFalse("Ellipsized text: $text", layout.isLineEllipsized(line))
        assertTrue("Clipped left: $text", layout.getLineLeft(line) >= -LAYOUT_TOLERANCE_PX)
        assertTrue("Clipped right: $text", layout.getLineRight(line) <= layout.size.width + LAYOUT_TOLERANCE_PX)
        assertTrue("Clipped top: $text", layout.getLineTop(line) >= -LAYOUT_TOLERANCE_PX)
        assertTrue("Clipped bottom: $text", layout.getLineBottom(line) <= layout.size.height + LAYOUT_TOLERANCE_PX)
    }
}

internal fun assertNodeTextReadable(
    node: SemanticsNodeInteraction,
    expectedText: String? = null,
    requireBoundedWidth: Boolean = false,
    expectedFontScale: Float? = null,
) {
    val layouts = mutableListOf<TextLayoutResult>()
    node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
    assertTrue("Expected TextLayoutResult for ${expectedText ?: "node"}", layouts.isNotEmpty())
    layouts.forEach { layout ->
        assertTextLayoutReadable(layout, expectedText, requireBoundedWidth, expectedFontScale)
    }
}

internal fun assertAllTextLayoutsReadable(
    nodes: SemanticsNodeInteractionCollection,
    minNonEmptyNodes: Int = 1,
    requireBoundedWidth: Boolean = false,
    expectedFontScale: Float? = null,
) {
    val semanticsNodes = nodes.fetchSemanticsNodes()
    assertTrue("Expected at least $minNonEmptyNodes text nodes", semanticsNodes.size >= minNonEmptyNodes)
    var nonEmptyCount = 0
    semanticsNodes.indices.forEach { index ->
        val layouts = mutableListOf<TextLayoutResult>()
        nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertTrue("Missing TextLayoutResult at index $index", layouts.isNotEmpty())
        layouts.forEach { layout ->
            if (layout.layoutInput.text.text.isNotEmpty()) nonEmptyCount++
            assertTextLayoutReadable(
                layout = layout,
                requireBoundedWidth = requireBoundedWidth,
                expectedFontScale = expectedFontScale,
            )
        }
    }
    assertTrue("Expected at least $minNonEmptyNodes non-empty text layouts", nonEmptyCount >= minNonEmptyNodes)
}

internal fun assertScrollIntervalReachable(
    scroll: SemanticsNodeInteraction,
    nodes: List<SemanticsNodeInteraction>,
    waitForIdle: () -> Unit,
) {
    val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
    val maximum = range.maxValue()
    if (maximum > 0f) {
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -maximum) }
        waitForIdle()
    }
    val viewport = scroll.getUnclippedBoundsInRoot()
    assertTrue(viewport.width > 0.dp && viewport.height > 0.dp)
    val tolerance = BOUNDS_TOLERANCE_DP.dp
    for (node in nodes) {
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(bounds.top >= viewport.top - tolerance)
        assertTrue(bounds.left >= viewport.left - tolerance && bounds.right <= viewport.right + tolerance)
    }
    if (maximum > 0f) {
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, maximum)) }
        waitForIdle()
    }
    for (node in nodes) {
        assertTrue(node.getUnclippedBoundsInRoot().bottom <= viewport.bottom + tolerance)
        node.performScrollTo().assertIsDisplayed()
        if (maximum > 0f) {
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, maximum) }
            waitForIdle()
        }
    }
}

internal fun withTestFontScale(scale: Float, block: () -> Unit) {
    val original = RuntimeEnvironment.getApplication().resources.configuration.fontScale
    RuntimeEnvironment.setFontScale(scale)
    try {
        block()
    } finally {
        RuntimeEnvironment.setFontScale(original)
    }
}
