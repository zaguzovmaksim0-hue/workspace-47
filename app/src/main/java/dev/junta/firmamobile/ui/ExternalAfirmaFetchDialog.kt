package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt

@Composable
internal fun ExternalAfirmaFetchDialog(
    prompt: ExternalAfirmaFetchPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    owner: ExternalOwnerBinding? = null,
) {
    val armed = rememberConsentArmed(prompt.token)
    val reviewing = !prompt.loading && prompt.problem == null
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("external-afirma-fetch"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = {
            val title = when {
                reviewing -> R.string.wave13_afirma_download_question
                prompt.loading -> R.string.wave13_afirma_loading
                else -> R.string.wave13_afirma_stopped
            }
            Text(stringResource(title))
        },
        text = {
            ExternalOwnerWindow(owner?.generation, owner?.onWindow)
            FilterObscuredTouches()
            ExternalFetchSummary(prompt)
        },
        confirmButton = {
            if (reviewing) {
                TextButton(
                    onClick = externalOwnerClick(owner?.generation, owner?.canConfirm, onConfirm),
                    enabled = armed,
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

@Composable
private fun ExternalFetchSummary(prompt: ExternalAfirmaFetchPrompt) {
    val server = remember(prompt.retrieval) { afirmaReviewAddress(prompt.retrieval) }
    val destination = remember(prompt.destination) { afirmaReviewAddress(prompt.destination) }
    val reviewing = !prompt.loading && prompt.problem == null
    val scrollState = key(prompt.token, prompt.loading, prompt.problem) { rememberScrollState() }
    Column(Modifier.verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (reviewing) {
            Text(stringResource(R.string.wave20_retrieval_review))
            Text(stringResource(R.string.external_afirma_fetch_warning))
            ExternalFetchDetails(prompt, server, destination)
        } else {
            RetrievalStatus(prompt.loading, prompt.problem)
            RetrievalDetails(prompt.token, prompt.loading, prompt.problem) {
                ExternalFetchDetails(prompt, server, destination)
                Text(stringResource(R.string.external_afirma_fetch_warning))
            }
        }
    }
}

@Composable
private fun ExternalFetchDetails(
    prompt: ExternalAfirmaFetchPrompt,
    server: okhttp3.HttpUrl?,
    destination: okhttp3.HttpUrl?,
) {
    val unknown = stringResource(R.string.wave13_afirma_unknown)
    Text(stringResource(operationLabel(prompt.operation)))
    Text(stringResource(R.string.wave13_afirma_download_from, server?.afirmaSite ?: unknown))
    val recipient = destination?.afirmaSite ?: if (prompt.destination == null) {
        stringResource(R.string.external_afirma_fetch_unknown_destination)
    } else {
        unknown
    }
    Text(stringResource(R.string.wave13_afirma_result_to, recipient))
    server?.let { Text(stringResource(R.string.afirma_retrieval_server, it.toString())) }
    destination?.let { Text(stringResource(R.string.native_afirma_destination, it.toString())) }
}

private fun operationLabel(operation: AfirmaServletOperation): Int = when (operation) {
    AfirmaServletOperation.SIGN -> R.string.native_afirma_sign
    AfirmaServletOperation.COSIGN -> R.string.native_multiphase_cosign
    AfirmaServletOperation.COUNTERSIGN -> R.string.native_multiphase_countersign
    AfirmaServletOperation.BATCH -> R.string.native_multiphase_batch
    AfirmaServletOperation.SELECT_CERTIFICATE -> R.string.native_afirma_selectcert
}
