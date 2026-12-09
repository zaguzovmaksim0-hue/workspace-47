package dev.junta.firmamobile.ui

import android.os.Handler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.ThirdPartyCookieConsent

internal data class CookieCompatibilityMenu(@StringRes val label: Int, val onClick: () -> Unit)

@Composable
internal fun rememberCookieCompatibilityMenu(
    session: SessionThirdPartyCookies?,
    navigationEpoch: () -> Long,
    allowed: () -> Boolean,
): CookieCompatibilityMenu? {
    var consent by remember(session) { mutableStateOf<ThirdPartyCookieConsent?>(null) }
    val pending = consent
    val admitted = allowed()
    SideEffect { if (!admitted) session?.invalidatePending() }
    val currentPending = pending?.takeIf { admitted && session?.canConfirm(it, navigationEpoch()) == true }
    if (session != null && currentPending != null) {
        CookieCompatibilityDialog(
            onConfirm = {
                consent = null
                if (allowed()) session.confirm(currentPending, navigationEpoch()) else session.invalidatePending()
            },
            onDismiss = {
                consent = null
                session.reset()
            },
        )
    }
    return session?.takeIf { it.available && admitted }?.let {
        CookieCompatibilityMenu(
            label = if (it.enabled) R.string.browser_cookie_disable else R.string.browser_cookie_enable,
            onClick = {
                if (allowed()) {
                    if (it.enabled) it.reset() else consent = it.request(navigationEpoch())
                }
            },
        )
    }
}

@Composable
private fun CookieCompatibilityDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var detailsExpanded by remember { mutableStateOf(false) }
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_cookie_enable), Modifier.fillMaxWidth()) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.wave22_cookie_purpose), Modifier.fillMaxWidth())
                Text(stringResource(R.string.wave22_cookie_effect), Modifier.fillMaxWidth())
                TextButton(
                    onClick = { detailsExpanded = !detailsExpanded },
                    modifier = consentActionModifier(Modifier.testTag("cookie-compatibility-details-toggle")),
                ) {
                    val label = if (detailsExpanded) R.string.wave22_cookie_less else R.string.wave22_cookie_more
                    ConsentActionLabel(stringResource(label))
                }
                if (detailsExpanded) {
                    Text(
                        stringResource(R.string.wave22_cookie_details),
                        modifier = Modifier.fillMaxWidth().testTag("cookie-compatibility-details"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = consentActionModifier(Modifier.testTag("cookie-compatibility-confirm")),
            ) {
                ConsentActionLabel(stringResource(R.string.browser_cookie_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = consentActionModifier(Modifier.testTag("cookie-compatibility-cancel")),
            ) {
                ConsentActionLabel(stringResource(R.string.cancel))
            }
        },
    )
}

/** Preserve the browser's existing completion lease until the shared cookie purge finishes. */
internal fun Handler.postAfterCookieCleanup(callback: (Boolean) -> Unit) {
    post { SessionThirdPartyCookies.afterCleanup(callback) }
}
