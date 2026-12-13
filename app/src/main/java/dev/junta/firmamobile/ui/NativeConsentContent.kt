package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.ui.browseraddons.PlainConsent
import dev.junta.firmamobile.ui.browseraddons.simpleRequest
import dev.junta.firmamobile.afirma.servlet.NativeBatchConsentReview

@Composable
internal fun ConsentOperation(prompt: AfirmaConsentPrompt) {
    Text(stringResource(when (prompt.details.operation) {
        "selectcert" -> R.string.native_afirma_selectcert
        "cosign" -> when {
            prompt.details.format?.startsWith("PDF") == true &&
                !prompt.details.delegatedSigning -> R.string.native_afirma_pdf_cosign
            prompt.details.format?.startsWith("CAdES") == true &&
                !prompt.details.delegatedSigning -> R.string.native_cades_cosign_action
            else -> R.string.native_multiphase_cosign
        }
        "countersign" -> if (prompt.details.delegatedSigning) R.string.native_multiphase_countersign
            else R.string.native_local_countersign
        "batch" -> R.string.native_multiphase_batch
        else -> R.string.native_afirma_sign
    }))
}

@Composable
internal fun ConsentExternalWarning(prompt: AfirmaConsentPrompt, external: Boolean) {
    if (external) {
        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = JuntaPanelShape) {
            Text(stringResource(R.string.external_afirma_warning), Modifier.padding(12.dp)
                .testTag("external-afirma-warning"))
        }
        if (prompt.details.operation == "selectcert") {
            Text(stringResource(R.string.external_afirma_certificate_only))
        }
    }
}

@Composable
internal fun ConsentIdentity(prompt: AfirmaConsentPrompt, external: Boolean) {
    SigningSummaryCard {
        ConsentOperation(prompt)
        if (prompt.phase == AfirmaConsentPhase.REVIEW) PlainConsent(prompt.token, prompt.simpleRequest())
        if (external) ConsentIdentityField(stringResource(R.string.external_afirma_caller_label),
            stringResource(R.string.external_afirma_caller_unknown))
        val recipient = consentEndpointSummary(prompt.details.destination)
        val source = if (external) null else prompt.details.sourceOrigin?.let(::consentEndpointSummary)
        val retrieval = prompt.details.externalContext?.retrievalDisplay?.let(::consentEndpointSummary)
        if (source != null && source != recipient) {
            ConsentIdentityField(stringResource(R.string.native_consent_page_label), source)
        }
        if (retrieval != null && retrieval != recipient && retrieval != source) {
            ConsentIdentityField(stringResource(R.string.external_afirma_retrieval_label), retrieval)
        }
        ConsentIdentityField(stringResource(R.string.native_consent_recipient_label), recipient)
        prompt.certificateOwner?.let {
            ConsentIdentityField(
                stringResource(R.string.native_consent_certificate_label),
                certificateDisplayNameText(it),
            )
        }
    }
}

@Composable
internal fun ConsentEndpointDetails(prompt: AfirmaConsentPrompt) {
    if (prompt.details.externalContext == null) prompt.details.sourceOrigin?.let {
        ConsentIdentityField(stringResource(R.string.native_consent_page_label), it)
    }
    prompt.details.externalContext?.retrievalDisplay?.let {
        ConsentIdentityField(stringResource(R.string.external_afirma_retrieval_label), it)
    }
    ConsentIdentityField(stringResource(R.string.native_consent_recipient_label), prompt.details.destination)
    prompt.details.serviceDestinations.forEach { endpoint ->
        Text(stringResource(R.string.native_multiphase_service, endpoint))
    }
    if (prompt.details.externalContext != null) prompt.certificateEvidence?.let {
        Text(stringResource(R.string.external_afirma_certificate_evidence, it.bytes, it.sha256))
    }
}

@Composable
private fun ConsentIdentityField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val BATCH_REVIEW_PAGE_SIZE = 8

internal fun batchReviewOperationCounts(review: NativeBatchConsentReview): Map<String, Int> =
    review.documents.groupingBy { it.operation }.eachCount()

@Composable
internal fun nativeBatchDocuments(review: NativeBatchConsentReview, token: java.util.UUID, delegated: Boolean) {
    val counts = batchReviewOperationCounts(review)
    val labels = counts.map { (operation, count) ->
        stringResource(R.string.wave22_batch_operation_count,
            stringResource(batchOperationLabels[operation] ?: R.string.wave22_batch_sign), count)
    }
    Text(labels.joinToString(" · "), Modifier.testTag("native-batch-operation-summary"),
        style = MaterialTheme.typography.bodyMedium)
    // Preserve the distinction between local and delegated countersigning.
    if ("countersign" in counts) {
        Text(stringResource(if (delegated) R.string.native_multiphase_countersign
            else R.string.native_local_countersign), style = MaterialTheme.typography.bodySmall)
    }
    var expanded by remember(token) { mutableStateOf(false) }
    var visibleCount by remember(token) { mutableStateOf(BATCH_REVIEW_PAGE_SIZE) }
    val state = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    TextButton(
        onClick = {
            expanded = !expanded
            if (!expanded) visibleCount = BATCH_REVIEW_PAGE_SIZE
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("native-batch-documents-toggle").semantics { stateDescription = state },
    ) {
        Text(stringResource(
            if (expanded) R.string.signing_batch_documents_hide else R.string.signing_batch_documents_show,
        ))
    }
    if (expanded) {
        BatchReviewPage(review, visibleCount) {
            visibleCount = minOf(visibleCount + BATCH_REVIEW_PAGE_SIZE, review.documents.size)
        }
    }
}

@Composable
private fun BatchReviewPage(review: NativeBatchConsentReview, visibleCount: Int, onMore: () -> Unit) {
    val shown = minOf(visibleCount, review.documents.size)
    Column(Modifier.fillMaxWidth().testTag("native-batch-documents"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.signing_batch_documents_explanation),
            style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.native_batch_evidence_notice), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.wave22_batch_visible_count, shown, review.documents.size),
            Modifier.testTag("native-batch-visible-count"), style = MaterialTheme.typography.labelMedium)
        review.documents.take(shown).forEachIndexed { index, document ->
            BatchReviewRow(index, document)
        }
        if (shown < review.documents.size) {
            TextButton(onClick = onMore, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("native-batch-documents-more")) {
                Text(stringResource(R.string.wave22_batch_show_more))
            }
        }
    }
}

@Composable
private fun BatchReviewRow(index: Int, document: NativeBatchConsentReview.Document) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(if (document.identifier.isEmpty()) R.string.signing_batch_document_number
            else R.string.signing_batch_document_identifier, index + 1, document.identifier),
            Modifier.testTag("native-batch-document-$index"),
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val operation = stringResource(batchOperationLabels[document.operation] ?: R.string.wave22_batch_sign)
        val unavailable = document.evidence == null
        Text(
            if (unavailable) stringResource(R.string.wave22_batch_operation_unavailable, operation)
            else operation,
            if (unavailable) Modifier.testTag("native-batch-document-unavailable-$index") else Modifier,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun NativeBatchEvidenceDetails(review: NativeBatchConsentReview) {
    Text(stringResource(R.string.native_batch_evidence_notice))
    review.documents.forEachIndexed { index, document ->
        Text(stringResource(if (document.identifier.isEmpty()) R.string.signing_batch_document_number
            else R.string.signing_batch_document_identifier, index + 1, document.identifier))
        val evidence = document.evidence
        if (evidence == null) {
            Text(stringResource(R.string.native_batch_evidence_unavailable))
        } else {
            Text(stringResource(R.string.native_batch_document_bytes, evidence.bytes),
                Modifier.testTag("native-batch-document-bytes-$index"))
            Text(stringResource(R.string.native_batch_document_sha256, evidence.sha256),
                Modifier.testTag("native-batch-document-sha256-$index"))
        }
    }
}

private val batchOperationLabels = mapOf(
    "cosign" to R.string.wave22_batch_cosign,
    "countersign" to R.string.wave22_batch_countersign,
)
