package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.NativeCounterSignScope
import dev.junta.firmamobile.afirma.servlet.NativeCounterSignTarget
import dev.junta.firmamobile.afirma.servlet.NativeMultiPhaseFormat
import dev.junta.firmamobile.ui.facturae.FacturaeReview
import java.util.UUID

@Composable
internal fun ConsentSignaturePolicy(prompt: AfirmaConsentPrompt) {
    prompt.invoiceReview?.let { FacturaeReview(it) }
    val cadesCosign = when (prompt.details.operation) {
        "cosign" -> prompt.details.format?.startsWith("CAdES") == true
        "batch" -> prompt.details.multiPhaseFormat == NativeMultiPhaseFormat.LOCAL_CADES_COSIGN_BATCH ||
            prompt.details.format?.contains("CAdES co-sign") == true
        else -> false
    }
    if (!prompt.details.delegatedSigning && cadesCosign) {
        Text(stringResource(R.string.native_cades_cosign_notice), Modifier.testTag("native-cades-cosign-notice"))
    }
    if (prompt.details.signaturePolicySummary != null) {
        Text(
            stringResource(R.string.signing_clean_policy_notice),
            Modifier.testTag("native-cades-policy-notice"),
        )
    }
    if (prompt.details.signaturePolicyItems > 0) {
        Text(
            stringResource(R.string.native_cades_policy_batch, prompt.details.signaturePolicyItems),
            Modifier.testTag("native-cades-policy-batch"),
        )
    }
    if (prompt.details.providedDigestAlgorithm != null) {
        Text(stringResource(R.string.signing_clean_hash_notice),
            Modifier.testTag("native-cades-provided-hash-notice"))
    }
    if (prompt.details.providedDigestItems > 0) {
        Text(stringResource(R.string.native_cades_provided_hash_batch, prompt.details.providedDigestItems),
            Modifier.testTag("native-cades-provided-hash-batch"))
    }
}

@Composable
internal fun ConsentProgress(prompt: AfirmaConsentPrompt, review: Boolean, finished: Boolean, external: Boolean) {
    if (review && !external) Text(stringResource(R.string.native_afirma_cancel_notice))
    if (!review && !finished) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("native-afirma-progress"))
    }
    val statusText = when (prompt.phase) {
        AfirmaConsentPhase.WORKING -> stringResource(R.string.native_afirma_working)
        AfirmaConsentPhase.SENDING -> stringResource(R.string.native_afirma_sending)
        AfirmaConsentPhase.CANCELLING -> stringResource(R.string.native_afirma_cancel_progress)
        else -> null
    }
    if (statusText != null) {
        Column(modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(statusText)
            if (prompt.phase == AfirmaConsentPhase.CANCELLING) {
                Text(stringResource(R.string.native_afirma_cancel_stop_warning))
            }
        }
    }
}

internal data class ConsentPreviewSelection(
    val token: UUID,
    val index: Int? = null,
    val hadPdf: Boolean = index != null,
) {
    fun reconcile(token: UUID, keys: Set<Int>): ConsentPreviewSelection = ConsentPreviewSelection(
        token,
        index?.takeIf { this.token == token && it in keys } ?: keys.minOrNull(),
        keys.isNotEmpty() || (this.token == token && hadPdf),
    )
}

@Composable
internal fun ConsentPdfPreview(prompt: AfirmaConsentPrompt, review: Boolean) {
    var stored by remember { mutableStateOf(ConsentPreviewSelection(prompt.token)) }
    val selection = stored.reconcile(prompt.token, prompt.pdfPreviews.keys)
    val previewIndex = selection.index
    // Render the reconciled selection immediately; persist fallback so a returning key
    // cannot silently replace the document currently being reviewed.
    SideEffect { stored = selection }
    if (prompt.details.format?.startsWith("PDF") == true) {
        Text(stringResource(R.string.native_afirma_pdf_prior_signatures))
    }
    if (review && (prompt.details.format?.contains("PAdES", ignoreCase = true) == true ||
            selection.hadPdf)) {
        if (prompt.pdfPreviews.size > 1 && previewIndex != null) {
            key(prompt.token) {
                ConsentPdfPicker.Selector(prompt.pdfPreviews.keys.sorted(), previewIndex) { index ->
                    stored = selection.copy(index = index)
                }
            }
        } else if (prompt.details.batchItems != null && previewIndex != null) {
            Text(stringResource(R.string.signing_batch_document_number, previewIndex + 1))
        }
        key(prompt.token, previewIndex) { pdfPreview(previewIndex?.let(prompt.pdfPreviews::get)) }
    }
    prompt.details.visibleSignaturePage?.let { page ->
        Text(stringResource(R.string.native_afirma_pdf_visible_page, page),
            Modifier.testTag("native-afirma-pdf-visible-page"))
    }
}

private object ConsentPdfPicker {
    @Composable
    fun Selector(indices: List<Int>, index: Int, onSelect: (Int) -> Unit) {
        val position = indices.indexOf(index)
        Row(Modifier.fillMaxWidth().testTag("native-pdf-selector"), verticalAlignment = Alignment.CenterVertically) {
            ConsentPdfStep("‹", R.string.wave21_consent_pdf_previous, indices.getOrNull(position - 1),
                "native-pdf-prev", onSelect)
            Box(Modifier.weight(1f)) {
                ConsentPdfMenu(indices, index, onSelect)
            }
            ConsentPdfStep("›", R.string.wave21_consent_pdf_next, indices.getOrNull(position + 1),
                "native-pdf-next", onSelect)
        }
    }

    @Composable
    private fun ConsentPdfStep(symbol: String, label: Int, target: Int?, tag: String, onSelect: (Int) -> Unit) {
        val description = stringResource(label)
        TextButton(
            onClick = { target?.let(onSelect) },
            enabled = target != null,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(48.dp).testTag(tag).semantics { contentDescription = description },
        ) { Text(symbol) }
    }

    @Composable
    private fun ConsentPdfMenu(indices: List<Int>, index: Int, onSelect: (Int) -> Unit) {
        var expanded by remember(indices) { mutableStateOf(false) }
        val description = stringResource(R.string.wave21_consent_pdf_choose, index + 1)
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("native-pdf-choose")
                .semantics { contentDescription = description },
        ) { Text(stringResource(R.string.wave21_consent_pdf_current, index + 1)) }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 240.dp).testTag("native-pdf-options"),
        ) {
            indices.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.signing_batch_document_number, option + 1)) },
                    trailingIcon = { RadioButton(selected = option == index, onClick = null) },
                    onClick = { expanded = false; onSelect(option) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("native-pdf-option-$option")
                        .semantics { selected = option == index },
                )
            }
        }
    }
}

@Composable
internal fun ConsentProblem(prompt: AfirmaConsentPrompt) {
    if (prompt.problem == null && prompt.phase == AfirmaConsentPhase.REVIEW) {
        Text(stringResource(R.string.native_afirma_review_notice))
    }
    prompt.problem?.let { ConsentProblemMessage(it) }
}

@Composable
private fun ConsentProblemMessage(problem: AfirmaConsentProblem) {
    when (problem) {
        AfirmaConsentProblem.LOCKED -> Text(stringResource(R.string.native_afirma_locked))
        AfirmaConsentProblem.INCOMPATIBLE -> Text(stringResource(R.string.native_afirma_incompatible))
        AfirmaConsentProblem.ACKNOWLEDGED -> Text(stringResource(R.string.native_afirma_stored))
        AfirmaConsentProblem.HANDED_TO_PAGE -> Text(stringResource(R.string.native_afirma_handed_to_page))
        AfirmaConsentProblem.UNCERTAIN -> Text(stringResource(R.string.native_afirma_uncertain))
        AfirmaConsentProblem.NOT_SENT -> Text(stringResource(R.string.native_afirma_not_sent))
        AfirmaConsentProblem.REJECTED -> Text(stringResource(R.string.native_afirma_rejected))
        AfirmaConsentProblem.CANCELLED -> Text(stringResource(R.string.native_afirma_cancelled))
        AfirmaConsentProblem.EXPIRED -> Text(stringResource(R.string.native_afirma_expired))
        AfirmaConsentProblem.FAILED -> Text(stringResource(R.string.native_afirma_failed))
        AfirmaConsentProblem.CANCEL_ACKNOWLEDGED,
        AfirmaConsentProblem.CANCEL_HANDED_TO_PAGE,
        AfirmaConsentProblem.CANCEL_NOT_SENT,
        AfirmaConsentProblem.CANCEL_REJECTED,
        AfirmaConsentProblem.CANCEL_UNCERTAIN -> ConsentCancellationProblem(problem)
    }
}

@Composable
private fun ConsentCancellationProblem(problem: AfirmaConsentProblem) {
    when (problem) {
        AfirmaConsentProblem.CANCEL_ACKNOWLEDGED -> Text(stringResource(R.string.native_afirma_cancel_acknowledged))
        AfirmaConsentProblem.CANCEL_HANDED_TO_PAGE -> Text(stringResource(R.string.native_afirma_cancel_handed_to_page))
        AfirmaConsentProblem.CANCEL_NOT_SENT -> Text(stringResource(R.string.native_afirma_cancel_not_sent))
        AfirmaConsentProblem.CANCEL_REJECTED -> Text(stringResource(R.string.native_afirma_cancel_rejected))
        AfirmaConsentProblem.CANCEL_UNCERTAIN -> Text(stringResource(R.string.native_afirma_cancel_uncertain))
        else -> error("Expected cancellation delivery problem")
    }
}

@Composable
internal fun ConsentDetails(prompt: AfirmaConsentPrompt) {
    SigningTechnicalDetails(prompt.token, "native-afirma-details-toggle", "native-afirma-details") {
        ConsentEndpointDetails(prompt)
        Text(stringResource(R.string.native_afirma_title))
        ConsentPolicyTechnicalDetails(prompt)
        prompt.details.visibleSignaturePosition?.let { position ->
            Text(stringResource(R.string.native_afirma_pdf_visible_position, position))
        }
        Text(stringResource(R.string.compatibility_operation_notice))
        nativeFormatText(prompt.details)?.let {
            Text(stringResource(R.string.native_afirma_format, it))
        }
        prompt.details.algorithm?.let { Text(stringResource(R.string.native_afirma_algorithm, it)) }
        if (prompt.details.operation != "selectcert") {
            Text(stringResource(when {
                prompt.details.batchItems != null -> R.string.native_batch_descriptor_size
                prompt.details.providedDigestAlgorithm == null -> R.string.native_afirma_size
                else -> R.string.native_cades_provided_hash_size
            }, prompt.details.payloadBytes))
            prompt.details.payloadSha256?.let { Text(stringResource(when {
                prompt.details.batchItems != null -> R.string.native_batch_descriptor_digest
                prompt.details.providedDigestAlgorithm == null -> R.string.native_afirma_digest
                else -> R.string.native_cades_received_hash_fingerprint
            }, it)) }
        }
        if (prompt.phase == AfirmaConsentPhase.REVIEW) {
            prompt.details.batchReview?.let { NativeBatchEvidenceDetails(it) }
        }
    }
}

@Composable
private fun ConsentPolicyTechnicalDetails(prompt: AfirmaConsentPrompt) {
    prompt.details.signaturePolicySummary?.let { policy ->
        Text(stringResource(R.string.native_cades_policy_notice, policy))
    }
    prompt.details.providedDigestAlgorithm?.let { algorithm ->
        Text(stringResource(R.string.native_cades_provided_hash_notice, algorithm))
    }
}

@Composable
internal fun NativeCounterSignScopes(prompt: AfirmaConsentPrompt) {
    prompt.details.counterSignScope?.let { NativeCounterSignScopeText(it, prompt.details.delegatedSigning) }
    prompt.details.batchReview?.documents?.forEachIndexed { index, document ->
        document.counterSignScope?.let { scope ->
            Text(stringResource(if (document.identifier.isEmpty()) R.string.signing_batch_document_number
                else R.string.signing_batch_document_identifier, index + 1, document.identifier))
            NativeCounterSignScopeText(scope, prompt.details.delegatedSigning)
        }
    }
}

@Composable
private fun NativeCounterSignScopeText(scope: NativeCounterSignScope, delegated: Boolean) {
    val label = when (scope.target) {
        NativeCounterSignTarget.LEAFS -> R.string.native_countersign_scope_leafs
        NativeCounterSignTarget.TREE -> R.string.native_countersign_scope_tree
        NativeCounterSignTarget.SIGNERS -> error("Unsupported countersign scope")
    }
    Text(stringResource(label))
    scope.targetCount?.let { Text(stringResource(R.string.native_countersign_scope_count, it)) }
    if (!delegated && scope.targetCount == null) Text(stringResource(R.string.native_countersign_scope_invalid))
}
