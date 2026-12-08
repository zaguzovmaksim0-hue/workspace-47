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
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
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

@Composable
internal fun nativeBatchDocuments(review: NativeBatchConsentReview, token: java.util.UUID, delegated: Boolean) {
    review.documents.map { it.operation }.distinct().forEach { operation ->
        Text(stringResource(batchOperationLabel(operation, delegated)))
    }
    var expanded by remember(token) { mutableStateOf(false) }
    val state = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("native-batch-documents-toggle").semantics { stateDescription = state },
    ) {
        Text(stringResource(
            if (expanded) R.string.signing_batch_documents_hide else R.string.signing_batch_documents_show,
        ))
    }
    if (expanded) {
        Column(Modifier.fillMaxWidth().testTag("native-batch-documents"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.signing_batch_documents_explanation))
            Text(stringResource(R.string.native_batch_evidence_notice))
            review.documents.forEachIndexed { index, document ->
                Text(stringResource(if (document.identifier.isEmpty()) R.string.signing_batch_document_number
                    else R.string.signing_batch_document_identifier, index + 1, document.identifier),
                    Modifier.testTag("native-batch-document-$index"))
                Text(stringResource(batchOperationLabel(document.operation, delegated)))
                val evidence = document.evidence
                if (evidence == null) {
                    Text(stringResource(R.string.native_batch_evidence_unavailable),
                        Modifier.testTag("native-batch-document-unavailable-$index"))
                }
            }
        }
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

private fun batchOperationLabel(operation: String, delegated: Boolean): Int = when (operation) {
    "cosign" -> R.string.native_multiphase_cosign
    "countersign" -> if (delegated) R.string.native_multiphase_countersign else R.string.native_local_countersign
    else -> R.string.native_afirma_sign
}
