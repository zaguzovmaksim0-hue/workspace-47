package dev.junta.firmamobile.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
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
@Config(application = Application::class, sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra13RetrievalCompactTest {
    @get:Rule val rule = createComposeRule()
    private val initial = AfirmaRetrievalPrompt(
        UUID(13, 5), "https://portal.example.es", "https://document.example.es/" + "documento-largo/".repeat(12),
        loading = true, problem = null,
    )
    private val state = mutableStateOf(initial)
    private val events = mutableListOf<String>()

    @Test fun loadingOnNarrowScreenKeepsOneReviewAndCancelOutsideIt() = withTestFontScale(2f) {
        rule.setContent { JuntaFirmaTheme { AfirmaRetrievalDialog(initial, { events += "cancel" }, {}) } }
        assertLayout(R.string.wave13_afirma_loading, "cancel", expectedFontScale = 2f)
        tag("details-toggle").performScrollTo().performClick()
        tag("details").performScrollTo().assertIsDisplayed()
        val serverUrl = RuntimeEnvironment.getApplication().getString(
            R.string.afirma_retrieval_server,
            initial.retrievalEndpoint,
        )
        assertNodeTextReadable(
            rule.onNodeWithText(serverUrl, useUnmergedTree = true).performScrollTo().assertIsDisplayed(),
            expectedText = serverUrl,
            requireBoundedWidth = true,
            expectedFontScale = 2f,
        )
        assertNoTextOverflow(minNonEmptyNodes = 5, expectedFontScale = 2f)
        tag("cancel").assertIsDisplayed().performClick()
        assertEquals(listOf("cancel"), events)
    }

    @Test
    @Config(qualifiers = "ca-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeScrollsTheTitleEvenAtDefaultFontSize() {
        rule.setContent { JuntaFirmaTheme { AfirmaRetrievalDialog(initial, {}, {}) } }
        assertLayout(R.string.wave13_afirma_loading, "cancel", expectedFontScale = 1f)
    }

    @Test
    @Config(qualifiers = "eu-rES-w640dp-h360dp-land-mdpi")
    fun seededTerminalTransitionsPreserveStatusAndDoNotLeaveOldDetailsOpen() = withTestFontScale(2f) {
        rule.setContent { JuntaFirmaTheme { AfirmaRetrievalDialog(state.value, {}, { events += "close" }) } }
        val status = tag("status").fetchSemanticsNode().id
        val random = Random(13_005)
        for (problem in AfirmaRetrievalProblem.entries.shuffled(random)) {
            tag("details-toggle").performScrollTo().performClick()
            rule.runOnIdle { state.value = initial.copy(loading = false, problem = problem) }
            tag("details").assertDoesNotExist()
            assertEquals(status, tag("status").fetchSemanticsNode().id)
            assertLayout(R.string.wave13_afirma_stopped, "close", expectedFontScale = 2f)
            assertNodeTextReadable(
                tag("next-step").performScrollTo().assertIsDisplayed(),
                requireBoundedWidth = true,
                expectedFontScale = 2f,
            )
        }
        assertTrue(events.isEmpty())
        tag("close").performClick()
        assertEquals(listOf("close"), events)
    }

    @Test fun recreationRestoresTheReviewOnlyForTheSameOperationAndPhase() = withTestFontScale(2f) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.show(initial)
            tag("details-toggle").performScrollTo().performClick()
            val details = tag("details")
            details.performScrollTo()
            val savedScroll = scrollPosition()
            assertTrue(savedScroll > 0f)
            scenario.recreate()
            scenario.show(initial)
            details.assertExists()
            assertEquals(savedScroll, scrollPosition(), 1f)
            scenario.recreate()
            // Same UUID hash, different operation: saved review state cannot transfer.
            scenario.show(initial.copy(token = UUID(5, 13)))
            details.assertDoesNotExist()
            assertEquals(0f, scrollPosition(), 1f)
            tag("details-toggle").performScrollTo().performClick()
            scenario.recreate()
            scenario.show(initial.copy(token = UUID(5, 13), loading = false, problem = AfirmaRetrievalProblem.EXPIRED))
            details.assertDoesNotExist()
            assertEquals(0f, scrollPosition(), 1f)
        }
        assertTrue(events.isEmpty())
    }

    private fun ActivityScenario<ComponentActivity>.show(prompt: AfirmaRetrievalPrompt) = onActivity { activity ->
        activity.setContentView(ComposeView(activity).apply {
            id = android.R.id.custom
            setContent {
                JuntaFirmaTheme { AfirmaRetrievalDialog(prompt, { events += "cancel" }, { events += "close" }) }
            }
        })
    }

    private fun tag(id: String) = rule.onNodeWithTag("afirma-retrieval-$id", useUnmergedTree = true)

    private fun scrollPosition(): Float =
        rule.onNode(hasScrollAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun assertLayout(title: Int, action: String, expectedFontScale: Float) {
        val app = RuntimeEnvironment.getApplication()
        val titleText = app.getString(title)
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        val titleNode = rule.onNodeWithText(titleText, useUnmergedTree = true)
            .assert(hasAnyAncestor(hasScrollAction())).performScrollTo().assertIsDisplayed()
        assertNodeTextReadable(titleNode, titleText, requireBoundedWidth = true, expectedFontScale = expectedFontScale)
        val scroll = rule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        val fixed = tag(action).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertTrue(scroll.bottom > scroll.top && scroll.bottom <= fixed.getUnclippedBoundsInRoot().top)
        tag("details-toggle").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        rule.onAllNodes(polite, useUnmergedTree = true).assertCountEquals(1)
        val statusNode = tag("status").assert(polite).performScrollTo().assertIsDisplayed()
        assertNodeTextReadable(statusNode, requireBoundedWidth = true, expectedFontScale = expectedFontScale)
        assertNoTextOverflow(minNonEmptyNodes = 4, expectedFontScale = expectedFontScale)
    }

    private fun assertNoTextOverflow(minNonEmptyNodes: Int, expectedFontScale: Float) {
        val text = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), true)
        assertAllTextLayoutsReadable(
            nodes = text,
            minNonEmptyNodes = minNonEmptyNodes,
            requireBoundedWidth = true,
            expectedFontScale = expectedFontScale,
        )
    }
}
