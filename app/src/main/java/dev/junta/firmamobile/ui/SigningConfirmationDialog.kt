package dev.junta.firmamobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk

@Composable
internal fun SigningConfirmationDialog(
    state: SigningUiState.AwaitingConfirmation,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val confirmArmed = rememberConsentArmed(state.requestId)
    AccessibleConsentDialog(
        modifier = Modifier.testTag("signing-confirmation"),
        onDismissRequest = onCancel,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.signing_confirmation_title), Modifier.fillMaxWidth()) },
        text = {
            FilterObscuredTouches()
            SigningReviewBody(state)
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = consentButtonColors(),
                enabled = confirmArmed,
                modifier = consentActionModifier(Modifier.testTag("signing-confirmation-confirm"))
                    .width(IntrinsicSize.Max),
            ) {
                SigningActionLabel(stringResource(R.string.signing_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = consentActionModifier(Modifier.testTag("signing-confirmation-cancel"))
                    .width(IntrinsicSize.Max),
            ) {
                SigningActionLabel(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun SigningReviewBody(state: SigningUiState.AwaitingConfirmation) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SigningSummaryCard {
            Text(
                stringResource(R.string.signing_site, state.siteHost),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleMedium,
                color = JuntaInk,
            )
            HorizontalDivider(color = JuntaHairline)
            SigningReviewText(stringResource(
                R.string.signing_operation, signingOperationText(state.operationDescription),
            ))
            HorizontalDivider(color = JuntaHairline)
            SigningReviewText(stringResource(
                R.string.signing_certificate, certificateDisplayNameText(state.certificateOwner),
            ))
        }
        if (state.compatibilityStatus != CompatibilityStatus.VERIFIED_E2E) {
            SigningReviewText(stringResource(R.string.compatibility_unverified_operation))
        }
        if (state.requiresLegacySha1Warning) {
            Text(
                text = stringResource(R.string.signing_sha1_warning),
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(18.dp)).padding(12.dp),
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
        if (state.batchDocumentReview == null) {
            SigningDocumentConsent(
                state.documentConsent,
                showPdfPreview = state.format == "PAdES" || state.documentConsent.pdfPreview != null,
            )
        }
        BatchSigningDocuments(state)
        SigningTechnicalDetails(
            state.requestId, "signing-technical-details-toggle", "signing-technical-details",
        ) {
            SigningRequestDetails(state)
        }
    }
}

@Composable
private fun SigningRequestDetails(state: SigningUiState.AwaitingConfirmation) {
    SigningReviewText(stringResource(R.string.signing_service, state.profileName))
    SigningReviewText(stringResource(
        R.string.signing_support_level,
        stringResource(compatibilityStatusLabelRes(state.compatibilityStatus)),
    ))
    SigningReviewText(stringResource(R.string.signing_format, state.format))
    SigningReviewText(stringResource(R.string.signing_algorithm, state.algorithm))
    if (state.batchDocumentReview == null) SigningDocumentTechnicalDetails(state.documentConsent)
}

@Suppress("FunctionNaming") // Compose UI naming convention, as in other UI components.
@Composable
private fun BatchSigningDocuments(state: SigningUiState.AwaitingConfirmation) {
    val review = state.batchDocumentReview ?: return
    if (state.format == "PAdES") pdfPreview(null)
    var expanded by remember(state.requestId) { mutableStateOf(false) }
    var requestedPage by remember(state.requestId) { mutableIntStateOf(0) }
    val lastPage = (review.documentLabels.size - 1).coerceAtLeast(0) / SIGNING_PAGE_SIZE
    val page = requestedPage.coerceIn(0, lastPage)
    // Clamp the retained page even while the document list is collapsed.
    SideEffect { requestedPage = page }
    Text(
        text = pluralStringResource(
            R.plurals.signing_batch_document_count,
            review.documentLabels.size,
            review.documentLabels.size,
        ),
        modifier = Modifier.fillMaxWidth().testTag("signing-batch-documents-count"),
    )
    val expansionState = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    TextButton(
        onClick = { expanded = !expanded },
        modifier = consentActionModifier(
            Modifier.testTag("signing-batch-documents-toggle")
                .semantics { stateDescription = expansionState },
        ).width(IntrinsicSize.Max),
    ) {
        SigningActionLabel(
            stringResource(
                if (expanded) R.string.signing_batch_documents_hide
                else R.string.signing_batch_documents_show,
            ),
        )
    }
    if (expanded) {
        BatchDocumentPage(review.documentLabels, page) { requestedPage = it }
    }
}

private const val SIGNING_PAGE_SIZE = 8

/** Document indices only: consent still covers the entire original request, never this slice. */
internal fun signingBatchPage(count: Int, requestedPage: Int): IntRange {
    if (count <= 0) return IntRange.EMPTY
    val lastPage = (count - 1) / SIGNING_PAGE_SIZE
    val first = requestedPage.coerceIn(0, lastPage) * SIGNING_PAGE_SIZE
    return first until first + minOf(SIGNING_PAGE_SIZE, count - first)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchDocumentPage(labels: List<String>, requestedPage: Int, onPageChange: (Int) -> Unit) {
    val indices = signingBatchPage(labels.size, requestedPage)
    Column(
        modifier = Modifier.fillMaxWidth().testTag("signing-batch-documents"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SigningReviewText(stringResource(R.string.signing_batch_documents_explanation))
        if (labels.size > SIGNING_PAGE_SIZE) {
            Text(
                stringResource(R.string.astra10_signing_page_range, indices.first + 1, indices.last + 1, labels.size),
                modifier = Modifier.fillMaxWidth().testTag("signing-batch-page-range"),
            )
            val page = indices.first / SIGNING_PAGE_SIZE
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SigningPageButton("previous", R.string.astra10_signing_page_previous, indices.first > 0) {
                    onPageChange(page - 1)
                }
                SigningPageButton("next", R.string.astra10_signing_page_next, indices.last < labels.lastIndex) {
                    onPageChange(page + 1)
                }
            }
        }
        for (index in indices) {
            val label = labels[index]
            Text(
                text = if (label.isEmpty()) {
                    stringResource(R.string.signing_batch_document_number, index + 1)
                } else {
                    stringResource(R.string.signing_batch_document_identifier, index + 1, label)
                },
                modifier = Modifier.fillMaxWidth().testTag("signing-batch-document-$index"),
            )
        }
    }
}

@Composable
private fun SigningPageButton(tag: String, label: Int, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = consentActionModifier(Modifier.testTag("signing-batch-page-$tag")).width(IntrinsicSize.Max),
    ) { SigningActionLabel(stringResource(label)) }
}

@Composable
private fun SigningReviewText(text: String) = Text(text = text, modifier = Modifier.fillMaxWidth())

@Composable
private fun SigningActionLabel(text: String) =
    Text(text = text, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
