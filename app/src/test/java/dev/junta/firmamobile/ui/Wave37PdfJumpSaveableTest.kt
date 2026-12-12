package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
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
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h640dp")
class Wave37PdfJumpSaveableTest {
    @get:Rule val rule = createComposeRule()

    private val open get() = rule.onNodeWithTag("pdf-preview-jump")
    private val field get() = rule.onNodeWithTag("pdf-preview-jump-input")
    private val errorNode get() = rule.onNodeWithTag("pdf-preview-jump-error", useUnmergedTree = true)

    @Test fun restoreKeepsDraftAndPoliteErrorWithoutSubmittingAgain() {
        val submitted = mutableListOf<String>()
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            PdfPreviewJumpControls(8, page = 0) {
                submitted += it
                it == "1"
            }
        }
        open.performClick()
        field.performTextReplacement("9")
        field.performImeAction()
        restoration.emulateSavedInstanceStateRestore()
        assertDraft("9")
        errorNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.runOnIdle { assertEquals(listOf("9"), submitted) }

        field.performTextReplacement("1")
        errorNode.assertDoesNotExist()
        field.performImeAction()
        restoration.emulateSavedInstanceStateRestore()
        field.assertDoesNotExist()
        open.performClick()
        assertDraft("")
        errorNode.assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("9", "1"), submitted) }
    }

    @Test fun differentPageCountAtRestoreCannotResurrectOldErrorOrDraft() {
        // Intentionally not snapshot state: the count changes only when the new composition starts.
        var count = 8
        val restoration = StateRestorationTester(rule)
        restoration.setContent { PdfPreviewJumpControls(count) { false } }
        open.performClick()
        field.performTextReplacement("9")
        field.performImeAction()
        rule.runOnIdle { count = 4 }
        restoration.emulateSavedInstanceStateRestore()
        field.assertDoesNotExist()
        open.performClick()
        assertDraft("")
        errorNode.assertDoesNotExist()
    }

    @Test fun jumpToAnotherPageRetiresDraftAndReturnsFocus() {
        val page = mutableIntStateOf(0)
        rule.setContent {
            PdfPreviewJumpControls(8, page.intValue) {
                page.intValue = it.toInt() - 1
                true
            }
        }
        open.performClick()
        field.performTextReplacement("5")
        field.performImeAction()
        open.assertIsFocused()
        open.performClick()
        assertDraft("")
        field.performTextReplacement("4")
        rule.runOnIdle { page.intValue = 0 }
        field.assertDoesNotExist()
        open.performClick()
        assertDraft("")
    }

    @Test fun seededDraftAndErrorSurviveRestorationButNotCountChanges() {
        val count = mutableIntStateOf(8)
        val random = Random(3704)
        val restoration = StateRestorationTester(rule)
        restoration.setContent { PdfPreviewJumpControls(count.intValue) { false } }
        repeat(12) { iteration ->
            open.performClick()
            assertDraft("")
            errorNode.assertDoesNotExist()
            val draft = random.nextInt(1, 1000).toString()
            val rejected = random.nextBoolean()
            field.performTextReplacement(draft)
            if (rejected) field.performImeAction()
            if (iteration % 2 == 0) {
                restoration.emulateSavedInstanceStateRestore()
                assertDraft(draft)
                if (rejected) errorNode.assertExists() else errorNode.assertDoesNotExist()
            }
            rule.runOnIdle { count.intValue += random.nextInt(1, 8) }
            field.assertDoesNotExist()
        }
    }

    @Test fun narrowDoubleScaleFieldErrorAndButtonsKeepTheirWholeLabels() {
        RuntimeEnvironment.setFontScale(2f)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        PdfPreviewJumpControls(256) { false }
                    }
                }
            }
        }
        assertFullText(R.string.pdf_preview_jump_open)
        open.performClick()
        field.performTextReplacement("257")
        rule.onNodeWithTag("pdf-preview-jump-go").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertFullText(R.string.pdf_preview_jump_number)
        assertFullText(R.string.pdf_preview_jump_invalid, 256)
        assertFullText(R.string.pdf_preview_jump_go)
        assertFullText(R.string.pdf_preview_jump_cancel)
        rule.onNodeWithTag("pdf-preview-jump-cancel").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        open.assertExists()
    }

    @Test fun oversizedJumpDraftIsBoundedAcrossRestorationAndPreservesPolicy() {
        val policy = PdfPreviewPagePolicy.initial().withPageCount(256)
        val random = Random(3705)
        val cases = listOf(
            "0".repeat(64) + "1",
            "0".repeat(200) + "256",
            "0".repeat(200),
            "1" + "0".repeat(2000),
            " ".repeat(500),
            " ".repeat(80) + "5",
            "9".repeat(62) + "\uD83D\uDE00" + "9".repeat(40),
        ) + List(24) {
            when (random.nextInt(3)) {
                0 -> "0".repeat(random.nextInt(65, 200)) + random.nextInt(1, 512)
                1 -> " ".repeat(random.nextInt(0, 80)) + "9".repeat(random.nextInt(65, 300))
                else -> "0".repeat(random.nextInt(65, 140)) + "9".repeat(random.nextInt(11, 24))
            }
        }
        for (raw in cases) {
            val saved = pdfPageJumpSavedDraft(raw)
            assertTrue(saved.length <= 64)
            assertTrue(saved.isEmpty() || !saved.last().isHighSurrogate())
            assertEquals(policy.jumpToPage(raw), policy.jumpToPage(saved))
        }

        val jumped = mutableListOf<Int>()
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            PdfPreviewJumpControls(8, page = 0) { candidate ->
                val next = PdfPreviewPagePolicy.initial().withPageCount(8).jumpToPage(candidate)
                if (next != null) jumped += next.page
                next != null
            }
        }
        open.performClick()
        field.performTextReplacement("1" + "0".repeat(2000))
        // Bound the actual editor, not only the eventual saved-state copy. A clipped
        // value must still be rejected, even when the retained prefix is a page.
        assertDraft("1" + "0".repeat(62) + "…")
        field.performImeAction()
        errorNode.assertExists()

        restoration.emulateSavedInstanceStateRestore()
        val restored = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertTrue(restored.length <= 64)
        errorNode.assertExists()
        field.performImeAction()
        errorNode.assertExists()

        field.performTextReplacement("0".repeat(80) + "3")
        assertDraft("3")
        rule.runOnIdle { assertTrue(jumped.isEmpty()) }
        restoration.emulateSavedInstanceStateRestore()
        assertDraft("3")
        field.performImeAction()
        field.assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(2), jumped) }
    }

    @Test fun longDraftNeverChangesNavigationWhenEditedSavedOrRestored() {
        val random = Random(47064)
        val policy = PdfPreviewPagePolicy.initial().withPageCount(256)
        repeat(512) { index ->
            val prefix = "0".repeat(random.nextInt(65, 512))
            val page = random.nextInt(1, 257).toString()
            val raw = when (index % 4) {
                0 -> prefix + page
                1 -> page + prefix
                2 -> prefix + page + "x"
                else -> "0".repeat(62) + "📄" + prefix + page
            }
            val bounded = pdfPageJumpSavedDraft(raw)
            assertTrue(bounded.length <= 64)
            assertEquals(bounded, pdfPageJumpSavedDraft(bounded))
            assertEquals(policy.jumpToPage(raw), policy.jumpToPage(bounded))
        }
    }

    private fun assertDraft(expected: String) {
        assertEquals(expected, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    private fun assertFullText(id: Int, vararg args: Any) {
        val text = RuntimeEnvironment.getApplication().getString(id, *args)
        val results = mutableListOf<TextLayoutResult>()
        // The floating outlined-field label is transformed above its container; scroll the
        // control, not this decoration. The layout result describes the complete measured label.
        val renderedText = hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        rule.onNode(renderedText, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            assertTrue(it(results))
        }
        val layout = results.single()
        assertFalse(text, layout.hasVisualOverflow)
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
    }
}
