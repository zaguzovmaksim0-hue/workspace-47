package dev.junta.firmamobile.ui

import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Astra13PopupConfirmationLandscapeTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun allTranslationsFitTheNarrowReviewAtDoubleFont() = checkTranslations()

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun allTranslationsFitTheShortReviewAtDoubleFont() = checkTranslations()

    private fun checkTranslations() {
        val previous = app.resources.configuration.fontScale
        RuntimeEnvironment.setFontScale(2f)
        try {
            val random = Random(13_002)
            val languages = listOf("es", "ca", "eu", "gl", "en").shuffled(random)
            var language by mutableStateOf(languages.first())
            val actions = mutableListOf<String>()
            rule.setContent {
                CompositionLocalProvider(LocalResources provides localized(language)) {
                    JuntaFirmaTheme {
                        BrowserPopupConfirmationDialog({ actions += "open" }, { actions += "cancel" })
                    }
                }
            }
            for (lang in languages) {
                rule.runOnIdle { language = lang }
                val before = actions.size
                val resources = localized(lang)
                checkPrompt(resources)
                rule.runOnIdle { assertEquals("Reading must not decide", before, actions.size) }
                val open = random.nextBoolean()
                val action = if (open) {
                    rule.onNodeWithText(resources.getString(R.string.browser_popup_confirmation_open))
                } else {
                    rule.onNodeWithTag("browser-popup-cancel")
                }
                action.performClick()
                rule.runOnIdle {
                    assertEquals(before + 1, actions.size)
                    assertEquals(if (open) "open" else "cancel", actions.last())
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(previous)
        }
    }

    private fun checkPrompt(resources: Resources) {
        val title = resources.getString(R.string.browser_popup_confirmation_title)
        val message = resources.getString(R.string.browser_popup_confirmation_message)
        val paragraphs = message.split("\n\n")
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs.all { it.isNotBlank() })
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        val review = rule.onNode(hasScrollAction())
        val titleNode = rule.onNodeWithText(title, useUnmergedTree = true)
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        rule.onAllNodes(heading, useUnmergedTree = true).assertCountEquals(1)
        titleNode.performScrollTo().assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()))
            .assert(hasAnyAncestor(heading))
        val reviewBounds = review.getUnclippedBoundsInRoot()
        assertTrue(reviewBounds.height > 0.dp)
        for (label in listOf(title, message)) {
            val node = rule.onNodeWithText(label, useUnmergedTree = true)
            node.assert(hasAnyAncestor(hasScrollAction()))
            assertEquals(reviewBounds.width, node.getUnclippedBoundsInRoot().width)
            assertFullText(label)
        }

        val confirm = resources.getString(R.string.browser_popup_confirmation_open)
        val cancel = resources.getString(R.string.browser_popup_confirmation_cancel)
        val fixed = listOf(confirm, cancel).map { label ->
            val control = rule.onNodeWithText(label).assertIsDisplayed().assertHasClickAction()
            assertFullText(label)
            control.getUnclippedBoundsInRoot().also { bounds ->
                assertTrue(label, bounds.width >= 48.dp && bounds.height >= 48.dp)
                assertTrue(label, reviewBounds.bottom <= bounds.top)
            }
        }
        review.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        rule.waitForIdle()
        val last = rule.onNodeWithText(message, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Final paragraph must scroll fully into reach", last.bottom <= reviewBounds.bottom + 1.dp)
        for ((index, label) in listOf(confirm, cancel).withIndex()) {
            assertEquals(fixed[index], rule.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot())
        }
    }

    private fun assertFullText(label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
        assertEquals(label, layout.layoutInput.text.text)
        assertTrue(label, layout.layoutInput.constraints.hasBoundedWidth && layout.layoutInput.softWrap)
        assertFalse(label, layout.hasVisualOverflow)
        assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private fun localized(language: String) = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
    ).resources
}
