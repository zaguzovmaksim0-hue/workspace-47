package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
@Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
class Wave20PortalSigningStatusTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun allCodesHaveAnExplicitNextStepAndOnlyTerminalStatesCanClose() {
        val expected = mapOf(
            SigningErrorCode.INVALID_REQUEST to R.string.wave20_signing_review,
            SigningErrorCode.REQUEST_TOO_LARGE to R.string.wave20_signing_options,
            SigningErrorCode.REQUEST_EXPIRED to R.string.wave20_signing_check,
            SigningErrorCode.PROFILE_NOT_ACTIVE to R.string.wave20_signing_options,
            SigningErrorCode.ORIGIN_NOT_ALLOWED to R.string.wave20_signing_options,
            SigningErrorCode.NAVIGATION_CHANGED to R.string.wave20_signing_check,
            SigningErrorCode.PAYLOAD_CHANGED to R.string.wave20_signing_review,
            SigningErrorCode.CERTIFICATE_LOCKED to R.string.wave20_signing_unlock,
            SigningErrorCode.UNSUPPORTED_PROTOCOL to R.string.wave20_signing_options,
            SigningErrorCode.UNOBSERVED_CONTRACT to R.string.wave20_signing_options,
            SigningErrorCode.SESSION_EXPIRED to R.string.wave20_signing_check,
            SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE to R.string.wave20_signing_later,
            SigningErrorCode.NETWORK_RESULT_UNCERTAIN to R.string.wave20_signing_check,
            SigningErrorCode.LOCAL_SIGNATURE_FAILED to R.string.wave20_signing_check,
            SigningErrorCode.PROTOCOL_FAILED to R.string.wave20_signing_check,
            SigningErrorCode.RESULT_DELIVERY_FAILED to R.string.wave20_signing_check,
            SigningErrorCode.USER_CANCELLED to R.string.wave20_signing_return,
            SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY to R.string.wave20_signing_key,
        )
        assertEquals(SigningErrorCode.entries.toSet(), expected.keys)
        for (code in SigningErrorCode.entries) {
            for (requestId in listOf(id, null)) {
                val copy = requireNotNull(portalSigningStatusCopy(SigningUiState.Failed(requestId, code)))
                assertEquals(code.name, expected.getValue(code), copy.nextStep)
                assertTrue(code.name, copy.terminal)
                assertTrue(label(copy.nextStep).isNotBlank())
                if (copy.nextStep == R.string.wave20_signing_check) {
                    assertEquals(
                        "Comprueba tu expediente o justificante en el portal antes de volver a firmar.",
                        label(copy.nextStep),
                    )
                }
            }
        }
        for (code in listOf(
            SigningErrorCode.REQUEST_EXPIRED, SigningErrorCode.NETWORK_RESULT_UNCERTAIN,
            SigningErrorCode.RESULT_DELIVERY_FAILED,
        )) {
            assertEquals(
                R.string.wave20_signing_uncertain,
                requireNotNull(portalSigningStatusCopy(SigningUiState.Failed(id, code))).title,
            )
        }
        val signing = requireNotNull(portalSigningStatusCopy(SigningUiState.Signing(id)))
        val connecting = requireNotNull(portalSigningStatusCopy(SigningUiState.ConnectingSecurely(id)))
        assertFalse(signing.terminal)
        assertFalse(connecting.terminal)
        assertNotEquals(signing.title, connecting.title)
        val completed = requireNotNull(portalSigningStatusCopy(SigningUiState.Completed(id)))
        assertTrue(completed.terminal)
        assertEquals(R.string.signing_completed_copy, completed.summary)
        assertEquals(R.string.wave20_signing_receipt, completed.nextStep)
        assertTrue(label(completed.summary).contains("Comprueba que el portal ha aceptado"))
        assertTrue(label(completed.nextStep).contains("si está disponible"))
        assertNull(portalSigningStatusCopy(SigningUiState.Idle))
        assertNull(portalSigningStatusCopy(SigningUiState.AwaitingConfirmation(
            id, "example.invalid", "Fixture", CompatibilityStatus.VERIFIED_E2E,
            "Synthetic operation", "CAdES", "SHA256withRSA", "Fixture", false,
        )))
    }

    @Test
    fun progressAndTerminalActionsRemainReachableAtDoubleFontScale() {
        RuntimeEnvironment.setFontScale(2f)
        val state = mutableStateOf<SigningUiState>(SigningUiState.ConnectingSecurely(id))
        var closes = 0
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
            ) {
                JuntaFirmaTheme { SigningStatusDialog(state.value) { closes++ } }
            }
        }
        for (active in listOf(SigningUiState.ConnectingSecurely(id), SigningUiState.Signing(id))) {
            rule.runOnIdle { state.value = active }
            rule.onNodeWithTag("signing-status-progress", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            val anyLiveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
            val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            rule.onAllNodes(anyLiveRegion, useUnmergedTree = true).assertCountEquals(1)
            val summary = label(requireNotNull(portalSigningStatusCopy(active)).summary)
            rule.onNode(polite, useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed().assertTextEquals(summary)
            rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(label(R.string.close)).assertDoesNotExist()
        }
        rule.runOnIdle {
            assertEquals(0, closes)
            state.value = SigningUiState.Failed(id, SigningErrorCode.NETWORK_RESULT_UNCERTAIN)
        }
        val close = rule.onNodeWithText(label(R.string.close))
        close.assertIsDisplayed()
        rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("signing-error-details").assertDoesNotExist()
        rule.onNodeWithTag("signing-error-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("signing-error-details").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(label(R.string.signing_closed_error_code, "NETWORK_RESULT_UNCERTAIN"))
            .performScrollTo().assertIsDisplayed()
        close.assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(1, closes)
            state.value = SigningUiState.Completed(id)
        }
        rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
        close.assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(2, closes)
            state.value = SigningUiState.Idle
        }
        close.assertDoesNotExist()
    }

    @Test
    fun browserFailuresShareAccessibleNextStepsAndResetDetailsAtDoubleFontScale() {
        RuntimeEnvironment.setFontScale(2f)
        val state = mutableStateOf<SigningUiState>(SigningUiState.Failed(id, SigningErrorCode.NETWORK_RESULT_UNCERTAIN))
        var closes = 0
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
            ) {
                JuntaFirmaTheme { browserSigningStatus(state.value) { closes++ } }
            }
        }
        val close = rule.onNodeWithText(label(R.string.close))
        val details = rule.onNodeWithTag("signing-error-details")
        val toggle = rule.onNodeWithTag("signing-error-details-toggle")
        val cases = listOf(
            Triple(
                SigningErrorCode.NETWORK_RESULT_UNCERTAIN, R.string.wave20_signing_uncertain,
                R.string.wave20_signing_check,
            ),
            Triple(
                SigningErrorCode.RESULT_DELIVERY_FAILED, R.string.wave20_signing_uncertain,
                R.string.wave20_signing_check,
            ),
            Triple(
                SigningErrorCode.REQUEST_EXPIRED, R.string.wave20_signing_uncertain,
                R.string.wave20_signing_check,
            ),
            Triple(
                SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE, R.string.signing_failed_title,
                R.string.wave20_signing_later,
            ),
            Triple(
                SigningErrorCode.PROTOCOL_FAILED, R.string.signing_failed_title,
                R.string.wave20_signing_check,
            ),
            Triple(
                SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY, R.string.signing_failed_title,
                R.string.wave20_signing_key,
            ),
            Triple(
                SigningErrorCode.USER_CANCELLED, R.string.wave14_status_cancelled,
                R.string.wave20_signing_return,
            ),
        )
        for ((code, title, step) in cases) {
            rule.runOnIdle { state.value = SigningUiState.Failed(id, code) }
            rule.onNodeWithText(label(title)).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(label(browserFailureSummaryRes(code))).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(label(step)).assertIsDisplayed()
            rule.onNodeWithTag("signing-status-progress").assertDoesNotExist()
            details.assertDoesNotExist()
            toggle.performScrollTo().performClick()
            details.performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(label(R.string.signing_closed_error_code, code.name))
                .performScrollTo().assertIsDisplayed()
            close.assertIsDisplayed()
        }
        rule.runOnIdle {
            state.value = SigningUiState.Failed(UUID(20L, 4L), SigningErrorCode.USER_CANCELLED)
        }
        details.assertDoesNotExist()
        close.performClick()
        rule.runOnIdle {
            assertEquals(1, closes)
            state.value = SigningUiState.Idle
        }
        close.assertDoesNotExist()
    }

    private fun label(res: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(res, *args)

    private val id = UUID.fromString("123e4567-e89b-42d3-a456-426614174020")
}
