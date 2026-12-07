package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.NativeMultiPhaseFormat
import dev.junta.firmamobile.afirma.servlet.NativeCounterSignScope
import dev.junta.firmamobile.afirma.servlet.NativeCounterSignTarget

@Composable
internal fun ConsentSignaturePolicy(prompt: AfirmaConsentPrompt) {
    val cadesCosign = when (prompt.details.operation) {
        "cosign" -> prompt.details.format?.startsWith("CAdES") == true
        "batch" -> prompt.details.multiPhaseFormat == NativeMultiPhaseFormat.LOCAL_CADES_COSIGN_BATCH ||
            prompt.details.format?.contains("CAdES co-sign") == true
        else -> false
    }
    if (!prompt.details.delegatedSigning && cadesCosign) {
        Text(stringResource(R.string.native_cades_cosign_notice), Modifier.testTag("native-cades-cosign-notice"))
    }
    prompt.details.signaturePolicySummary?.let { policy ->
        Text(
            stringResource(R.string.native_cades_policy_notice, policy),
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
        Text(stringResource(R.string.native_cades_provided_hash_notice, prompt.details.providedDigestAlgorithm),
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
    when (prompt.phase) {
        AfirmaConsentPhase.WORKING -> Text(stringResource(R.string.native_afirma_working))
        AfirmaConsentPhase.SENDING -> Text(stringResource(R.string.native_afirma_sending))
        AfirmaConsentPhase.CANCELLING -> {
            Text(stringResource(R.string.native_afirma_cancel_progress))
            Text(stringResource(R.string.native_afirma_cancel_stop_warning))
        }
        else -> Unit
    }
}

@Composable
internal fun ConsentPdfPreview(prompt: AfirmaConsentPrompt, review: Boolean) {
    var previewIndex by remember(prompt.token) { mutableStateOf(prompt.pdfPreviews.keys.firstOrNull()) }
    if (prompt.details.format?.startsWith("PDF") == true) {
        Text(stringResource(R.string.native_afirma_pdf_prior_signatures))
    }
    if (review && (prompt.details.format?.contains("PAdES", ignoreCase = true) == true ||
            prompt.pdfPreviews.isNotEmpty())) {
        if (prompt.details.batchItems != null) {
            prompt.pdfPreviews.keys.forEach { index ->
                TextButton(onClick = { previewIndex = index }, modifier = consentActionModifier()) {
                    Text(stringResource(R.string.signing_batch_document_number, index + 1))
                }
            }
            previewIndex?.let { Text(stringResource(R.string.signing_batch_document_number, it + 1)) }
        }
        key(prompt.token, previewIndex) { pdfPreview(previewIndex?.let(prompt.pdfPreviews::get)) }
    }
    prompt.details.visibleSignaturePage?.let { page ->
        Text(stringResource(R.string.native_afirma_pdf_visible_page, page),
            Modifier.testTag("native-afirma-pdf-visible-page"))
    }
    prompt.details.visibleSignaturePosition?.let { position ->
        Text(stringResource(R.string.native_afirma_pdf_visible_position, position))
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
    var detailsExpanded by remember(prompt.token) { mutableStateOf(false) }
    val detailsState = stringResource(
        if (detailsExpanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    TextButton(
        onClick = { detailsExpanded = !detailsExpanded },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("native-afirma-details-toggle")
            .semantics { stateDescription = detailsState },
    ) {
        Text(stringResource(
            if (detailsExpanded) R.string.native_consent_hide_details else R.string.native_consent_show_details,
        ))
    }
    if (detailsExpanded) {
        Column(Modifier.fillMaxWidth().testTag("native-afirma-details"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        }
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
