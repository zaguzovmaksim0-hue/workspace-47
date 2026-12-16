package dev.junta.firmamobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaMutedInk

@Suppress("LongParameterList")
@Composable
internal fun CertificateSelectionConfirmationDialog(
    host: String,
    certificateOwner: String,
    safeDescription: String,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
    requestKey: Any = Triple(host, certificateOwner, safeDescription),
) {
    val confirmArmed = rememberConsentArmed(listOf(requestKey, host, certificateOwner, safeDescription))
    AccessibleConsentDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(AnnotatedString(stringResource(R.string.certificate_selection_title))) },
        text = {
            FilterObscuredTouches()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsentSiteLine(host)
                Text(stringResource(R.string.signing_operation, safeDescription))
                Text(stringResource(R.string.signing_certificate, certificateDisplayNameText(certificateOwner)))
                ConsentNote(stringResource(R.string.certificate_selection_public_only))
            }
        },
        confirmButton = {
            Button(
                onClick = onContinue,
                colors = consentButtonColors(),
                enabled = confirmArmed,
                modifier = consentActionModifier(Modifier.testTag("certificate-selection-confirm")),
            ) {
                ConsentActionLabel(AnnotatedString(stringResource(R.string.certificate_selection_confirm)))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = consentActionModifier(Modifier.testTag("certificate-selection-cancel")),
            ) {
                ConsentActionLabel(AnnotatedString(stringResource(R.string.cancel)))
            }
        },
    )
}

@Composable
private fun ConsentSiteLine(host: String) {
    val address = BrowserAddressPresentation.hostForConfirmation(host)
        ?: stringResource(R.string.browser_address_unavailable)
    Text(
        stringResource(R.string.certificate_selection_domain, address),
        modifier = Modifier.fillMaxWidth().background(Firma.surface, RoundedCornerShape(18.dp)).padding(12.dp),
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun ConsentNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = JuntaMutedInk)
}

internal data class ClientAuthConsentIdentity(val owner: String, val fingerprint: String?)

internal data class ClientAuthDialogActions(
    val onContinue: () -> Unit,
    val onUnlock: () -> Unit,
    val onCancel: () -> Unit,
)

@Composable
internal fun ClientAuthConfirmationDialog(
    organization: String,
    host: String,
    certificate: ClientAuthConsentIdentity,
    actions: ClientAuthDialogActions,
) {
    val confirmArmed = rememberConsentArmed(host to certificate.fingerprint)
    AccessibleConsentDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag("client-auth-confirmation"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(AnnotatedString(stringResource(R.string.interactive_tls_title))) },
        text = {
            FilterObscuredTouches()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsentSiteLine(host)
                Text(stringResource(R.string.client_auth_organization, organization))
                Text(stringResource(R.string.signing_operation, stringResource(R.string.client_auth_tls_operation)))
                Text(stringResource(R.string.signing_certificate, certificateDisplayNameText(certificate.owner)))
                ConsentNote(stringResource(R.string.client_auth_certificate_only_domain))
                if (certificate.fingerprint == null) {
                    ConsentNote(stringResource(R.string.client_auth_unlock_and_retry))
                }
            }
        },
        confirmButton = {
            if (certificate.fingerprint == null) {
                Button(
                    onClick = actions.onUnlock,
                    colors = consentButtonColors(),
                    modifier = consentActionModifier(Modifier.testTag("client-auth-confirmation-unlock")),
                ) {
                    ConsentActionLabel(AnnotatedString(stringResource(R.string.interactive_tls_unlock)))
                }
            } else Button(
                onClick = actions.onContinue,
                colors = consentButtonColors(),
                enabled = confirmArmed,
                modifier = consentActionModifier(Modifier.testTag("client-auth-confirmation-continue")),
            ) {
                ConsentActionLabel(AnnotatedString(stringResource(R.string.continue_to_portal)))
            }
        },
        dismissButton = {
            TextButton(
                onClick = actions.onCancel,
                modifier = consentActionModifier(Modifier.testTag("client-auth-confirmation-cancel")),
            ) {
                ConsentActionLabel(AnnotatedString(stringResource(R.string.cancel)))
            }
        },
    )
}

// Match the shared consent layout, using the annotated paragraph path on API 36.
@Composable
private fun ConsentActionLabel(text: AnnotatedString) {
    Text(
        text = text,
        modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
        textAlign = TextAlign.Center,
        softWrap = true,
    )
}

@Composable
internal fun AfirmaObservationDialog(
    request: AfirmaRequest,
    certificateOwner: String,
    onDismiss: () -> Unit,
    onOpenOfficial: () -> Unit,
) {
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.wave13_dialogs_external_title)) },
        text = {
            FilterObscuredTouches()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsentSiteLine(request.origin.host)
                Text(stringResource(R.string.afirma_request_certificate, certificateDisplayNameText(certificateOwner)))
                ConsentNote(stringResource(R.string.wave13_dialogs_external_review))
                ObservationDetails(request)
            }
        },
        confirmButton = {
            Button(onClick = onOpenOfficial, colors = consentButtonColors(), modifier = consentActionModifier()) {
                Text(stringResource(R.string.open_official_autofirma))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = consentActionModifier()) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun ObservationDetails(request: AfirmaRequest) {
    var expanded by remember(request) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, modifier = consentActionModifier()) {
        val label = if (expanded) R.string.native_consent_hide_details else R.string.native_consent_show_details
        Text(stringResource(label))
    }
    if (expanded) {
        val unknown = stringResource(R.string.unknown_value)
        val format = ConsentDisplayText.label(request.singleValue("format")) ?: unknown
        val algorithm = ConsentDisplayText.label(request.singleValue("algorithm")) ?: unknown
        ConsentNote(stringResource(R.string.afirma_request_format, format))
        ConsentNote(stringResource(R.string.afirma_request_algorithm, algorithm))
    }
}
