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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                source?.let { Text(stringResource(R.string.wave13_afirma_portal, it.afirmaSite)) }
                if (prompt.loading) {
                    LinearProgressIndicator(modifier = Modifier.testTag("afirma-retrieval-progress"))
                    Text(stringResource(R.string.afirma_retrieval_loading))
                } else {
                    Text(stringResource(afirmaRetrievalProblemLabel(prompt.problem)))
                    Text(stringResource(R.string.afirma_retrieval_restart))
                }
                if (source != null || server != null) AfirmaTechnicalDetails(prompt.token) {
                    source?.let { Text(stringResource(R.string.afirma_retrieval_source, it.toString())) }
                    server?.let { Text(stringResource(R.string.afirma_retrieval_server, it.toString())) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = if (prompt.loading) onCancel else onClose,
                modifier = Modifier.testTag(if (prompt.loading) "afirma-retrieval-cancel" else "afirma-retrieval-close"),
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

internal fun afirmaRetrievalProblemLabel(problem: AfirmaRetrievalProblem?): Int = when (problem) {
    AfirmaRetrievalProblem.UNSUPPORTED -> R.string.afirma_retrieval_unsupported
    AfirmaRetrievalProblem.CANCELLED -> R.string.afirma_retrieval_cancelled
    AfirmaRetrievalProblem.EXPIRED -> R.string.afirma_retrieval_expired
    else -> R.string.afirma_retrieval_failed
}
