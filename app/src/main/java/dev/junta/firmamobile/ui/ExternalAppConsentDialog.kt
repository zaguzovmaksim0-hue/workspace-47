package dev.junta.firmamobile.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R

@Composable
internal fun ExternalAppConsentDialog(
    details: ExternalAppConsentDetails,
    onOpenApp: () -> Unit,
    onOpenWeb: () -> Unit,
    onCancel: () -> Unit,
) {
    AccessibleConsentDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("external-app-dialog"),
        title = { Text(stringResource(R.string.external_app_title)) },
        text = { ExternalHandoffBody(details, onOpenWeb) },
        confirmButton = {
            TextButton(
                onClick = onOpenApp,
                enabled = details.canOpenApp,
                modifier = consentActionModifier(Modifier.testTag("external-app-open")),
            ) { Text(stringResource(R.string.external_app_open)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = consentActionModifier(Modifier.testTag("external-app-cancel"))) {
                Text(stringResource(R.string.cancel))
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    )
}

@Composable
private fun ExternalHandoffBody(details: ExternalAppConsentDetails, onOpenWeb: () -> Unit) {
    val label = requestedAppLabel(details.requestedPackage?.takeIf { details.canOpenApp })
    val summary = details.summary(label)
    val nextStep = externalHandoffNextStep(summary.kind, details.canOpenApp, details.fallbackHost != null)
    val source = details.sourceHost ?: stringResource(R.string.browser_address_unavailable)
    if (summary.kind == HandoffAppKind.OTHER) {
        Text(stringResource(R.string.external_app_source, source), Modifier.testTag("external-app-source"))
    }
    if (details.canOpenApp) ExternalHandoffSummary(summary)
    if (!details.canOpenApp) ExternalHandoffGuidance(nextStep)
    details.contactDestination?.let { Text(stringResource(R.string.external_app_contact_destination, it)) }
    details.contactSubject?.let { Text(stringResource(R.string.external_app_contact_subject, it)) }
    details.fallbackHost?.let { host ->
        TextButton(onClick = onOpenWeb, modifier = consentActionModifier(Modifier.testTag("external-app-web"))) {
            Text(stringResource(R.string.wave12_handoff_web_alternative, host))
        }
    }
    if (details.canOpenApp) ExternalHandoffGuidance(nextStep)
    HandoffTechnicalDetails(
        listOfNotNull(
            if (summary.kind != HandoffAppKind.OTHER) stringResource(R.string.external_app_source, source) else null,
            details.scheme?.let { stringResource(R.string.external_app_scheme, it) },
            details.requestedPackage?.let { stringResource(R.string.external_app_package, it) },
            stringResource(R.string.external_app_copy),
        ).joinToString("\n"),
    )
}

@Composable
private fun ExternalHandoffSummary(summary: HandoffAppSummary) {
    Text(when (summary.kind) {
        HandoffAppKind.PHONE -> stringResource(R.string.wave12_handoff_phone)
        HandoffAppKind.EMAIL -> stringResource(R.string.wave12_handoff_email)
        HandoffAppKind.OTHER -> summary.installedName?.let { stringResource(R.string.wave12_handoff_named, it) }
            ?: stringResource(R.string.wave12_handoff_generic)
    })
}

@Composable
private fun ExternalHandoffGuidance(nextStep: ExternalHandoffNextStep) {
    nextStep.message?.let {
        Text(stringResource(it), Modifier.testTag("external-app-next-step"))
    }
}
