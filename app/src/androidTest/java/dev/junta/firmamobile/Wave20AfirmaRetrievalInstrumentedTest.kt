package dev.junta.firmamobile

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt
import dev.junta.firmamobile.ui.ExternalAfirmaFetchDialog
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave20AfirmaRetrievalInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun reviewAndTerminalDetailsRemainAccessibleAtDoubleFontScale() {
        val server = "https://retrieve.example/" + "request-path/".repeat(12)
        val destination = "https://recipient.example/" + "response-path/".repeat(12)
        val review = ExternalAfirmaFetchPrompt(UUID.randomUUID(), server, destination, AfirmaServletOperation.SIGN)
        val state = mutableStateOf(review)
        var confirms = 0
        var dismisses = 0
        withWave14Content({
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ExternalAfirmaFetchDialog(state.value, {
                    confirms++
                    state.value = review.copy(loading = true)
                }, { dismisses++ })
            }
        }) { activity ->
            fun show(id: Int) = rule.onNodeWithText(activity.getString(id)).performScrollTo().assertIsDisplayed()
            show(R.string.wave20_retrieval_review)
            rule.onNodeWithText(server, substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(destination, substring = true).performScrollTo().assertIsDisplayed()
            rule.mainClock.advanceTimeBy(1_000)
            rule.onNodeWithTag("external-afirma-fetch-confirm").performClick()
            show(R.string.afirma_retrieval_loading)
            rule.onNodeWithTag("afirma-retrieval-status")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            rule.onNodeWithTag("external-afirma-fetch-confirm").assertDoesNotExist()
            rule.onNodeWithText(server, substring = true).assertDoesNotExist()
            val toggle = rule.onNodeWithTag("afirma-retrieval-details-toggle")
            toggle.performScrollTo().performClick()
            rule.onNodeWithText(server, substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("external-afirma-fetch-dismiss").performClick()
            rule.runOnIdle { state.value = review.copy(problem = AfirmaRetrievalProblem.CANCELLED) }
            show(R.string.wave20_retrieval_cancelled_next)
            rule.onNodeWithText(server, substring = true).assertDoesNotExist()
            toggle.performScrollTo().performClick()
            rule.onNodeWithText(destination, substring = true).performScrollTo().assertIsDisplayed()
            toggle.performScrollTo().performClick()
            rule.onNodeWithText(destination, substring = true).assertDoesNotExist()
            rule.onNodeWithTag("external-afirma-fetch-dismiss").performClick()
            rule.runOnIdle { assertEquals(1, confirms); assertEquals(2, dismisses) }
        }
    }
}
