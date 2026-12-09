package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

/** A key deletion is irreversible; opening or dismissing this dialog never removes a record. */
@Composable
internal fun savedCertificateKeyDeletionDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    certificateName: String? = null,
    withKey: Boolean = true,
) {
    // Persist only the open/consumed bit, never the certificate or a removal callback.
    val decision = rememberDialogDecision(rememberSaveable(saver = RemovalDecisionSaver) { DialogDecision() })
    val dismiss = { decision.deliver(onDismiss) }
    AccessibleConsentDialog(
        onDismissRequest = dismiss,
        bodyModifier = Modifier.fillMaxWidth(),
        title = {
            val title = if (certificateName == null) R.string.wave14_cert_delete_title
                else R.string.wave20_cert_removal_title
            Text(AnnotatedString(stringResource(title)), Modifier.fillMaxWidth())
        },
        text = { certificateDeletionBody(certificateName, withKey) },
        confirmButton = {
            TextButton(
                onClick = { decision.deliver(onConfirm) },
                enabled = decision.open,
                modifier = consentActionModifier(Modifier.testTag("confirm-key-deletion")),
            ) {
                certificateDeletionActionLabel(stringResource(R.string.wave14_cert_delete_action))
            }
        },
        dismissButton = {
            TextButton(
                onClick = dismiss,
                enabled = decision.open,
                modifier = consentActionModifier(Modifier.testTag("cancel-key-deletion")),
            ) {
                certificateDeletionActionLabel(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun certificateDeletionBody(certificateName: String?, withKey: Boolean) {
    val warning = when {
        certificateName == null -> R.string.wave14_cert_delete_body
        withKey -> R.string.wave20_cert_removal_key_warning
        else -> R.string.wave20_cert_removal_record_warning
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        certificateName?.let {
            Text(
                AnnotatedString(it),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth().testTag("certificate-removal-name"),
            )
        }
        Text(
            AnnotatedString(stringResource(warning)),
            modifier = Modifier.fillMaxWidth().testTag("certificate-removal-warning"),
        )
    }
}

/** Bounded labels avoid intrinsic-width rounding at nonlinear Android font scales. */
@Composable
private fun certificateDeletionActionLabel(label: String) {
    Text(
        AnnotatedString(label),
        modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
        textAlign = TextAlign.Center,
        softWrap = true,
    )
}

/** One terminal choice per visible dialog, consumed before user code (including re-entrant callbacks) runs. */
internal class DialogDecision(initiallyOpen: Boolean = true) {
    var open by mutableStateOf(initiallyOpen)
        private set

    fun deliver(action: () -> Unit) {
        if (!open) return
        close()
        action()
    }

    fun close() { open = false }
}

private val RemovalDecisionSaver = Saver<DialogDecision, Boolean>(save = { it.open }, restore = ::DialogDecision)

@Composable
internal fun rememberDialogDecision(): DialogDecision = rememberDialogDecision(remember { DialogDecision() })

@Composable
private fun rememberDialogDecision(decision: DialogDecision): DialogDecision {
    DisposableEffect(decision) { onDispose(decision::close) }
    return decision
}
