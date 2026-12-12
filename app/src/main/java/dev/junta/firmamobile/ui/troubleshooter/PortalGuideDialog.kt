package dev.junta.firmamobile.ui.troubleshooter

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
import dev.junta.firmamobile.ui.AccessibleConsentDialog
import dev.junta.firmamobile.ui.ConsentActionLabel
import dev.junta.firmamobile.ui.consentActionModifier
import dev.junta.firmamobile.ui.expat.PortalCopy
import dev.junta.firmamobile.ui.expat.PortalLabel

private class AdviceCard(val title: PortalLabel, val first: PortalLabel, val second: PortalLabel)

private fun PortalProblem.card(): AdviceCard = when (this) {
    PortalProblem.ACCESS -> AdviceCard(PortalLabel.ACCESS, PortalLabel.ACCESS_CHECK, PortalLabel.ACCESS_DATA)
    PortalProblem.POPUP -> AdviceCard(PortalLabel.POPUP, PortalLabel.POPUP_CHECK, PortalLabel.POPUP_SAFE)
    PortalProblem.MOBILE -> AdviceCard(PortalLabel.MOBILE, PortalLabel.MOBILE_CHECK, PortalLabel.MOBILE_SAFE)
    PortalProblem.SIGNED -> AdviceCard(PortalLabel.SIGNED, PortalLabel.SIGNED_CHECK, PortalLabel.SIGNED_JOURNAL)
    PortalProblem.CERTIFICATE -> AdviceCard(
        PortalLabel.CERTIFICATE, PortalLabel.CERTIFICATE_CHECK, PortalLabel.CERTIFICATE_SAFE,
    )
}

private val transportWarning = AdviceCard(
    PortalLabel.CERTIFICATE, PortalLabel.SECURITY_STOP, PortalLabel.SECURITY_VERIFY,
)

/** The sole action is a fresh, user-requested handoff to the existing certificate panel. */
@Composable
internal fun PortalGuideDialog(
    copy: PortalCopy,
    state: PortalGuideState,
    advice: () -> PortalAdvice,
    onChangeCertificate: () -> Unit,
) {
    val step = state.step ?: return
    val securityStop = advice().signal == PortalSignal.TRANSPORT
    val card = if (securityStop) transportWarning else step.problem?.card()
    key(step, securityStop) {
        AccessibleConsentDialog(
            onDismissRequest = state::close,
            modifier = Modifier.testTag("portal-help"),
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(copy[card?.title ?: PortalLabel.WHICH_PROBLEM]) },
            text = {
                if (card == null) {
                    ChooseProblem(copy) { state.choose(step, it) }
                } else {
                    Text("1. " + copy[card.first])
                    Text("2. " + copy[card.second], modifier = Modifier.testTag("portal-help-second"))
                    if (!securityStop && step.problem == PortalProblem.CERTIFICATE) {
                        CertificateAction(copy, step, advice().pickerAllowed()) {
                            state.requestPicker(step, { advice().pickerAllowed() }, onChangeCertificate)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = state::close,
                    modifier = consentActionModifier(Modifier.testTag("portal-help-close")),
                ) { ConsentActionLabel(copy[PortalLabel.CLOSE]) }
            },
            dismissButton = {
                if (card != null && !securityStop) {
                    TextButton(
                        onClick = { state.choose(step, null) },
                        modifier = consentActionModifier(Modifier.testTag("portal-help-restart")),
                    ) { ConsentActionLabel(copy[PortalLabel.ANOTHER_PROBLEM]) }
                }
            },
        )
    }
}

@Composable
private fun ChooseProblem(copy: PortalCopy, onChoose: (PortalProblem) -> Unit) {
    PortalProblem.entries.forEach { issue ->
        TextButton(
            onClick = { onChoose(issue) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("portal-help-" + issue.name),
        ) {
            Text(copy[issue.card().title], modifier = Modifier.fillMaxWidth(), softWrap = true)
        }
    }
}

@Composable
private fun CertificateAction(copy: PortalCopy, step: GuideStep, enabled: Boolean, choose: () -> Unit) {
    if (!enabled || step.unavailable) {
        Text(copy[PortalLabel.PICKER_UNAVAILABLE], modifier = Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
        })
    }
    if (enabled) {
        Button(
            onClick = choose,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("portal-help-picker"),
        ) { Text(stringResource(R.string.browser_change_certificate)) }
    }
}
