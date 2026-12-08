package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import dev.junta.firmamobile.ui.theme.JuntaTeal
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaResultSummary

@Composable
internal fun NativeAfirmaConsentDialog(
    prompt: AfirmaConsentPrompt,
    onConfirm: () -> Unit,
    onUnlock: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) = NativeAfirmaConsentDialog(prompt, NativeConsentActions(onConfirm, onUnlock, onCancel, onDismiss))

@Composable
internal fun NativeAfirmaConsentDialog(
    prompt: AfirmaConsentPrompt,
    actions: NativeConsentActions,
    owner: ExternalOwnerBinding? = null,
) {
    val confirmArmed = rememberConsentArmed(prompt.token to prompt.canConfirm)
    val finished = prompt.phase == AfirmaConsentPhase.FINISHED
    val review = prompt.phase == AfirmaConsentPhase.REVIEW
    val external = prompt.details.externalContext != null
    AlertDialog(
        onDismissRequest = if (finished || review) actions.onDismiss else actions.onCancel,
        modifier = Modifier.testTag("native-afirma-consent"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        shape = JuntaPanelShape,
        containerColor = JuntaPaperElevated,
        tonalElevation = 0.dp,
        title = { ConsentTitle(prompt, finished, review) },
        text = {
            ExternalOwnerWindow(owner?.generation, owner?.onWindow)
            FilterObscuredTouches()
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ConsentOperation(prompt)
                ConsentExternalWarning(prompt, external)
                Text(stringResource(R.string.compatibility_operation_notice))
                ConsentIdentity(prompt, external)
                ConsentResults(prompt, review, finished)
                ConsentPdfPreview(prompt, review)
                ConsentSignaturePolicy(prompt)
                ConsentProgress(prompt, review, finished, external)
                ConsentProblem(prompt)
                ConsentDetails(prompt)
            }
        },
        confirmButton = { ConsentConfirm(prompt, actions, owner, confirmArmed) },
        dismissButton = { ConsentDismiss(prompt, actions.onCancel) },
    )
}

@Composable
private fun ConsentTitle(prompt: AfirmaConsentPrompt, finished: Boolean, review: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.native_afirma_title),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(when {
            finished -> R.string.native_consent_result_title
            !review -> R.string.native_consent_progress_title
            prompt.details.operation == "selectcert" -> R.string.native_afirma_send_certificate
            else -> R.string.native_consent_review_title
        }), style = MaterialTheme.typography.headlineMedium, color = JuntaTeal)
    }
}

@Composable
private fun ConsentConfirm(
    prompt: AfirmaConsentPrompt,
    actions: NativeConsentActions,
    owner: ExternalOwnerBinding?,
    confirmArmed: Boolean,
) {
    val finished = prompt.phase == AfirmaConsentPhase.FINISHED
    val review = prompt.phase == AfirmaConsentPhase.REVIEW
    when {
        finished -> ConsentPrimaryButton(
            text = stringResource(R.string.native_afirma_close),
            onClick = actions.onDismiss, modifier = Modifier.testTag("native-afirma-close"),
        )
        review && prompt.canConfirm -> ConsentPrimaryButton(
            text = stringResource(
                if (prompt.details.operation == "selectcert") R.string.native_afirma_send_certificate
                else R.string.native_afirma_sign_and_send,
            ),
            onClick = externalOwnerClick(owner?.generation, owner?.canConfirm, actions.onConfirm),
            modifier = Modifier.testTag("native-afirma-confirm"),
            enabled = confirmArmed,
        )
        review -> ConsentPrimaryButton(
            text = stringResource(R.string.interactive_tls_unlock),
            onClick = externalOwnerClick(owner?.generation, owner?.canConfirm, actions.onUnlock),
            modifier = Modifier.testTag("native-afirma-unlock"),
        )
    }
}

@Composable
private fun ConsentDismiss(prompt: AfirmaConsentPrompt, onCancel: () -> Unit) {
    val finished = prompt.phase == AfirmaConsentPhase.FINISHED
    val review = prompt.phase == AfirmaConsentPhase.REVIEW
    val external = prompt.details.externalContext != null
    val cancelling = prompt.phase == AfirmaConsentPhase.CANCELLING
    if (!finished) TextButton(
        onClick = onCancel,
        modifier = Modifier.testTag(if (cancelling) "native-afirma-stop-cancel" else "native-afirma-cancel"),
    ) {
        Text(stringResource(when {
            review && !external -> R.string.native_afirma_cancel_notify
            cancelling -> R.string.native_afirma_cancel_stop
            else -> R.string.cancel
        }))
    }
}

@Composable
private fun ConsentPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = 50.dp),
        shape = JuntaPanelShape) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ConsentResults(prompt: AfirmaConsentPrompt, review: Boolean, finished: Boolean) {
    if (prompt.details.requiresExactCertificate) {
        Text(stringResource(R.string.native_afirma_exact_certificate),
            Modifier.testTag("native-afirma-exact-certificate"))
    }
    prompt.details.serviceDestinations.forEach { endpoint ->
        Text(stringResource(R.string.native_multiphase_service, endpoint))
    }
    prompt.details.batchItems?.let {
        Text(stringResource(R.string.native_multiphase_count, it), Modifier.testTag("native-batch-count"))
    }
    if (review) NativeCounterSignScopes(prompt)
    if (review) prompt.details.batchReview?.let {
        nativeBatchDocuments(it, prompt.token, prompt.details.delegatedSigning)
    }
    if (prompt.details.delegatedSigning) Text(stringResource(R.string.native_multiphase_delegated))
    prompt.resultSummary?.let { summary ->
        val text = when (summary) {
            AfirmaResultSummary.ServiceResult -> stringResource(R.string.native_multiphase_result)
            is AfirmaResultSummary.Batch -> stringResource(R.string.native_multiphase_batch_result,
                summary.documents, summary.positive, summary.documents - summary.positive)
        }
        Text(text, Modifier.testTag("native-multiphase-results"))
    }
    if (finished) prompt.batchReceipt?.let { NativeBatchResultDetails(it) }
}
