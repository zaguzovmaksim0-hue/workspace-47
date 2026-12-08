package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt

/** An AutoFirma request refused before certificate use. The selected browser mode is preserved. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
internal fun NativeAfirmaFallbackDialog(
    prompt: AfirmaFallbackPrompt,
    onClose: () -> Unit,
    onOpenOfficial: () -> Unit,
) {
    val messageResource = nativeAfirmaFallbackMessageResource(prompt)
    val closeButton: @Composable () -> Unit = {
        TextButton(onClick = onClose) { Text(stringResource(R.string.native_afirma_close)) }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            val title = if (prompt.invalid) R.string.wave13_afirma_check_request else R.string.wave13_afirma_other_app
            Text(stringResource(title))
        },
        text = {
            FilterObscuredTouches()
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(afirmaFallbackExplanation(prompt.reason) ?: messageResource))
                prompt.reason?.takeUnless {
                    messageResource == R.string.external_afirma_websocket_unsupported ||
                        it == "signandsave_not_implemented"
                }?.let { reason ->
                    if (afirmaFallbackExplanation(reason) == null) {
                        // The existing invalid/unknown-reason contract exposes its support code immediately.
                        FallbackSupportCode(reason)
                    } else {
                        AfirmaTechnicalDetails(prompt.token) { FallbackSupportCode(reason) }
                    }
                }
            }
        },
        confirmButton = closeButton,
        dismissButton = {
            if (!prompt.invalid) {
                TextButton(onClick = onOpenOfficial) { Text(stringResource(R.string.native_afirma_official)) }
            }
        },
    )
}

@Composable
private fun FallbackSupportCode(reason: String) {
    Text(
        stringResource(R.string.native_afirma_reason, reason),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Only exact parser outcomes with a known explanation get new wording; preserve unknown diagnostics. */
internal fun afirmaFallbackExplanation(reason: String?): Int? = when (reason) {
    "empty_auto_payload", "pdf_data_expected", "cades_signature_expected", "invalid_base64" ->
        R.string.wave13_afirma_check_document
    "signature_format", "signature_mode", "signature_policy_not_supported", "xades_constraint_not_implemented" ->
        R.string.wave13_afirma_other_format
    "missing_batch", "missing_batch_pre", "missing_batch_post", "invalid_batch_descriptor" ->
        R.string.wave13_afirma_batch_request
    else -> null
}

/** Parser codes are exact closed identifiers; unknown codes retain their generic diagnostic. */
internal fun nativeAfirmaFallbackMessageResource(prompt: AfirmaFallbackPrompt): Int = when {
    prompt.invalid -> R.string.native_afirma_invalid
    prompt.reason == "desktop_websocket_not_implemented" -> R.string.external_afirma_websocket_unsupported
    prompt.reason == "signandsave_not_implemented" -> R.string.external_afirma_signandsave_unsupported
    else -> R.string.native_afirma_unsupported
}
