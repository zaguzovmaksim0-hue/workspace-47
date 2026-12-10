package dev.junta.firmamobile.ui

import android.os.Bundle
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.ThirdPartyCookieConsent

internal data class CookieCompatibilityMenu(@StringRes val label: Int, val onClick: () -> Unit)

private data class CookieReview(val token: ThirdPartyCookieConsent, val expanded: Boolean = false)

@Composable
internal fun rememberCookieCompatibilityMenu(
    session: SessionThirdPartyCookies?,
    navigationEpoch: () -> Long,
    allowed: () -> Boolean,
): CookieCompatibilityMenu? {
    var consent by rememberSaveable(session, stateSaver = cookieReviewSaver(session, navigationEpoch)) {
        mutableStateOf<CookieReview?>(null)
    }
    val pending = consent
    val admitted = allowed()
    val current = pending?.takeIf { admitted && session?.canConfirm(it.token, navigationEpoch()) == true }
    SideEffect {
        if (!admitted) session?.invalidatePending()
        if (pending != null && current == null) consent = null
    }
    if (session != null && current != null) key(current.token) {
        CookieCompatibilityDialog(
            detailsExpanded = current.expanded,
            onDetailsToggle = { consent = current.copy(expanded = !current.expanded) },
            onConfirm = {
                consent = null
                if (allowed()) session.confirm(current.token, navigationEpoch()) else session.invalidatePending()
            },
            onDismiss = {
                consent = null
                if (session.canConfirm(current.token, navigationEpoch())) session.reset()
            },
        )
    }
    return session?.takeIf { it.available && admitted }?.let {
        CookieCompatibilityMenu(
            label = if (it.enabled) R.string.browser_cookie_disable else R.string.browser_cookie_enable,
            onClick = {
                if (allowed()) {
                    if (it.enabled) it.reset() else consent = it.request(navigationEpoch())?.let(::CookieReview)
                }
            },
        )
    }
}

// A saved review identifies a prompt, not permission. Only the live WebView can validate it;
// restoring the screen must never request a new grant or turn cookies on.
private fun cookieReviewSaver(session: SessionThirdPartyCookies?, currentPage: () -> Long) =
    Saver<CookieReview?, Bundle>(
        save = { review ->
            review?.run {
                Bundle().apply {
                    putString("owner", token.ownerId.toString())
                    putLong("generation", token.epoch)
                    putLong("page", token.navigationEpoch)
                    putBoolean("expanded", expanded)
                }
            }
        },
        restore = { saved ->
            session?.takeIf { it.sessionId.toString() == saved.getString("owner") }?.let { owner ->
                val page = currentPage()
                if (saved.containsKey("generation") && saved.containsKey("page") && saved.getLong("page") == page) {
                    val token = ThirdPartyCookieConsent(owner.sessionId, saved.getLong("generation"), page)
                    token.takeIf { owner.canConfirm(it, page) }?.let { CookieReview(it, saved.getBoolean("expanded")) }
                } else null
            }
        },
    )

@Composable
private fun CookieCompatibilityDialog(
    detailsExpanded: Boolean,
    onDetailsToggle: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val disclosure = stringResource(
        if (detailsExpanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_cookie_enable), Modifier.fillMaxWidth()) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.wave22_cookie_purpose), Modifier.fillMaxWidth())
                Text(stringResource(R.string.wave22_cookie_effect), Modifier.fillMaxWidth())
                TextButton(
                    onClick = onDetailsToggle,
                    modifier = consentActionModifier(
                        Modifier.testTag("cookie-compatibility-details-toggle")
                            .semantics { stateDescription = disclosure },
                    ),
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
