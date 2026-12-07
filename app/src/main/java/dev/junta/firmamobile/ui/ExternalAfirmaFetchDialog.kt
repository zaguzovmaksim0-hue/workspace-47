package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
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
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt

@Composable
internal fun ExternalAfirmaFetchDialog(
    prompt: ExternalAfirmaFetchPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    ownerGeneration: Long? = null,
    onOwnerWindow: ((Long, android.view.View, Boolean?) -> Unit)? = null,
    canOwnerConfirm: ((Long, android.view.View) -> Boolean)? = null,
) {
    val armed = rememberConsentArmed(prompt.token)
    val reviewing = !prompt.loading && prompt.problem == null
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("external-afirma-fetch"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.afirma_retrieval_title)) },
        text = {
            ExternalOwnerWindow(ownerGeneration, onOwnerWindow)
            FilterObscuredTouches()
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.external_afirma_fetch_warning))
                Text(stringResource(R.string.afirma_retrieval_server, prompt.retrieval))
                Text(stringResource(operationLabel(prompt.operation)))
                Text(stringResource(R.string.native_consent_recipient_label) + ": " +
                    (prompt.destination ?: stringResource(R.string.external_afirma_fetch_unknown_destination)))
                if (prompt.loading) {
                    LinearProgressIndicator()
                    Text(stringResource(R.string.afirma_retrieval_loading))
                }
                if (prompt.problem != null) {
                    Text(stringResource(fetchFailureLabel(prompt.problem)))
                    Text(stringResource(R.string.external_afirma_fetch_restart))
                }
            }
        },
        confirmButton = {
            if (reviewing) {
                TextButton(onClick = externalOwnerClick(ownerGeneration, canOwnerConfirm, onConfirm), enabled = armed,
                    modifier = Modifier.testTag("external-afirma-fetch-confirm")) {
                    Text(stringResource(R.string.external_afirma_fetch_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("external-afirma-fetch-dismiss")) {
                Text(stringResource(if (prompt.problem == null) R.string.cancel else R.string.native_afirma_close))
            }
        },
    )
}

private fun operationLabel(operation: AfirmaServletOperation): Int = when (operation) {
    AfirmaServletOperation.SIGN -> R.string.native_afirma_sign
    AfirmaServletOperation.COSIGN -> R.string.native_multiphase_cosign
    AfirmaServletOperation.COUNTERSIGN -> R.string.native_multiphase_countersign
    AfirmaServletOperation.BATCH -> R.string.native_multiphase_batch
    AfirmaServletOperation.SELECT_CERTIFICATE -> R.string.native_afirma_selectcert
}

private fun fetchFailureLabel(problem: AfirmaRetrievalProblem): Int = when (problem) {
    AfirmaRetrievalProblem.UNSUPPORTED -> R.string.afirma_retrieval_unsupported
    AfirmaRetrievalProblem.CANCELLED -> R.string.afirma_retrieval_cancelled
    AfirmaRetrievalProblem.EXPIRED -> R.string.afirma_retrieval_expired
    else -> R.string.afirma_retrieval_failed
}
