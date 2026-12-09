package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h640dp")
class Wave19BrowserNoticeLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun layoutPolicyMatrixAndBoundary() {
        for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            for (width in listOf(279f, 280f, 288f, 320f, 600f)) {
                for (fits in listOf(true, false)) {
                    assertEquals(
                        scale != 1f || width < 280f || !fits,
                        BrowserNoticeLayoutPolicy.useStacked(scale, width, fits),
                    )
                }
            }
        }
    }

    @Test
    fun shortNoticeAt320DpKeepsRetryBesideText() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                JuntaFirmaTheme {
                    Box(Modifier.width(320.dp)) {
                        BrowserNoticeBanner("Error.", {})
                    }
                }
            }
        }
        val text = rule.onNodeWithText("Error.").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val retry = rule.onNodeWithContentDescription(label(R.string.browser_retry))
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        assertTrue(text.right <= retry.left)
        assertTrue(text.top >= retry.top && text.bottom <= retry.bottom)
        assertEquals(0, rule.onAllNodesWithText(label(R.string.wave19_browser_notice_expand)).fetchSemanticsNodes().size)
    }

    @Test
    fun seededMessagesRemainReadableAndRetryFiresOnceAcrossLayouts() {
        val random = Random(1901)
        val samples = listOf("Error.", "No se pudo cargar el portal.") + List(4) {
            List(random.nextInt(15, 50)) { "Compruebe" }.joinToString(" ") + " Fin."
        }
        val scale = mutableStateOf(1f)
        val width = mutableStateOf(320.dp)
        val message = mutableStateOf(samples.first())
        var retries = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                JuntaFirmaTheme {
                    Box(Modifier.width(width.value)) {
                        BrowserNoticeBanner(message.value, { retries++ })
                    }
                }
            }
        }
        var expectedRetries = 0
        for (font in listOf(1f, 1.3f, 1.5f, 2f)) {
            for (size in listOf(320.dp, 600.dp)) {
                for (sample in samples) {
                    rule.runOnIdle {
                        scale.value = font
                        width.value = size
                        message.value = sample
                    }
                    val expand = rule.onNodeWithText(label(R.string.wave19_browser_notice_expand))
                    val needsExpansion = rule.onAllNodesWithText(label(R.string.wave19_browser_notice_expand))
                        .fetchSemanticsNodes().isNotEmpty()
                    if (needsExpansion) expand.performClick()
                    val text = rule.onNodeWithText(sample, useUnmergedTree = true)
                    val results = mutableListOf<TextLayoutResult>()
                    text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                    assertTrue(results.isNotEmpty())
                    assertTrue(results.none { it.hasVisualOverflow })
                    assertEquals(sample.length, results.single().let { it.getLineEnd(it.lineCount - 1) })
                    rule.onNodeWithContentDescription(label(R.string.browser_retry))
                        .assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
                    expectedRetries++
                    rule.runOnIdle { assertEquals(expectedRetries, retries) }
                    if (needsExpansion) {
                        rule.onNodeWithText(label(R.string.wave19_browser_notice_collapse)).performClick()
                        expand.assertIsDisplayed()
                    }
                }
            }
        }
    }

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)
}
