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
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.ui.SigningStatusDialog
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave20PortalSigningStatusInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun activeProgressAndTerminalDetailsAtDoubleFontScale() {
        val id = UUID.fromString("123e4567-e89b-42d3-a456-426614174020")
        val state = mutableStateOf<SigningUiState>(SigningUiState.ConnectingSecurely(id))
        var closes = 0
        withWave14Content({
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
            ) {
                SigningStatusDialog(state.value) {
                    closes++
                    state.value = SigningUiState.Idle
                }
            }
        }) { activity ->
            val close = rule.onNodeWithText(activity.getString(R.string.close))
            for (active in listOf(SigningUiState.ConnectingSecurely(id), SigningUiState.Signing(id))) {
                rule.runOnIdle { state.value = active }
                rule.onNodeWithTag("signing-status-progress").performScrollTo().assertIsDisplayed()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                close.assertDoesNotExist()
            }
            rule.runOnIdle {
                assertEquals(0, closes)
                state.value = SigningUiState.Failed(id, SigningErrorCode.RESULT_DELIVERY_FAILED)
            }
            val details = rule.onNodeWithTag("signing-error-details")
            val toggle = rule.onNodeWithTag("signing-error-details-toggle")
            details.assertDoesNotExist()
            rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
            toggle.performScrollTo().performClick()
            details.performScrollTo().assertIsDisplayed()
            toggle.performScrollTo().performClick()
            details.assertDoesNotExist()
            close.assertIsDisplayed().performClick()
            rule.runOnIdle {
                assertEquals(1, closes)
                state.value = SigningUiState.Completed(id)
            }
            rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
            close.assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(2, closes) }
            close.assertDoesNotExist()
        }
    }
}
