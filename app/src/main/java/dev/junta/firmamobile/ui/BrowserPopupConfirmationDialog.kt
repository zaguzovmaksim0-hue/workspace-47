package dev.junta.firmamobile.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R

/** The callback has no authenticated frame origin or destination; the prompt must not invent either. */
@Suppress("FunctionNaming")
@Composable
internal fun BrowserPopupConfirmationDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AccessibleConsentDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.browser_popup_confirmation_title)) },
        text = {
            FilterObscuredTouches()
            // This is the consent itself, not technical detail: retain it even when space is tight.
            Text(stringResource(R.string.browser_popup_confirmation_message))
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = consentActionModifier()) {
                Text(stringResource(R.string.browser_popup_confirmation_open))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = consentActionModifier(Modifier.testTag("browser-popup-cancel"))) {
                Text(stringResource(R.string.browser_popup_confirmation_cancel))
            }
        },
        modifier = Modifier.testTag("browser-popup-confirmation"),
    )
}
