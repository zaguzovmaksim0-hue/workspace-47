package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState

@Composable
internal fun SigningStatusDialog(
    state: SigningUiState,
    onDismiss: () -> Unit,
) {
    when (state) {
        is SigningUiState.Signing -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.signing_in_progress_title)) },
            text = { SigningProgressCopy(R.string.signing_in_progress_copy) },
            confirmButton = {},
        )

        is SigningUiState.ConnectingSecurely -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.signing_in_progress_title)) },
            text = { SigningProgressCopy(R.string.signing_secure_connection_copy) },
            confirmButton = {},
        )

        is SigningUiState.Completed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.signing_completed_title)) },
            text = { Text(stringResource(R.string.signing_completed_copy)) },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            },
        )

        is SigningUiState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.signing_failed_title)) },
            text = { SigningFailureCopy(state) },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            },
        )

        SigningUiState.Idle,
        is SigningUiState.AwaitingConfirmation,
        -> Unit
    }
}

@Composable
private fun SigningFailureCopy(state: SigningUiState.Failed) {
    val copy = when (state.code) {
        SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE -> R.string.signing_service_unavailable_copy
        SigningErrorCode.NETWORK_RESULT_UNCERTAIN -> R.string.signing_network_result_uncertain_copy
        SigningErrorCode.RESULT_DELIVERY_FAILED -> R.string.signing_result_delivery_failed_copy
        SigningErrorCode.REQUEST_EXPIRED -> R.string.signing_request_expired_copy
        SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY -> R.string.signing_unsupported_certificate_key_copy
        else -> R.string.signing_failed_copy
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(copy))
        SigningTechnicalDetails(
            state.requestId to state.code, "signing-error-details-toggle", "signing-error-details",
        ) {
            Text(stringResource(R.string.signing_closed_error_code, state.code.name))
        }
    }
}

@Composable
private fun SigningProgressCopy(copy: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(copy))
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("signing-status-progress"))
    }
}
