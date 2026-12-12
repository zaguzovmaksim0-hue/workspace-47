package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.PublicBrowserAddress
import java.net.URI

// Above the parser's 8,192-character limit: preserve accepted URLs without saving unbounded pastes in Activity state.
private const val SAVED_DRAFT_LIMIT = 16 * 1024

private val publicDraftSaver = Saver<String, String>(
    save = { publicWebSavedDraft(it) },
    restore = { publicWebSavedDraft(it) },
)

internal fun publicWebSavedDraft(raw: String): String = when {
    raw.length <= SAVED_DRAFT_LIMIT -> raw
    raw.isBlank() -> ""
    else -> {
        val end = SAVED_DRAFT_LIMIT - 1
        raw.take(if (raw[end - 1].isHighSurrogate()) end - 1 else end) + "…"
    }
}

/** Restore only the text, never an authorization or pending navigation. Recompute admission and error on restore. */
@Composable
internal fun PublicWebOpenDialog(onOpen: (URI) -> Unit, onDismiss: () -> Unit) {
    var address by rememberSaveable(stateSaver = publicDraftSaver) { mutableStateOf("") }
    val submittedAddress = address
    val input = remember(submittedAddress) { PublicBrowserAddress.UserInput.inspect(submittedAddress) }
    val admitted = input.address
    val rejection = when {
        submittedAddress.isBlank() || admitted != null -> null
        input.tooLong -> R.string.catalog_address_too_long
        else -> R.string.wave33_public_address_error
    }
    val decision = rememberDialogDecision()
    val dismiss = {
        decision.deliver {
            address = ""
            onDismiss()
        }
    }
    val submit: () -> Unit = {
        currentPublicAddress(decision.open, address, submittedAddress, admitted)?.let { uri ->
            decision.deliver {
                address = ""
                onOpen(uri)
            }
        }
    }
    AccessibleConsentDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.testTag("public-web-open-dialog"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.public_web_open_title), Modifier.fillMaxWidth()) },
        text = {
            PublicAddressField(address, { address = publicWebSavedDraft(it) }, decision.open, rejection, submit)
            if (rejection == null) {
                val host = ConsentDisplayText.host(admitted?.host)
                PublicAddressFeedback(
                    host?.let { stringResource(R.string.wave12_handoff_web_destination, it) }
                        ?: stringResource(R.string.wave12_handoff_web_prompt),
                    rejected = false,
                )
            }
            HandoffTechnicalDetails(stringResource(R.string.public_web_open_hint))
        },
        confirmButton = {
            PublicAddressAction(
                R.string.public_browsing_open, decision.open && admitted != null, submit,
                Modifier.testTag("public-web-open-confirm"),
            )
        },
        dismissButton = { PublicAddressAction(R.string.cancel, decision.open, dismiss) },
    )
}

@Composable
private fun PublicAddressAction(
    @StringRes label: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keep regular buttons content-sized. A stacked action already has exact full-width constraints.
    TextButton(
        onClick = onClick, enabled = enabled, modifier = consentActionModifier(modifier).width(IntrinsicSize.Max),
    ) {
        Text(AnnotatedString(stringResource(label)), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

/** Both submit gestures must act on exactly the draft that was validated, while the dialog is still open. */
internal fun currentPublicAddress(open: Boolean, current: String, validated: String, admitted: URI?): URI? =
    admitted?.takeIf { open && current == validated }

@Composable
private fun PublicAddressFeedback(message: String, rejected: Boolean) {
    val announcement = if (rejected) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
    Text(
        AnnotatedString(message),
        modifier = Modifier.fillMaxWidth().testTag("public-web-destination").then(announcement),
        softWrap = true,
    )
}

@Composable
private fun PublicAddressField(
    address: String,
    onEdit: (String) -> Unit,
    enabled: Boolean,
    @StringRes rejection: Int?,
    submit: () -> Unit,
) {
    val guidance = rejection?.let { stringResource(it) }
    val errorSemantics = if (guidance != null) Modifier.semantics { error(guidance) } else Modifier
    OutlinedTextField(
        value = address, onValueChange = onEdit, enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag("public-web-address").then(errorSemantics),
        isError = guidance != null,
        supportingText = if (guidance != null) {
            { PublicAddressFeedback(guidance, rejected = true) }
        } else null,
        label = { Text(AnnotatedString(stringResource(R.string.wave12_handoff_address))) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { submit() }),
        trailingIcon = if (address.isEmpty()) null else {
            {
                IconButton(
                    onClick = { onEdit("") }, enabled = enabled,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("public-web-address-clear"),
                ) {
                    Icon(painterResource(R.drawable.ic_ui_close), stringResource(R.string.catalog_address_clear))
                }
            }
        },
    )
}
