package dev.junta.firmamobile.ui.assistant

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-w412dp-h915dp-port", sdk = [35])
class AssistantDiscoveryTest {
    @get:Rule val rule = createComposeRule()

    @Test fun narrowLargeTypeStacksAllFourActionsAndKeepsEveryTopicReachable() {
        show(320.dp, 2f)
        val tags = assistantShortcuts.map { "example-" + it.first } + Topic.entries.map { "topic-" + it.name }
        val viewport = rule.onNodeWithTag("assistant").getUnclippedBoundsInRoot()
        val bounds = tags.map { node(it).getUnclippedBoundsInRoot() }
        bounds.forEach {
            assertTrue(it.left >= viewport.left && it.right <= viewport.right)
            assertTrue(it.height >= 48.dp)
        }
        bounds.zipWithNext().forEach { (first, second) -> assertTrue(first.bottom <= second.top) }
        tags.forEach { node(it).performScrollTo().assertIsDisplayed().assertHasClickAction() }
    }

    @Test fun wideActionsArePairedAndDoNotOverlap() {
        show(412.dp, 1f)
        val items = assistantShortcuts.map { node("example-" + it.first).getUnclippedBoundsInRoot() }
        items.chunked(2).forEach { (left, right) ->
            assertTrue(left.top == right.top && left.bottom == right.bottom)
            assertTrue(left.right <= right.left && left.height >= 48.dp)
        }
        assertTrue(items[1].bottom <= items[2].top)
    }

    @Test fun noResultsRecoverAndSearchDismissesTheKeyboardWithoutSubmittingAForm() {
        show(320.dp, 2f)
        node("search").performTextInput("zzz")
        click("browse")
        click("topic-WORK")
        click("all-topics")
        node("search").performScrollTo().performTextInput("SEPE")
        node("search").assertIsFocused().performImeAction()
        node("search").assertIsNotFocused()
        click("parocalc")
        node("next").assertExists()
        click("close")
        node("clear").assertWidthIsAtLeast(48.dp)
        click("clear")
        node("topic-WORK").assertExists()
        click("parocalc")
        node("next").assertExists()
    }

    private fun show(width: Dp, font: Float) {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                JuntaFirmaTheme {
                    AssistantScreen(onOpenPortal = { error("Unexpected portal") }, modifier = Modifier.width(width))
                }
            }
        }
    }

    private fun node(tag: String) = rule.onNodeWithTag("assistant-" + tag)

    private fun click(tag: String) {
        node(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
    }
}
