package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.ClientCertPreferenceClearResult
import dev.junta.firmamobile.browser.SiteClearResult

/** Report origin cleanup independently of the certificate preference barrier, before any exit. */
internal fun completeUnboundSessionClear(
    originResult: SiteClearResult,
    preferenceResult: ClientCertPreferenceClearResult,
    notify: (Int) -> Unit,
    onPreferenceFailure: () -> Unit,
    onExitBrowser: () -> Unit,
) {
    notify(
        when (originResult) {
            SiteClearResult.FAILED -> R.string.browser_clear_current_site_failed
            SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE -> R.string.browser_clear_session_limited
        },
    )
    if (preferenceResult != ClientCertPreferenceClearResult.CLEARED) {
        onPreferenceFailure()
    } else if (originResult != SiteClearResult.FAILED) {
        onExitBrowser()
    }
}
