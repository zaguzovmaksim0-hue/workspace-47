package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState

internal enum class PortalSigningStatusPhase(val terminal: Boolean) {
    CONNECTING(false), SIGNING(false), COMPLETED(true), FAILED(true),
}

internal data class PortalSigningStatusCopy(
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @StringRes val nextStep: Int,
    val phase: PortalSigningStatusPhase,
) {
    val terminal: Boolean get() = phase.terminal
}

internal fun portalSigningStatusCopy(state: SigningUiState): PortalSigningStatusCopy? = when (state) {
    SigningUiState.Idle, is SigningUiState.AwaitingConfirmation -> null
    is SigningUiState.ConnectingSecurely -> PortalSigningStatusCopy(
        R.string.wave20_signing_connecting,
        R.string.signing_secure_connection_copy,
        R.string.wave20_signing_wait, PortalSigningStatusPhase.CONNECTING,
    )
    is SigningUiState.Signing -> PortalSigningStatusCopy(
        R.string.signing_in_progress_title,
        R.string.signing_in_progress_copy,
        R.string.wave20_signing_wait, PortalSigningStatusPhase.SIGNING,
    )
    is SigningUiState.Completed -> PortalSigningStatusCopy(
        R.string.signing_completed_title,
        R.string.signing_completed_copy,
        R.string.wave20_signing_receipt, PortalSigningStatusPhase.COMPLETED,
    )
    is SigningUiState.Failed -> portalSigningFailureCopy(state.code)
}

private fun portalSigningFailureCopy(code: SigningErrorCode): PortalSigningStatusCopy =
    PortalSigningStatusCopy(
        title = when (code) {
            SigningErrorCode.NETWORK_RESULT_UNCERTAIN,
            SigningErrorCode.RESULT_DELIVERY_FAILED,
            SigningErrorCode.REQUEST_EXPIRED -> R.string.wave20_signing_uncertain
            else -> browserFailureTitleRes(code)
        },
        summary = browserFailureSummaryRes(code),
        nextStep = portalSigningFailureStep(code),
        phase = PortalSigningStatusPhase.FAILED,
    )

@StringRes
private fun portalSigningFailureStep(code: SigningErrorCode): Int = when (code) {
    SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE -> R.string.wave20_signing_later
    SigningErrorCode.INVALID_REQUEST, SigningErrorCode.PAYLOAD_CHANGED -> R.string.wave20_signing_review
    SigningErrorCode.REQUEST_TOO_LARGE, SigningErrorCode.PROFILE_NOT_ACTIVE, SigningErrorCode.ORIGIN_NOT_ALLOWED,
    SigningErrorCode.UNSUPPORTED_PROTOCOL, SigningErrorCode.UNOBSERVED_CONTRACT -> R.string.wave20_signing_options
    SigningErrorCode.CERTIFICATE_LOCKED -> R.string.wave20_signing_unlock
    SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY -> R.string.wave20_signing_key
    SigningErrorCode.USER_CANCELLED -> R.string.wave20_signing_return
    SigningErrorCode.NETWORK_RESULT_UNCERTAIN, SigningErrorCode.RESULT_DELIVERY_FAILED,
    SigningErrorCode.REQUEST_EXPIRED, SigningErrorCode.NAVIGATION_CHANGED, SigningErrorCode.SESSION_EXPIRED,
    SigningErrorCode.PROTOCOL_FAILED, SigningErrorCode.LOCAL_SIGNATURE_FAILED -> R.string.wave20_signing_check
}

@Composable
internal fun SigningStatusDialog(
    state: SigningUiState,
    onDismiss: () -> Unit,
) {
    val copy = portalSigningStatusCopy(state) ?: return
    AccessibleConsentDialog(
        onDismissRequest = { if (copy.terminal) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = copy.terminal,
            dismissOnClickOutside = copy.terminal,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        bodyModifier = Modifier.fillMaxWidth(),
        title = { Text(AnnotatedString(stringResource(copy.title)), modifier = Modifier.fillMaxWidth()) },
        text = {
            // Keep the same live node when progress gives way to the final outcome.
            Text(
                AnnotatedString(stringResource(copy.summary)),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (!copy.terminal) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().testTag("signing-status-progress"),
                )
            }
            SigningNextStep(copy.nextStep)
            if (state is SigningUiState.Failed) SigningFailureDetails(state)
        },
        confirmButton = {
            if (copy.terminal) {
                TextButton(onClick = onDismiss, modifier = consentActionModifier()) {
                    StatusActionLabel(R.string.close)
                }
            }
        },
        dismissButton = {},
    )
}

@Composable
private fun SigningNextStep(@StringRes step: Int) {
    SigningSummaryCard {
        Text(
            AnnotatedString(stringResource(R.string.wave20_signing_next_step)),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            AnnotatedString(stringResource(step)),
            modifier = Modifier.fillMaxWidth().testTag("signing-status-next-step"),
        )
    }
}

@Composable
private fun SigningFailureDetails(state: SigningUiState.Failed) {
    var expanded by remember(state.requestId, state.code) { mutableStateOf(false) }
    val description = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = consentActionModifier(Modifier.fillMaxWidth().testTag("signing-error-details-toggle"))
                    .semantics { stateDescription = description },
            ) {
                StatusActionLabel(
                    if (expanded) R.string.native_consent_hide_details else R.string.native_consent_show_details,
                )
            }
            if (expanded) {
                Text(
                    AnnotatedString(stringResource(R.string.signing_closed_error_code, state.code.name)),
                    modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("signing-error-details"),
                )
            }
        }
    }
}

@Composable
private fun StatusActionLabel(@StringRes label: Int) {
    Text(
        AnnotatedString(stringResource(label)),
        modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
        textAlign = TextAlign.Center,
    )
}
