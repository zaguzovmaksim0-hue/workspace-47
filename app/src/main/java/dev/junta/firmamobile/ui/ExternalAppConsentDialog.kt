package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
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
    // One scroll owner keeps the review and every explicit action reachable even in a short window.
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) {
        FilterObscuredTouches()
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().testTag("external-app-dialog"),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            contentColor = AlertDialogDefaults.textContentColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.external_app_title),
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                    color = AlertDialogDefaults.titleContentColor,
                )
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                    ExternalHandoffBody(details)
                }
                ExternalHandoffActions(details, onOpenApp, onOpenWeb, onCancel)
            }
        }
    }
}

/** Primary action is always actionable; the unavailable app remains a disabled secondary action. */
@Composable
private fun ExternalHandoffActions(
    details: ExternalAppConsentDetails,
    onOpenApp: () -> Unit,
    onOpenWeb: () -> Unit,
    onCancel: () -> Unit,
) {
    val host = details.fallbackHost
    val closeOnly = !details.canOpenApp && host == null
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.End,
    ) {
        when {
            details.canOpenApp -> Button(
                onClick = onOpenApp,
                modifier = consentActionModifier(Modifier.testTag("external-app-open")),
            ) { ConsentActionLabel(stringResource(R.string.external_app_open)) }
            host != null -> Button(
                onClick = onOpenWeb,
                modifier = consentActionModifier(Modifier.testTag("external-app-web")),
            ) { ConsentActionLabel(stringResource(R.string.wave25_handoff_open_web, host)) }
            else -> Button(
                onClick = onCancel,
                modifier = consentActionModifier(Modifier.testTag("external-app-cancel")),
            ) { ConsentActionLabel(stringResource(R.string.close)) }
        }
        if (!details.canOpenApp && !closeOnly) {
            TextButton(
                onClick = onOpenApp,
                enabled = false,
                modifier = consentActionModifier(Modifier.testTag("external-app-open")),
            ) { ConsentActionLabel(stringResource(R.string.external_app_open)) }
        }
        if (details.canOpenApp && host != null) {
            TextButton(
                onClick = onOpenWeb,
                modifier = consentActionModifier(Modifier.testTag("external-app-web")),
            ) { ConsentActionLabel(stringResource(R.string.wave12_handoff_web_alternative, host)) }
        }
        if (!closeOnly) {
            TextButton(
                onClick = onCancel,
                modifier = consentActionModifier(Modifier.testTag("external-app-cancel")),
            ) { ConsentActionLabel(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun ExternalHandoffBody(details: ExternalAppConsentDetails) {
    val label = requestedAppLabel(details.requestedPackage?.takeIf { details.canOpenApp })
    val summary = details.summary(label)
    val nextStep = externalHandoffNextStep(summary.kind, details.canOpenApp, details.fallbackHost != null)
    val source = details.sourceHost ?: stringResource(R.string.browser_address_unavailable)
    if (summary.kind == HandoffAppKind.OTHER) {
        Text(
            stringResource(R.string.external_app_source, source),
            Modifier.fillMaxWidth().testTag("external-app-source"),
        )
    }
    if (details.canOpenApp) ExternalHandoffSummary(summary)
    if (!details.canOpenApp && details.fallbackHost == null) {
        Text(
            stringResource(R.string.wave25_handoff_no_alternative),
            Modifier.fillMaxWidth().testTag("external-app-next-step"),
        )
    } else if (!details.canOpenApp) {
        ExternalHandoffGuidance(nextStep)
    }
    details.contactDestination?.let {
        Text(stringResource(R.string.external_app_contact_destination, it), Modifier.fillMaxWidth())
    }
    details.contactSubject?.let {
        Text(stringResource(R.string.external_app_contact_subject, it), Modifier.fillMaxWidth())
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
    }, Modifier.fillMaxWidth())
}

@Composable
private fun ExternalHandoffGuidance(nextStep: ExternalHandoffNextStep) {
    nextStep.message?.let {
        Text(stringResource(it), Modifier.fillMaxWidth().testTag("external-app-next-step"))
    }
}
