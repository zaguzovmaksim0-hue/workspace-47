package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt

/** An AutoFirma request refused before certificate use. The selected browser mode is preserved. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
internal fun NativeAfirmaFallbackDialog(
    prompt: AfirmaFallbackPrompt,
    onClose: () -> Unit,
    onOpenOfficial: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val messageResource = nativeAfirmaFallbackMessageResource(prompt)
    val presentation = wave23FallbackPresentation(prompt)
    AccessibleConsentDialog(
        onDismissRequest = onClose,
        modifier = modifier,
        title = {
            val title = when {
                prompt.reason == "native_operation_unavailable" -> R.string.wave15_afirma_prepare_title
                prompt.invalid -> R.string.wave13_afirma_check_request
                else -> R.string.wave13_afirma_other_app
            }
            Text(stringResource(title), Modifier.fillMaxWidth())
        },
        text = {
            FilterObscuredTouches()
            Text(stringResource(messageResource), Modifier.fillMaxWidth())
            Text(stringResource(presentation.guidanceResource), Modifier.fillMaxWidth())
            prompt.reason?.takeUnless {
                messageResource == R.string.external_afirma_websocket_unsupported ||
                    it == "signandsave_not_implemented"
            }?.let { reason ->
                AfirmaTechnicalDetails(prompt.token) { FallbackSupportCode(reason) }
            }
        },
        confirmButton = {
            Button(
                onClick = if (presentation.primary == Wave23FallbackAction.OPEN_OFFICIAL) onOpenOfficial else onClose,
                modifier = consentActionModifier(Modifier.testTag("wave23-fallback-primary")),
            ) {
                ConsentActionLabel(stringResource(presentation.primary.labelResource))
            }
        },
        dismissButton = {
            presentation.secondary?.let { action ->
                TextButton(
                    onClick = if (action == Wave23FallbackAction.OPEN_OFFICIAL) onOpenOfficial else onClose,
                    modifier = consentActionModifier(Modifier.testTag("wave23-fallback-secondary")),
                ) {
                    ConsentActionLabel(stringResource(action.labelResource))
                }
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

/** Exact unsupported parser outcomes; the category describes the requested option, not certificate health. */
private fun unsupportedCategory(reason: String?): Int? = when (reason) {
    "operation_not_implemented",
    "external_save_not_implemented",
    "cosign_or_countersign",
    "interactive_file_selection_required",
    "remote_data",
    "recursive_retrieval",
    "incomplete_indirect_envelope" ->
        R.string.wave16_afirma_fallback_operation
    "signature_format",
    "remote_signature_format",
    "local_xml_encoding_not_implemented",
    "unsafe_auto_xml",
    "local_cosign_format_not_implemented",
    "local_countersign_format_not_implemented" ->
        R.string.wave16_afirma_fallback_format
    "facturae_not_implemented" ->
        R.string.wave16_afirma_fallback_facturae
    "certificate_filter_not_implemented",
    "sticky_certificate_constraint" ->
        R.string.wave16_afirma_fallback_certificate
    "unknown_parameter",
    "indirect_data_or_cipher_or_keystore_variant",
    "protocol_version",
    "minimum_client_or_key_constraint",
    "cipher_parameter",
    "cipher_algorithm",
    "external_consent_suppression_not_allowed",
    "batch_properties_must_be_in_descriptor",
    "local_batch_visible_placement_not_approved",
    "xades_constraint_not_implemented",
    "pdf_signature_property_not_implemented",
    "countersign_target_not_supported",
    "local_countersign_named_targets_not_implemented",
    "signature_algorithm",
    "signature_property_not_implemented",
    "signature_policy_not_supported",
    "cades_policy_parameters_not_supported",
    "precalculated_hash_operation",
    "precalculated_hash_algorithm",
    "precalculated_hash_algorithm_mismatch",
    "signature_mode",
    "countersign_packaging_change_not_implemented",
    "cosign_packaging_change_not_implemented" ->
        R.string.wave16_afirma_fallback_parameters
    else -> null
}

/** Parser codes are exact closed identifiers; unknown codes retain their generic diagnostic. */
internal fun nativeAfirmaFallbackMessageResource(prompt: AfirmaFallbackPrompt): Int = when {
    prompt.reason == "native_operation_unavailable" -> R.string.wave15_afirma_prepare_retry
    prompt.invalid -> afirmaFallbackExplanation(prompt.reason)
        ?.takeUnless { it == R.string.wave13_afirma_other_format } ?: R.string.native_afirma_invalid
    prompt.reason == "desktop_websocket_not_implemented" -> R.string.external_afirma_websocket_unsupported
    prompt.reason == "signandsave_not_implemented" -> R.string.external_afirma_signandsave_unsupported
    else -> unsupportedCategory(prompt.reason) ?: afirmaFallbackExplanation(prompt.reason)
        ?: R.string.native_afirma_unsupported
}
