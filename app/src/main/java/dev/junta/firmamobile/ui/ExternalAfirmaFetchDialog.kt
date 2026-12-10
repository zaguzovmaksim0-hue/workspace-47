package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt
import java.util.UUID

@Composable
internal fun ExternalAfirmaFetchDialog(
    prompt: ExternalAfirmaFetchPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    owner: ExternalOwnerBinding? = null,
) {
    val armed = rememberConsentArmed(prompt.token)
    val reviewing = !prompt.loading && prompt.problem == null
    val decision = key(prompt.token, prompt.loading, prompt.problem) { rememberDialogDecision() }
    val dismiss = { decision.deliver(onDismiss) }
    val disclosure = rememberFetchDisclosure(prompt)
    val heading = remember { BringIntoViewRequester() }
    val summary = remember { BringIntoViewRequester() }
    AccessibleConsentDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.testTag("external-afirma-fetch"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        bodyModifier = Modifier.fillMaxWidth(),
        title = {
            val title = when {
                reviewing -> R.string.wave13_afirma_download_question
                prompt.loading -> R.string.wave13_afirma_loading
                else -> R.string.wave13_afirma_stopped
            }
            Text(
                AnnotatedString(stringResource(title)),
                Modifier.fillMaxWidth().bringIntoViewRequester(heading),
            )
        },
        text = {
            ExternalOwnerWindow(owner?.generation, owner?.onWindow)
            FilterObscuredTouches()
            ExternalFetchSummary(prompt, disclosure, Modifier.bringIntoViewRequester(summary))
            // Do not replace the owner window or rewind a restored review of the same operation.
            LaunchedEffect(disclosure) {
                if (!disclosure.positioned) {
                    withFrameNanos { }
                    val start = Rect(0f, 0f, 1f, 1f)
                    summary.bringIntoView(start)
                    heading.bringIntoView(start)
                    disclosure.positioned = true
                }
            }
        },
        confirmButton = {
            if (reviewing) {
                ExternalFetchConfirm(owner, armed, decision, onConfirm)
            }
        },
        dismissButton = {
            TextButton(
                onClick = dismiss,
                enabled = decision.open,
                modifier = consentActionModifier(Modifier.testTag("external-afirma-fetch-dismiss")),
            ) {
                val label = if (prompt.problem == null) R.string.cancel else R.string.native_afirma_close
                ExternalFetchActionLabel(stringResource(label))
            }
        },
    )
}

private class FetchDisclosure(initialExpanded: Boolean = false, var positioned: Boolean = false) {
    var expanded by mutableStateOf(initialExpanded)
}

@Composable
private fun rememberFetchDisclosure(prompt: ExternalAfirmaFetchPrompt): FetchDisclosure {
    // Save presentation only. A restored view cannot supply a prompt, URLs or authority to fetch.
    val scope = remember(prompt.token, prompt.loading, prompt.problem) {
        UUID.nameUUIDFromBytes("${prompt.token}/${prompt.loading}/${prompt.problem}".encodeToByteArray()).toString()
    }
    val saver = remember(scope) {
        listSaver<FetchDisclosure, Any>(
            save = { listOf(scope, it.expanded, it.positioned) },
            restore = { saved ->
                if (saved.firstOrNull() == scope) {
                    FetchDisclosure(saved.getOrNull(1) == true, saved.getOrNull(2) == true)
                } else {
                    null
                }
            },
        )
    }
    return rememberSaveable(scope, saver = saver) { FetchDisclosure() }
}

@Composable
private fun ExternalFetchConfirm(
    owner: ExternalOwnerBinding?,
    armed: Boolean,
    decision: DialogDecision,
    onConfirm: () -> Unit,
) {
    TextButton(
        onClick = externalOwnerClick(owner?.generation, owner?.canConfirm) {
            if (armed) decision.deliver(onConfirm)
        },
        enabled = armed && decision.open,
        modifier = consentActionModifier(Modifier.testTag("external-afirma-fetch-confirm")),
    ) { ExternalFetchActionLabel(stringResource(R.string.external_afirma_fetch_confirm)) }
}

@Composable
private fun ExternalFetchActionLabel(label: String) {
    Text(
        AnnotatedString(label),
        modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
        textAlign = TextAlign.Center,
        softWrap = true,
    )
}

@Composable
private fun ExternalFetchSummary(
    prompt: ExternalAfirmaFetchPrompt,
    disclosure: FetchDisclosure,
    modifier: Modifier,
) {
    val server = remember(prompt.retrieval) { afirmaReviewAddress(prompt.retrieval) }
    val destination = remember(prompt.destination) { afirmaReviewAddress(prompt.destination) }
    val reviewing = !prompt.loading && prompt.problem == null
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (reviewing) {
            Text(AnnotatedString(stringResource(R.string.wave20_retrieval_review)), Modifier.fillMaxWidth())
            Text(AnnotatedString(stringResource(R.string.external_afirma_fetch_warning)), Modifier.fillMaxWidth())
            ExternalFetchDetails(prompt, server, destination)
        } else {
            RetrievalStatus(prompt.loading, prompt.problem)
            ExternalFetchTechnicalDetails(disclosure) {
                ExternalFetchDetails(prompt, server, destination)
                Text(AnnotatedString(stringResource(R.string.external_afirma_fetch_warning)), Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ExternalFetchTechnicalDetails(disclosure: FetchDisclosure, content: @Composable () -> Unit) {
    val expanded = disclosure.expanded
    TextButton(
        onClick = { disclosure.expanded = !expanded },
        modifier = consentActionModifier(Modifier.testTag("afirma-retrieval-details-toggle")),
    ) {
        val label = if (expanded) R.string.wave20_retrieval_hide_details else R.string.wave20_retrieval_show_details
        ExternalFetchActionLabel(stringResource(label))
    }
    if (expanded) {
        Column(
            Modifier.fillMaxWidth().testTag("afirma-retrieval-details"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
    }
}

@Composable
private fun ExternalFetchDetails(
    prompt: ExternalAfirmaFetchPrompt,
    server: okhttp3.HttpUrl?,
    destination: okhttp3.HttpUrl?,
) {
    val unknown = stringResource(R.string.wave13_afirma_unknown)
    Text(AnnotatedString(stringResource(operationLabel(prompt.operation))), Modifier.fillMaxWidth())
    Text(
        AnnotatedString(stringResource(R.string.wave13_afirma_download_from, server?.afirmaSite ?: unknown)),
        Modifier.fillMaxWidth(),
    )
    val recipient = destination?.afirmaSite ?: if (prompt.destination == null) {
        stringResource(R.string.external_afirma_fetch_unknown_destination)
    } else {
        unknown
    }
    Text(AnnotatedString(stringResource(R.string.wave13_afirma_result_to, recipient)), Modifier.fillMaxWidth())
    server?.let {
        val serverText = stringResource(R.string.afirma_retrieval_server, it.toString())
        Text(AnnotatedString(serverText), Modifier.fillMaxWidth())
    }
    destination?.let {
        val destinationText = stringResource(R.string.native_afirma_destination, it.toString())
        Text(AnnotatedString(destinationText), Modifier.fillMaxWidth())
    }
}

private fun operationLabel(operation: AfirmaServletOperation): Int = when (operation) {
    AfirmaServletOperation.SIGN -> R.string.native_afirma_sign
    AfirmaServletOperation.COSIGN -> R.string.native_multiphase_cosign
    AfirmaServletOperation.COUNTERSIGN -> R.string.native_multiphase_countersign
    AfirmaServletOperation.BATCH -> R.string.native_multiphase_batch
    AfirmaServletOperation.SELECT_CERTIFICATE -> R.string.native_afirma_selectcert
}
