package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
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
    val onDismiss = if (prompt.loading) onCancel else onClose
    val heading = remember { BringIntoViewRequester() }
    val body = remember { BringIntoViewRequester() }
    val review = retrievalReviewId(prompt.token, prompt.loading, prompt.problem)
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("afirma-retrieval-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        bodyModifier = Modifier.fillMaxWidth(),
        title = {
            val label = if (prompt.loading) R.string.wave13_afirma_loading else R.string.wave13_afirma_stopped
            RetrievalText(
                stringResource(label),
                Modifier.bringIntoViewRequester(heading).semantics { heading() },
            )
        },
        text = {
            RetrievalSummary(prompt, Modifier.bringIntoViewRequester(body))
            // Restore the scroll only for the same review. Do not replace the live status node on a phase change.
            var previous by rememberSaveable { mutableStateOf(review) }
            LaunchedEffect(review) {
                if (previous != review) {
                    withFrameNanos { }
                    val top = Rect(0f, 0f, 1f, 1f)
                    body.bringIntoView(top)
                    heading.bringIntoView(top)
                    previous = review
                }
            }
        },
        confirmButton = {
            val action = if (prompt.loading) "afirma-retrieval-cancel" else "afirma-retrieval-close"
            TextButton(onClick = onDismiss, modifier = consentActionModifier(Modifier.testTag(action))) {
                val label = if (prompt.loading) R.string.cancel else R.string.native_afirma_close
                RetrievalText(stringResource(label), actionLabel = true)
            }
        },
        dismissButton = {},
    )
}

@Composable
private fun RetrievalSummary(prompt: AfirmaRetrievalPrompt, modifier: Modifier) {
    val source = remember(prompt.sourceOrigin) { afirmaReviewAddress(prompt.sourceOrigin) }
    val server = remember(prompt.retrievalEndpoint) { afirmaReviewAddress(prompt.retrievalEndpoint) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        source?.let { RetrievalText(stringResource(R.string.wave13_afirma_portal, it.afirmaSite)) }
        RetrievalStatus(prompt.loading, prompt.problem)
        if (source != null || server != null) RetrievalDetails(prompt.token, prompt.loading, prompt.problem) {
            source?.let { RetrievalText(stringResource(R.string.afirma_retrieval_source, it.toString())) }
            server?.let { RetrievalText(stringResource(R.string.afirma_retrieval_server, it.toString())) }
        }
    }
}

@Composable
private fun RetrievalText(text: String, modifier: Modifier = Modifier, actionLabel: Boolean = false) {
    Text(
        AnnotatedString(text),
        modifier = if (!actionLabel || compactConsentLayout()) modifier.fillMaxWidth() else modifier,
        textAlign = if (actionLabel) TextAlign.Center else TextAlign.Unspecified,
    )
}

@Composable
internal fun AfirmaTechnicalDetails(token: UUID, content: @Composable () -> Unit) {
    var expanded by remember(token) { mutableStateOf(false) }
    val disclosureState = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.heightIn(min = 48.dp).testTag("wave13-afirma-details-toggle").semantics {
            stateDescription = disclosureState
        },
    ) {
        val label = if (expanded) R.string.wave13_afirma_hide_details else R.string.wave13_afirma_show_details
        Text(stringResource(label))
    }
    if (expanded) content()
}

@Composable
internal fun RetrievalStatus(loading: Boolean, problem: AfirmaRetrievalProblem?) {
    val label = if (loading) R.string.afirma_retrieval_loading else retrievalProblemLabel(problem)
    RetrievalText(
        stringResource(label),
        Modifier.testTag("afirma-retrieval-status").semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (loading) {
        LinearProgressIndicator(modifier = Modifier.testTag("afirma-retrieval-progress"))
    } else {
        RetrievalText(
            stringResource(retrievalNextStep(problem)),
            Modifier.testTag("afirma-retrieval-next-step"),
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

private fun retrievalReviewId(token: Any, loading: Boolean, problem: AfirmaRetrievalProblem?): String =
    "$token/$loading/$problem"

@Composable
internal fun RetrievalDetails(
    token: Any,
    loading: Boolean,
    problem: AfirmaRetrievalProblem?,
    content: @Composable () -> Unit,
) {
    // Save the local prompt identity and phase, never request URLs, document data or callbacks.
    val review = retrievalReviewId(token, loading, problem)
    var expandedReview by rememberSaveable(review) { mutableStateOf<String?>(null) }
    val expanded = expandedReview == review
    val disclosureState = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    TextButton(
        onClick = { expandedReview = if (expandedReview == review) null else review },
        modifier = consentActionModifier(Modifier.testTag("afirma-retrieval-details-toggle")).semantics {
            stateDescription = disclosureState
        },
    ) {
        val label = if (expanded) R.string.wave20_retrieval_hide_details else R.string.wave20_retrieval_show_details
        RetrievalText(stringResource(label), actionLabel = true)
    }
    if (expanded) {
        Column(
            Modifier.fillMaxWidth().testTag("afirma-retrieval-details"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
    }
}
