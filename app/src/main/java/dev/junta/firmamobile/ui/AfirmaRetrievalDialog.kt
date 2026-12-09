package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaEndpointPolicy
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
import java.net.URI
import java.net.URISyntaxException
import java.util.UUID
import okhttp3.HttpUrl

/** Display data only: never carries a query, fragment, or the credentials of a request. */
internal fun afirmaReviewAddress(value: String?): HttpUrl? {
    if (value == null) return null
    return try {
        AfirmaEndpointPolicy.canonical(URI(value)).newBuilder().query(null).build()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: URISyntaxException) {
        null
    }
}

internal val HttpUrl.afirmaSite: String get() = if (port == HTTPS_PORT) host else "$host:$port"
private const val HTTPS_PORT = 443

@Composable
internal fun AfirmaRetrievalDialog(prompt: AfirmaRetrievalPrompt, onCancel: () -> Unit, onClose: () -> Unit) {
    val source = remember(prompt.sourceOrigin) { afirmaReviewAddress(prompt.sourceOrigin) }
    val server = remember(prompt.retrievalEndpoint) { afirmaReviewAddress(prompt.retrievalEndpoint) }
    AlertDialog(
        onDismissRequest = if (prompt.loading) onCancel else onClose,
        modifier = Modifier.testTag("afirma-retrieval-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = {
            val label = if (prompt.loading) R.string.wave13_afirma_loading else R.string.wave13_afirma_stopped
            Text(stringResource(label))
        },
        text = {
            val scrollState = key(prompt.token, prompt.loading, prompt.problem) { rememberScrollState() }
            Column(Modifier.verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                source?.let {
                    Text(stringResource(R.string.wave13_afirma_portal, it.afirmaSite), Modifier.fillMaxWidth())
                }
                RetrievalStatus(prompt.loading, prompt.problem)
                if (source != null || server != null) RetrievalDetails(prompt.token, prompt.loading, prompt.problem) {
                    source?.let {
                        Text(stringResource(R.string.afirma_retrieval_source, it.toString()), Modifier.fillMaxWidth())
                    }
                    server?.let {
                        Text(stringResource(R.string.afirma_retrieval_server, it.toString()), Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = if (prompt.loading) onCancel else onClose,
                modifier = Modifier.testTag(
                    if (prompt.loading) "afirma-retrieval-cancel" else "afirma-retrieval-close",
                ),
            ) { Text(stringResource(if (prompt.loading) R.string.cancel else R.string.native_afirma_close)) }
        },
    )
}

@Composable
internal fun AfirmaTechnicalDetails(token: UUID, content: @Composable () -> Unit) {
    var expanded by remember(token) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("wave13-afirma-details-toggle")) {
        Text(stringResource(if (expanded) R.string.wave13_afirma_hide_details else R.string.wave13_afirma_show_details))
    }
    if (expanded) content()
}

@Composable
internal fun RetrievalStatus(loading: Boolean, problem: AfirmaRetrievalProblem?) {
    val label = if (loading) R.string.afirma_retrieval_loading else retrievalProblemLabel(problem)
    Text(
        stringResource(label),
        Modifier.fillMaxWidth().testTag("afirma-retrieval-status").semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (loading) {
        LinearProgressIndicator(modifier = Modifier.testTag("afirma-retrieval-progress"))
    } else {
        Text(
            stringResource(retrievalNextStep(problem)),
            Modifier.fillMaxWidth().testTag("afirma-retrieval-next-step"),
        )
    }
}

private fun retrievalProblemLabel(problem: AfirmaRetrievalProblem?): Int = when (problem) {
    AfirmaRetrievalProblem.UNSUPPORTED -> R.string.afirma_retrieval_unsupported
    AfirmaRetrievalProblem.CANCELLED -> R.string.afirma_retrieval_cancelled
    AfirmaRetrievalProblem.EXPIRED -> R.string.afirma_retrieval_expired
    else -> R.string.afirma_retrieval_failed
}

private fun retrievalNextStep(problem: AfirmaRetrievalProblem?): Int = when (problem) {
    AfirmaRetrievalProblem.CANCELLED -> R.string.wave20_retrieval_cancelled_next
    AfirmaRetrievalProblem.EXPIRED -> R.string.wave20_retrieval_expired_next
    AfirmaRetrievalProblem.UNSUPPORTED -> R.string.wave20_retrieval_unsupported_next
    else -> R.string.wave20_retrieval_failed_next
}

@Composable
internal fun RetrievalDetails(
    token: Any,
    loading: Boolean,
    problem: AfirmaRetrievalProblem?,
    content: @Composable () -> Unit,
) {
    var expanded by remember(token, loading, problem) { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.testTag("afirma-retrieval-details-toggle"),
    ) {
        val label = if (expanded) R.string.wave20_retrieval_hide_details else R.string.wave20_retrieval_show_details
        Text(stringResource(label))
    }
    if (expanded) {
        Column(
            Modifier.testTag("afirma-retrieval-details"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
    }
}
