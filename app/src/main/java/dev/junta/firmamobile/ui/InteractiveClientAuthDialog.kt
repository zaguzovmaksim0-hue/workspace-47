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
    AccessibleConsentDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("interactive-client-auth"),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.interactive_tls_title), Modifier.fillMaxWidth()) },
        text = {
            FilterObscuredTouches()
            Column(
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
                    Text(stringResource(R.string.interactive_tls_server, "https://${prompt.server}"))
                    Text(stringResource(R.string.interactive_tls_page, prompt.pageOrigin))
                    Text(stringResource(R.string.interactive_tls_cache_notice))
                    Text(stringResource(R.string.interactive_tls_rsa_boundary))
                    Text(stringResource(R.string.compatibility_operation_notice))
                }
            }
        },
        confirmButton = {
            Button(
                enabled = prompt.canChooseCertificate,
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
    Text(stringResource(R.string.interactive_tls_operation), Modifier.fillMaxWidth())
    SigningSummaryCard {
        Text(stringResource(R.string.interactive_tls_server, prompt.server))
        val page = consentEndpointSummary(prompt.pageOrigin)
        // The controller supplies canonical DNS endpoints. Ports remain visible
        // on the requesting server and in the full technical origins.
        if (!page.substringBefore(':').equals(prompt.server.substringBefore(':'), ignoreCase = true)) {
            Text(stringResource(R.string.interactive_tls_page, page))
        }
        prompt.certificateOwner?.let {
            Text(stringResource(
                R.string.wave22_client_auth_owner, certificateDisplayNameText(it),
            ))
        }
    }
    ClientAuthProblemNotice(prompt)
    if (prompt.canConfirm) Text(stringResource(R.string.wave22_client_auth_session), Modifier.fillMaxWidth())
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
    Text(stringResource(message), Modifier.fillMaxWidth())
}
