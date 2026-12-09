package dev.junta.firmamobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.NavigationBlockReason
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.FuerteventuraPadesAdapter
import dev.junta.firmamobile.signing.GranCanariaPadesAdapter
import dev.junta.firmamobile.signing.MinecoPadesAdapter
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.signing.TransparenciaPadesAdapter
import dev.junta.firmamobile.signing.XuntaPadesTriPhaseAdapter
import dev.junta.firmamobile.testing.createComposeRule
import java.util.UUID
import kotlin.random.Random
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
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave14StatusCopyTest {
    @get:Rule val rule = createComposeRule()

    @Test fun cancellationIsNotASigningFailureAndDetailsDoNotCarryIntoTheNextOutcome() {
        val context = RuntimeEnvironment.getApplication()
        val request = UUID(14L, 3L)
        var state by mutableStateOf<SigningUiState>(
            SigningUiState.Failed(request, SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY),
        )
        var dismissals = 0
        rule.setContent { browserSigningStatus(state) { dismissals++ } }
        rule.onNodeWithText(context.getString(R.string.wave14_status_key)).assertExists()
        rule.onNodeWithText(context.getString(R.string.native_consent_show_details)).performClick()
        rule.onNodeWithText(context.getString(R.string.signing_closed_error_code, "UNSUPPORTED_CERTIFICATE_KEY"))
            .assertExists()
        rule.runOnIdle { state = SigningUiState.Failed(request, SigningErrorCode.USER_CANCELLED) }
        rule.onNodeWithText(context.getString(R.string.wave14_status_cancelled)).assertExists()
        rule.onNodeWithText(context.getString(R.string.signing_failed_title)).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.signing_closed_error_code, "USER_CANCELLED")).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.close)).performClick()
        rule.runOnIdle {
            assertEquals(1, dismissals)
            state = SigningUiState.Idle
        }
        rule.onNodeWithText(context.getString(R.string.wave14_status_cancelled)).assertDoesNotExist()
    }

    @Test fun compatibilityNeverEquatesAnAppCheckWithARealTransaction() {
        val expected = mapOf(
            CompatibilityStatus.VERIFIED_E2E to R.string.compatibility_status_verified_e2e,
            CompatibilityStatus.VERIFIED_CONTRACT to R.string.wave14_status_checked,
            CompatibilityStatus.EXPERIMENTAL to R.string.wave14_status_trial,
            CompatibilityStatus.BROWSE_ONLY to R.string.wave14_status_browse,
            CompatibilityStatus.UNSUPPORTED to R.string.compatibility_status_unsupported,
        )
        assertEquals(CompatibilityStatus.entries.toSet(), expected.keys)
        expected.forEach { (status, label) -> assertEquals(label, compatibilityStatusLabelRes(status)) }
        assertEquals(expected.size, expected.values.toSet().size)
    }

    @Test fun plainOperationLabelsKeepTheExactPortalAndNeverRewriteUnknownLiterals() {
        val expected = mapOf(
            FuerteventuraPadesAdapter.SAFE_DESCRIPTION to R.string.wave14_status_sign_fuerteventura,
            GranCanariaPadesAdapter.SAFE_DESCRIPTION to R.string.wave14_status_sign_gran_canaria,
            MinecoPadesAdapter.SAFE_DESCRIPTION to R.string.wave14_status_sign_mineco,
            TransparenciaPadesAdapter.SAFE_DESCRIPTION to R.string.wave14_status_sign_transparencia,
            XuntaPadesTriPhaseAdapter.SAFE_DESCRIPTION to R.string.wave14_status_sign_xunta,
        )
        val random = Random(1403)
        expected.forEach { (literal, label) ->
            assertEquals(label, operationSummaryLabelRes(literal))
            repeat(32) { assertNull(operationSummaryLabelRes("$literal ${random.nextInt()}")) }
        }
        assertNull(operationSummaryLabelRes("Stable contract"))
        assertEquals(R.string.wave14_status_unspecified, operationSummaryLabelRes("  "))
    }

    @Test fun everyFailureHasGuidanceAndUnknownDeliveryIsNeverPresentedAsCancelledOrSuccessful() {
        val codes = SigningErrorCode.entries
        assertTrue(codes.all { browserFailureSummaryRes(it) != 0 })
        val uncertain = mapOf(
            SigningErrorCode.NETWORK_RESULT_UNCERTAIN to R.string.signing_network_result_uncertain_copy,
            SigningErrorCode.RESULT_DELIVERY_FAILED to R.string.signing_result_delivery_failed_copy,
            SigningErrorCode.REQUEST_EXPIRED to R.string.signing_request_expired_copy,
        )
        uncertain.forEach { (code, label) -> assertEquals(label, browserFailureSummaryRes(code)) }
        assertEquals(R.string.wave14_status_key, browserFailureSummaryRes(SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY))
        assertEquals(R.string.wave14_status_cancelled, browserFailureTitleRes(SigningErrorCode.USER_CANCELLED))
        codes.filterNot { it == SigningErrorCode.USER_CANCELLED }.forEach {
            assertEquals(R.string.signing_failed_title, browserFailureTitleRes(it))
            assertNotEquals(browserFailureSummaryRes(SigningErrorCode.USER_CANCELLED), browserFailureSummaryRes(it))
        }
    }

    @Test fun failedCertificatePreparationSupersedesStalePageProgressNotANewAttempt() {
        val pending = BrowserPageStatusState(pageLoading = true, slowLoad = true)
        assertFalse(pending.hasTerminalLoadNotice)
        val failed = pending.copy(clientCertPreferenceState = ClientCertPreferenceBarrierState.FAILED)
        assertTrue(failed.hasTerminalLoadNotice)
        assertFalse(failed.copy(clientCertPreferenceState = ClientCertPreferenceBarrierState.READY).hasTerminalLoadNotice)
    }

    @Test fun pageNoticesAndSigningOwnershipAreIndependentAcrossBrowserStates() {
        val barriers = ClientCertPreferenceBarrierState.entries
        val errors = listOf(null) + BrowserErrorCode.entries
        val blocks = listOf(null) + NavigationBlockReason.entries
        val random = Random(140314)
        for (barrier in barriers) for (error in errors) for (block in blocks) for (compatibility in listOf(false, true)) {
            val state = BrowserPageStatusState(
                compatibilityError = compatibility, blockedReason = block, browserError = error,
                clientCertPreferenceState = barrier, pageLoading = random.nextBoolean(), slowLoad = random.nextBoolean(),
            )
            val terminal = compatibility || error != null || block != null || barrier == ClientCertPreferenceBarrierState.FAILED
            assertEquals(terminal, state.hasTerminalLoadNotice)
        }
        for (operation in BrowserOperation.entries) {
            val state = BrowserOperationState(setOf(operation))
            assertTrue(state.blocks(BrowserAdmission.POPUP_REQUEST))
            assertEquals(operation != BrowserOperation.EXTERNAL_AFIRMA, state.blocks(BrowserAdmission.EXTERNAL_AFIRMA))
        }
        val signing = BrowserOperationState(setOf(BrowserOperation.SIGNING))
        assertTrue(signing.blocks(BrowserAdmission.PREPARED_NATIVE_REQUEST))
        assertFalse(BrowserOperationState(emptySet()).blocks(BrowserAdmission.POPUP_REQUEST))
    }
}
