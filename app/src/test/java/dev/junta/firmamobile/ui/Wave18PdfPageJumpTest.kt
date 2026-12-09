package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave18PdfPageJumpTest {
    @get:Rule val rule = createComposeRule()

    @Test fun seededJumpPreservesPageCountAndAttemptAndRejectsInvalidInput() {
        val random = Random(1804)
        repeat(1_000) {
            val count = random.nextInt(1, 2_001)
            val current = random.nextInt(1, count + 1)
            val target = random.nextInt(1, count + 1)
            val before = checkNotNull(PdfPreviewPagePolicy.initial().withPageCount(count)
                .jumpToPage(current.toString())).retry()
            val jumped = checkNotNull(before.jumpToPage(target.toString()))
            assertEquals(target - 1, jumped.page)
            assertEquals(count, jumped.pageCount)
            assertEquals(before.attempt, jumped.attempt)
            assertEquals(jumped.page, jumped.retry().page)
            assertEquals(jumped.attempt + 1, jumped.retry().attempt)
            for (invalid in listOf("", " ", "0", "-1", "+1", "1.0", "1e0", "1x",
                " 1", "1 ", "2147483648", "999999999999999999999", (count + 1).toString())) {
                assertNull(before.jumpToPage(invalid))
                assertEquals(current - 1, before.page)
            }
            assertEquals(before, before.jumpToPage(current.toString()))
            val newSource = PdfPreviewPagePolicy.initial()
            assertNull(newSource.jumpToPage(target.toString()))
            assertEquals(0, newSource.page)
            assertEquals(0L, newSource.attempt)
        }
    }

    @Test fun singlePageAndUnknownCounts() {
        assertNull(PdfPreviewPagePolicy.initial().jumpToPage("1"))
        assertNull(PdfPreviewPagePolicy.initial().withPageCount(-1).jumpToPage("1"))
        val single = PdfPreviewPagePolicy.initial().withPageCount(1)
        assertEquals(single, single.jumpToPage("1"))
        assertNull(single.jumpToPage("2"))
    }

    @Test fun noControlsForUnknownOrSinglePage() {
        val count = mutableStateOf(0)
        rule.setContent { PdfPreviewJumpControls(count.value) { error("Unexpected jump") } }
        rule.onNodeWithTag("pdf-preview-jump").assertDoesNotExist()
        rule.runOnIdle { count.value = 1 }
        rule.onNodeWithTag("pdf-preview-jump").assertDoesNotExist()
        rule.runOnIdle { count.value = 2 }
        rule.onNodeWithTag("pdf-preview-jump").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp")
    fun invalidCancelAndImeDoneAtDoubleScaleInLandscape() {
        var state = PdfPreviewPagePolicy.initial().withPageCount(20)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        PdfPreviewJumpControls(20) { raw ->
                            val target = state.jumpToPage(raw)
                            if (target != null) state = target
                            target != null
                        }
                    }
                }
            }
        }
        click("jump")
        click("jump-go")
        rule.onNodeWithTag("pdf-preview-jump-error", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, state.page) }
        click("jump-cancel")
        rule.onNodeWithTag("pdf-preview-jump-input").assertDoesNotExist()
        click("jump")
        val input = rule.onNodeWithTag("pdf-preview-jump-input")
        input.performScrollTo().performTextReplacement("19")
        input.performImeAction()
        rule.onNodeWithTag("pdf-preview-jump-input").assertDoesNotExist()
        rule.runOnIdle { assertEquals(18, state.page) }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag("pdf-preview-$tag").performScrollTo().assertIsDisplayed().performClick()
    }
}
