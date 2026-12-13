package dev.junta.firmamobile.ui.browseraddons

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.modofacil.ConsentEvidence
import dev.junta.firmamobile.modofacil.ConsentRequest
import dev.junta.firmamobile.modofacil.Payload
import dev.junta.firmamobile.signing.SigningPayloadKind
import dev.junta.firmamobile.signing.SigningUiState

internal fun AfirmaConsentPrompt.simpleRequest(): ConsentRequest {
    val evidence = ConsentEvidence(
        payload = when {
            details.providedDigestAlgorithm != null -> Payload.DIGEST
            fileInput != null || details.payloadBytes == 0 || details.batchItems != null -> Payload.UNAVAILABLE
            else -> Payload.DOCUMENT
        },
        externalCaller = details.externalContext != null,
        delegated = details.delegatedSigning,
        legacySha1 = details.algorithm?.replace("-", "")?.contains("SHA1", ignoreCase = true) == true,
        saveOnDevice = fileTransfer != null,
        batchItems = details.batchItems,
        providedDigestItems = details.providedDigestItems,
    )
    return ConsentRequest(details.sourceOrigin, details.destination, details.operation, details.format, evidence)
}

internal fun SigningUiState.AwaitingConfirmation.simpleRequest(unverified: Boolean): ConsentRequest {
    val count = batchDocumentReview?.documentLabels?.size
    val evidence = ConsentEvidence(
        payload = when (documentConsent.payloadKind) {
            SigningPayloadKind.DOCUMENT_BYTES -> Payload.DOCUMENT
            SigningPayloadKind.DIGEST -> Payload.DIGEST
            SigningPayloadKind.CHALLENGE -> Payload.CHALLENGE
            else -> Payload.UNAVAILABLE
        },
        legacySha1 = requiresLegacySha1Warning,
        compatibilityUnverified = unverified,
        batchItems = count,
    )
    // This channel replies to the same site through its bound native bridge.
    val origin = "https://" + siteHost
    return ConsentRequest(origin, origin, if (count == null) "sign" else "batch", format, evidence)
}

/** Supplement the original security review; never replace, arm or accept it. */
@Composable
internal fun PlainConsent(token: Any, request: ConsentRequest) {
    var show by remember(token) { mutableStateOf(false) }
    FilterChip(
        selected = show,
        onClick = { show = !show },
        label = { Text(stringResource(R.string.v15_portal_facil)) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("consent-simple-mode"),
    )
    if (show) {
        val card = request.card(LocalConfiguration.current.locales[0])
        card.rows.forEachIndexed { index, row ->
            Text(
                row, modifier = Modifier.testTag("plain-consent-" + index),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
