package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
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
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave20AfirmaRetrievalTest {
    @get:Rule val rule = createComposeRule()
    private val server = "https://retrieve.example/" + "long-path/".repeat(10)
    private val source = "https://portal.example"
    private val destination = "https://recipient.example"

    @Test fun externalReviewLoadingAndEveryTerminalOutcomeAtDoubleFontScale() {
        val review = ExternalAfirmaFetchPrompt(UUID.randomUUID(), server, destination, AfirmaServletOperation.SIGN)
        val state = mutableStateOf(review)
        var confirms = 0
        var dismisses = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    ExternalAfirmaFetchDialog(state.value, { confirms++ }, { dismisses++ })
                }
            }
        }
        show(R.string.wave20_retrieval_review)
        show(R.string.external_afirma_fetch_warning)
        rule.onNodeWithText(server, substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(destination, substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("afirma-retrieval-details-toggle").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag("external-afirma-fetch-confirm").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { assertEquals(1, confirms); state.value = review.copy(loading = true) }
        assertLoading()
        rule.onNodeWithTag("external-afirma-fetch-confirm").assertDoesNotExist()
        assertCollapsedAndReveal(server)
        rule.onNodeWithTag("external-afirma-fetch-dismiss").performSemanticsAction(SemanticsActions.OnClick)
        for ((problem, next) in terminalCases()) {
            rule.runOnIdle { state.value = review.copy(problem = problem) }
            show(next)
            rule.onNodeWithTag("afirma-retrieval-progress").assertDoesNotExist()
            rule.onNodeWithTag("external-afirma-fetch-confirm").assertDoesNotExist()
            assertCollapsedAndReveal(destination)
            rule.onNodeWithTag("external-afirma-fetch-dismiss").performSemanticsAction(SemanticsActions.OnClick)
        }
        rule.runOnIdle {
            assertEquals(1, confirms)
            assertEquals(1 + AfirmaRetrievalProblem.entries.size, dismisses)
        }
    }

    @Test fun internalRetrievalCancelsLoadingAndOnlyClosesTerminalStates() {
        val loading = AfirmaRetrievalPrompt(UUID.randomUUID(), source, server, true, null)
        val state = mutableStateOf(loading)
        var cancels = 0
        var closes = 0
        rule.setContent { JuntaFirmaTheme { AfirmaRetrievalDialog(state.value, { cancels++ }, { closes++ }) } }
        assertLoading()
        assertCollapsedAndReveal(source)
        rule.onNodeWithTag("afirma-retrieval-cancel").performSemanticsAction(SemanticsActions.OnClick)
        for ((problem, next) in terminalCases()) {
            rule.runOnIdle { state.value = loading.copy(loading = false, problem = problem) }
            show(next)
            rule.onNodeWithTag("afirma-retrieval-cancel").assertDoesNotExist()
            rule.onNodeWithTag("afirma-retrieval-progress").assertDoesNotExist()
            assertCollapsedAndReveal(server)
            rule.onNodeWithTag("afirma-retrieval-close").performSemanticsAction(SemanticsActions.OnClick)
        }
        rule.runOnIdle {
            assertEquals(1, cancels)
            assertEquals(AfirmaRetrievalProblem.entries.size, closes)
        }
    }

    private fun show(id: Int) {
        rule.onNodeWithText(RuntimeEnvironment.getApplication().getString(id))
            .performScrollTo().assertIsDisplayed()
    }

    private fun assertLoading() {
        val status = rule.onNodeWithTag("afirma-retrieval-status")
        status.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        show(R.string.afirma_retrieval_loading)
        assertTrue(RuntimeEnvironment.getApplication().getString(R.string.afirma_retrieval_loading)
            .contains("No certificate is being used yet"))
        rule.onNodeWithTag("afirma-retrieval-progress").performScrollTo().assertIsDisplayed()
    }

    private fun assertCollapsedAndReveal(value: String) {
        rule.onNodeWithText(value, substring = true).assertDoesNotExist()
        val toggle = rule.onNodeWithTag("afirma-retrieval-details-toggle")
        toggle.performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText(value, substring = true).performScrollTo().assertIsDisplayed()
        toggle.performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText(value, substring = true).assertDoesNotExist()
    }

    private fun terminalCases() = AfirmaRetrievalProblem.entries.map { problem ->
        problem to when (problem) {
            AfirmaRetrievalProblem.CANCELLED -> R.string.wave20_retrieval_cancelled_next
            AfirmaRetrievalProblem.EXPIRED -> R.string.wave20_retrieval_expired_next
            AfirmaRetrievalProblem.UNSUPPORTED -> R.string.wave20_retrieval_unsupported_next
            else -> R.string.wave20_retrieval_failed_next
        }
    }
}
