package dev.junta.firmamobile.afirma.external

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.FileStep
import dev.junta.firmamobile.afirma.servlet.InputStep
import dev.junta.firmamobile.ui.AccessibleConsentDialog
import dev.junta.firmamobile.ui.ConsentDetails
import dev.junta.firmamobile.ui.ConsentEndpointDetails
import dev.junta.firmamobile.ui.ConsentPdfPreview
import dev.junta.firmamobile.ui.ConsentProblem
import dev.junta.firmamobile.ui.ConsentSignaturePolicy
import dev.junta.firmamobile.ui.ExternalOwnerBinding
import dev.junta.firmamobile.ui.ExternalOwnerWindow
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.JuntaPanelShape
import dev.junta.firmamobile.ui.NativeAfirmaConsentDialog
import dev.junta.firmamobile.ui.NativeConsentActions
import dev.junta.firmamobile.ui.certificateDisplayNameText
import dev.junta.firmamobile.ui.consentActionModifier
import dev.junta.firmamobile.ui.externalOwnerClick
import dev.junta.firmamobile.ui.rememberConsentArmed
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated

@Composable
internal fun FileAwareConsentDialog(
    prompt: AfirmaConsentPrompt,
    onConfirm: () -> Unit,
    onUnlock: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) = FileAwareConsentDialog(prompt, NativeConsentActions(onConfirm, onUnlock, onCancel, onDismiss))

@Composable
internal fun FileAwareConsentDialog(
    prompt: AfirmaConsentPrompt,
    actions: NativeConsentActions,
    owner: ExternalOwnerBinding? = null,
) {
    val transfer = prompt.fileTransfer
    val input = prompt.fileInput
    if (transfer == null && input == null && !prompt.selectedOnDevice) {
        NativeAfirmaConsentDialog(prompt, actions, owner)
        return
    }
    val operation = transfer ?: input ?: prompt.token
    val launcher = rememberDocumentLauncher(operation, browser = prompt.details.externalContext == null)
    val open = input?.step?.collectAsState()?.value
    val save = transfer?.step?.collectAsState()?.value
    if (prompt.waitingForPicker(open, save)) return
    val panel = AfirmaDocumentStage(prompt, actions, launcher).panel(open, save)
    val armed = rememberConsentArmed(Triple(prompt.token, open, save)) &&
        (prompt.details.externalContext == null || owner?.generation != null)
    AccessibleConsentDialog(
        onDismissRequest = panel.secondary?.run ?: actions.onDismiss,
        modifier = Modifier.testTag("afirma-document-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        shape = JuntaPanelShape,
        containerColor = JuntaPaperElevated,
        tonalElevation = 0.dp,
        bodyModifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
        title = { Text(stringResource(panel.heading), style = MaterialTheme.typography.titleLarge) },
        text = {
            ExternalOwnerWindow(owner?.generation, owner?.onWindow)
            FilterObscuredTouches()
            FileStageBody(prompt, panel)
        },
        confirmButton = { panel.primary?.let { FileStageButton(it, owner, armed) } },
        dismissButton = {
            panel.secondary?.let {
                TextButton(it.run, modifier = consentActionModifier(Modifier.testTag("afirma-file-secondary"))) {
                    Text(stringResource(it.label))
                }
            }
        },
    )
}

@Composable
private fun AfirmaConsentPrompt.waitingForPicker(open: InputStep?, save: FileStep?): Boolean {
    val background = fileInput?.parked?.collectAsState()?.value == true ||
        fileTransfer?.parked?.collectAsState()?.value == true
    return background || open is InputStep.Picking || save is FileStep.Picking
}

@Composable
private fun FileStageButton(action: FileAction, owner: ExternalOwnerBinding?, armed: Boolean) {
    val view = LocalView.current
    val close = action.label == R.string.native_afirma_close
    val authorizedClick = externalOwnerClick(owner?.generation, owner?.canConfirm) {
        if (view.isAttachedToWindow && view.isShown && view.hasWindowFocus()) action.run()
    }
    Button(
        onClick = if (close) action.run else authorizedClick,
        enabled = close || armed,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("afirma-file-primary"),
        shape = JuntaPanelShape,
    ) { Text(stringResource(action.label)) }
}

@Composable
private fun FileStageBody(prompt: AfirmaConsentPrompt, panel: DocumentPanel) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(panel.notice), style = MaterialTheme.typography.titleSmall)
        panel.detail?.let { Text(stringResource(it)) }
        if (prompt.details.externalContext != null) {
            Text(stringResource(R.string.document_stage_external), color = MaterialTheme.colorScheme.error)
        }
        ConsentEndpointDetails(prompt)
        if (prompt.phase == AfirmaConsentPhase.REVIEW) {
            prompt.details.format?.let { Text(stringResource(R.string.native_afirma_format, it)) }
            prompt.details.algorithm?.let { Text(stringResource(R.string.native_afirma_algorithm, it)) }
            if (prompt.fileInput == null) FileSignatureReview(prompt)
        }
        if (prompt.fileTransfer?.step?.collectAsState()?.value is FileStep.ChooseTarget) {
            Text(stringResource(R.string.document_stage_suggested, prompt.fileTransfer.output.fileName))
        }
        val signingFailed = prompt.problem == AfirmaConsentProblem.FAILED &&
            prompt.fileTransfer?.outcome == null && prompt.fileInput == null
        if (signingFailed || prompt.problem == AfirmaConsentProblem.EXPIRED) ConsentProblem(prompt)
    }
}

@Composable
private fun FileSignatureReview(prompt: AfirmaConsentPrompt) {
    prompt.certificateOwner?.let { name ->
        Text(stringResource(R.string.native_consent_certificate_label), style = MaterialTheme.typography.labelMedium)
        Text(certificateDisplayNameText(name))
    }
    if (prompt.details.requiresExactCertificate) Text(stringResource(R.string.native_afirma_exact_certificate))
    Text(stringResource(R.string.signing_clean_compatibility_notice))
    ConsentPdfPreview(prompt, true)
    ConsentSignaturePolicy(prompt)
    ConsentProblem(prompt)
    ConsentDetails(prompt)
}
