package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

/** The callback has no authenticated frame origin or destination; the prompt must not invent either. */
@Suppress("FunctionNaming")
@Composable
internal fun BrowserPopupConfirmationDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AccessibleConsentDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                text = AnnotatedString(stringResource(R.string.browser_popup_confirmation_title)),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        bodyModifier = Modifier.fillMaxWidth(),
        text = {
            FilterObscuredTouches()
            // Keep the localized paragraphs together; no trusted origin is known for this request.
            Text(
                text = AnnotatedString(stringResource(R.string.browser_popup_confirmation_message)),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = consentActionModifier(Modifier.widthIn(min = 48.dp))) {
                PopupConsentActionLabel(stringResource(R.string.browser_popup_confirmation_open))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = consentActionModifier(Modifier.widthIn(min = 48.dp).testTag("browser-popup-cancel")),
            ) {
                PopupConsentActionLabel(stringResource(R.string.browser_popup_confirmation_cancel))
            }
        },
        modifier = Modifier.testTag("browser-popup-confirmation"),
    )
}

/** Use the measured annotated paragraph for both rendering and API 36 layout inspection. */
@Composable
private fun PopupConsentActionLabel(label: String) {
    Text(
        text = AnnotatedString(label),
        modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
        textAlign = TextAlign.Center,
        softWrap = true,
    )
}
