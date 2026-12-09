package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import dev.junta.firmamobile.R
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState

/** Status presentation only; signing confirmation remains owned by BrowserScreen. */
@Composable
internal fun browserSigningStatus(
    signingState: SigningUiState,
    onDismiss: () -> Unit,
) {
    when (signingState) {
        is SigningUiState.Signing,
        is SigningUiState.ConnectingSecurely,
        is SigningUiState.Completed,
        is SigningUiState.Failed,
        -> SigningStatusDialog(state = signingState, onDismiss = onDismiss)

        SigningUiState.Idle,
        is SigningUiState.AwaitingConfirmation,
        -> Unit
    }
}

/** Legacy Wave 14 title mapping; the shared dialog refines uncertain outcomes. */
@StringRes
internal fun browserFailureTitleRes(code: SigningErrorCode): Int =
    if (code == SigningErrorCode.USER_CANCELLED) R.string.wave14_status_cancelled else R.string.signing_failed_title

/** Describe what is known locally; only the portal can confirm filing or receipt. */
@StringRes
internal fun browserFailureSummaryRes(code: SigningErrorCode): Int = when (code) {
    SigningErrorCode.INVALID_REQUEST, SigningErrorCode.PAYLOAD_CHANGED -> R.string.wave14_status_review
    SigningErrorCode.REQUEST_TOO_LARGE -> R.string.wave14_status_too_large
    SigningErrorCode.PROFILE_NOT_ACTIVE, SigningErrorCode.ORIGIN_NOT_ALLOWED,
    SigningErrorCode.UNSUPPORTED_PROTOCOL, SigningErrorCode.UNOBSERVED_CONTRACT -> R.string.wave14_status_unavailable
    SigningErrorCode.NAVIGATION_CHANGED, SigningErrorCode.SESSION_EXPIRED -> R.string.wave14_status_session
    SigningErrorCode.CERTIFICATE_LOCKED -> R.string.wave14_status_locked
    SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY -> R.string.wave14_status_key
    SigningErrorCode.USER_CANCELLED -> R.string.wave14_status_return
    SigningErrorCode.REQUEST_EXPIRED -> R.string.signing_request_expired_copy
    SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE -> R.string.signing_service_unavailable_copy
    SigningErrorCode.NETWORK_RESULT_UNCERTAIN -> R.string.signing_network_result_uncertain_copy
    SigningErrorCode.RESULT_DELIVERY_FAILED -> R.string.signing_result_delivery_failed_copy
    SigningErrorCode.LOCAL_SIGNATURE_FAILED, SigningErrorCode.PROTOCOL_FAILED -> R.string.signing_failed_copy
}
