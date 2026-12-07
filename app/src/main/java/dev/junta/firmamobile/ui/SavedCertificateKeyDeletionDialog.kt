package dev.junta.firmamobile.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R

/** A key deletion is irreversible; opening or dismissing this dialog never removes a record. */
@Composable
internal fun savedCertificateKeyDeletionDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val decision = rememberDialogDecision()
    val dismiss = { decision.deliver(onDismiss) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.keystore_key_delete_title)) },
        text = { Text(stringResource(R.string.keystore_key_delete_warning)) },
        confirmButton = {
            TextButton(
                onClick = { decision.deliver(onConfirm) },
                enabled = decision.open,
                modifier = Modifier.testTag("confirm-key-deletion"),
            ) {
                Text(stringResource(R.string.saved_certificate_remove))
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = decision.open, modifier = Modifier.testTag("cancel-key-deletion")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** One terminal choice per visible dialog, consumed before user code (including re-entrant callbacks) runs. */
internal class DialogDecision {
    var open by mutableStateOf(true)
        private set

    fun deliver(action: () -> Unit) {
        if (!open) return
        close()
        action()
    }

    fun close() { open = false }
}

@Composable
internal fun rememberDialogDecision(): DialogDecision {
    val decision = remember { DialogDecision() }
    DisposableEffect(decision) { onDispose(decision::close) }
    return decision
}
