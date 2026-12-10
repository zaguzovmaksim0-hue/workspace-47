package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.InteractiveClientAuthProblem
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt

@Composable
internal fun InteractiveClientAuthDialog(
    prompt: InteractiveClientAuthPrompt,
    onConfirm: () -> Unit,
    onUnlock: () -> Unit,
    onCancel: () -> Unit,
) {
    val confirmArmed = rememberConsentArmed(prompt.token to prompt.canConfirm)
    AccessibleConsentDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("interactive-client-auth"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        bodyModifier = Modifier.fillMaxWidth(),
        title = { ClientAuthText(stringResource(R.string.interactive_tls_title)) },
        text = {
            FilterObscuredTouches()
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ClientAuthSummary(prompt)
                if (prompt.canConfirm) {
                    TextButton(
                        onClick = onUnlock,
                        modifier = consentActionModifier(Modifier.testTag("interactive-client-auth-change")),
                    ) {
                        ConsentActionLabel(stringResource(R.string.interactive_tls_change))
                    }
                }
                SigningTechnicalDetails(
                    prompt.token,
                    "interactive-client-auth-details-toggle",
                    "interactive-client-auth-details",
                ) {
                    ClientAuthText(stringResource(R.string.interactive_tls_server, "https://${prompt.server}"))
                    ClientAuthText(stringResource(R.string.interactive_tls_page, prompt.pageOrigin))
                    ClientAuthText(stringResource(R.string.interactive_tls_cache_notice))
                    ClientAuthText(stringResource(R.string.interactive_tls_rsa_boundary))
                    ClientAuthText(stringResource(R.string.compatibility_operation_notice))
                }
            }
        },
        confirmButton = {
            Button(
                enabled = prompt.canChooseCertificate && (!prompt.canConfirm || confirmArmed),
                onClick = if (prompt.canConfirm) onConfirm else onUnlock,
                modifier = consentActionModifier(Modifier.testTag(
                    if (prompt.canConfirm) "interactive-client-auth-confirm" else "interactive-client-auth-unlock",
                )),
            ) {
                ConsentActionLabel(stringResource(
                    if (prompt.canConfirm) R.string.interactive_tls_confirm else R.string.interactive_tls_unlock,
                ))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = consentActionModifier(Modifier.testTag("interactive-client-auth-cancel")),
            ) {
                ConsentActionLabel(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun ClientAuthSummary(prompt: InteractiveClientAuthPrompt) {
    ClientAuthText(stringResource(R.string.interactive_tls_operation))
    SigningSummaryCard {
        ClientAuthText(stringResource(R.string.interactive_tls_server, prompt.server))
        val page = consentEndpointSummary(prompt.pageOrigin)
        // The controller supplies canonical DNS endpoints. Ports remain visible
        // on the requesting server and in the full technical origins.
        if (!page.substringBefore(':').equals(prompt.server.substringBefore(':'), ignoreCase = true)) {
            ClientAuthText(stringResource(R.string.interactive_tls_page, page))
        }
        prompt.certificateOwner?.let {
            ClientAuthText(stringResource(
                R.string.wave22_client_auth_owner, certificateDisplayNameText(it),
            ))
        }
    }
    ClientAuthProblemNotice(prompt)
    if (prompt.canConfirm) ClientAuthText(stringResource(R.string.wave22_client_auth_session))
}

@Composable
private fun ClientAuthProblemNotice(prompt: InteractiveClientAuthPrompt) {
    val message = when (prompt.problem) {
        InteractiveClientAuthProblem.NO_CERTIFICATE -> R.string.interactive_tls_unlock_copy
        InteractiveClientAuthProblem.INCOMPATIBLE_CERTIFICATE ->
            prompt.certificateProblem?.hintRes() ?: R.string.interactive_tls_incompatible
        InteractiveClientAuthProblem.UNSUPPORTED_SERVER_KEY_TYPE -> R.string.interactive_tls_unsupported_server
        else -> return
    }
    ClientAuthText(stringResource(message))
}

/** Let long hosts and holder names wrap against the card width, not a rounded intrinsic width. */
@Composable
private fun ClientAuthText(value: String) {
    Text(value, modifier = Modifier.fillMaxWidth(), softWrap = true)
}
