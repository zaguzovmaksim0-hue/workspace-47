package dev.junta.firmamobile.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra13ExternalFetchSaveableTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val random = Random(13_003)
    private val prompt = mutableStateOf(newRequest())
    private var confirmations = 0
    private var dismissals = 0

    @Test fun matchingLiveOperationRestoresDisclosureAndScrollWithoutFetching() = withTestFontScale(2f) {
        launch().use { scenario ->
            render(scenario)
            expandAndScroll()
            val offset = scroll()
            assertTrue(offset > 0)
            scenario.recreate()
            render(scenario)
            rule.onNodeWithTag(DETAILS).assertExists()
            assertEquals(offset, scroll(), 1f)
            assertEquals(0, confirmations)
            assertEquals(0, dismissals)
        }
    }

    @Test fun seededReplacementsAlwaysStartAtTheBeginningWithDetailsClosed() = withTestFontScale(2f) {
        launch().use { scenario ->
            render(scenario)
            val seedRequest = prompt.value
            val replacements = listOf(
                newRequest(), newRequest().copy(problem = AfirmaRetrievalProblem.CANCELLED),
                newRequest().copy(problem = AfirmaRetrievalProblem.INVALID),
            ).shuffled(random) + seedRequest
            for ((index, next) in replacements.withIndex()) {
                expandAndScroll()
                assertTrue(scroll() > 0)
                if (index % 2 == 0) scenario.recreate()
                rule.runOnIdle { prompt.value = next }
                if (index % 2 == 0) render(scenario)
                rule.onNodeWithTag(DETAILS).assertDoesNotExist()
                assertEquals(0f, scroll(), 1f)
            }
            expandAndScroll()
            rule.runOnIdle { prompt.value = seedRequest.copy(problem = AfirmaRetrievalProblem.EXPIRED) }
            rule.onNodeWithTag(DETAILS).assertDoesNotExist()
            assertEquals(0f, scroll(), 1f)
            assertEquals(0, confirmations)
            assertEquals(0, dismissals)
        }
    }

    @Test fun narrowReviewAndDetailsWrapAndRemainUsableAtDoubleFont() = exerciseLayout()

    @Test
    @Config(qualifiers = "eu-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeReviewAndDetailsWrapAndRemainUsableAtDoubleFont() = exerciseLayout()

    private fun exerciseLayout() = withTestFontScale(2f) {
        val app = RuntimeEnvironment.getApplication()
        prompt.value = newRequest().copy(problem = null)
        launch().use { scenario ->
            render(scenario)
            rule.mainClock.advanceTimeBy(1000L)
            assertAction(CONFIRM)
            assertAction(DISMISS)
            assertExpectedText(app.getString(R.string.wave13_afirma_download_question))
            assertExpectedText(app.getString(R.string.external_afirma_fetch_warning))
            val destinationNode = rule.onNodeWithText(DESTINATION, substring = true, useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
            assertNodeTextReadable(destinationNode, requireBoundedWidth = true, expectedFontScale = 2f)
            assertTextFits(minNonEmptyNodes = 6)

            rule.runOnIdle { prompt.value = prompt.value.copy(loading = true) }
            rule.onNodeWithTag(CONFIRM).assertDoesNotExist()
            rule.onNodeWithTag(TOGGLE).performScrollTo()
            assertAction(TOGGLE)
            expandAndScroll()
            assertAction(DISMISS)
            assertExpectedText(app.getString(R.string.wave13_afirma_loading))
            assertTextFits(minNonEmptyNodes = 6)
            rule.onNodeWithTag(DISMISS).performClick()
            rule.runOnIdle { assertEquals(1, dismissals); assertEquals(0, confirmations) }
        }
    }

    private fun assertExpectedText(expected: String) {
        val node = rule.onNodeWithText(expected, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertNodeTextReadable(node, expectedText = expected, requireBoundedWidth = true, expectedFontScale = 2f)
    }

    private fun expandAndScroll() {
        rule.onNodeWithTag(TOGGLE).performScrollTo().performClick()
        rule.onNodeWithText(DESTINATION, substring = true).performScrollTo().assertIsDisplayed()
    }

    private fun newRequest() = ExternalAfirmaFetchPrompt(
        UUID(random.nextLong(), random.nextLong()), "https://sede.example.es/justificante",
        DESTINATION, AfirmaServletOperation.SIGN, problem = AfirmaRetrievalProblem.UNAVAILABLE,
    )

    private fun scroll(): Float = rule.onNode(hasScrollAction(), true)
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun assertAction(tag: String) {
        rule.onNodeWithTag(tag).assertIsDisplayed().assertHasClickAction()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    private fun assertTextFits(minNonEmptyNodes: Int) {
        val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), true)
        assertAllTextLayoutsReadable(
            nodes = texts,
            minNonEmptyNodes = minNonEmptyNodes,
            requireBoundedWidth = true,
            expectedFontScale = 2f,
        )
    }

    private fun launch(): ActivityScenario<ComponentActivity> {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        return ActivityScenario.launch(Intent().setComponent(component))
    }

    private fun render(scenario: ActivityScenario<ComponentActivity>) {
        scenario.onActivity { activity ->
            activity.setContent {
                JuntaFirmaTheme { ExternalAfirmaFetchDialog(prompt.value, { confirmations++ }, { dismissals++ }) }
            }
        }
        rule.waitForIdle()
    }

    private companion object {
        const val DETAILS = "afirma-retrieval-details"
        const val TOGGLE = "afirma-retrieval-details-toggle"
        const val CONFIRM = "external-afirma-fetch-confirm"
        const val DISMISS = "external-afirma-fetch-dismiss"
        val DESTINATION = "https://registro.example.es/" + "acuse-del-portal/".repeat(8)
    }
}
