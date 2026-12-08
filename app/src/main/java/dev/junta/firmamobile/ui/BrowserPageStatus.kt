package dev.junta.firmamobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.SiteClearResult

@Composable
internal fun BrowserPageStatus(
    state: BrowserPageStatusState,
    onRecoverClientCertPreferences: () -> Unit,
    onRetryBrowserError: () -> Unit,
    onRetrySlowLoad: () -> Unit = onRetryBrowserError,
) {
    val notice = browserNotice(
        compatibilityError = state.compatibilityError,
        blockedReason = state.blockedReason,
        browserError = state.browserError,
        clientCertPreferenceState = state.clientCertPreferenceState,
        dataNotice = browserDataNotice(state.siteClearResult, state.globalClearResult),
    )
    val showSlow = state.slowLoad && state.pageLoading &&
        !state.hasTerminalLoadNotice &&
        state.clientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE &&
        state.siteClearResult != SiteClearResult.FAILED && state.globalClearResult != false
    if (showSlow) {
        BrowserNoticeBanner(
            message = listOfNotNull(notice, stringResource(R.string.browser_slow_load)).joinToString("\n"),
            onRetry = onRetrySlowLoad,
            liveRegionMode = LiveRegionMode.Polite,
            informational = true,
        )
    }
    notice?.takeUnless { showSlow }?.let { message ->
        BrowserNoticeBanner(
            message = message,
            liveRegionMode = browserNoticeLiveRegionMode(
                compatibilityError = state.compatibilityError,
                blockedReason = state.blockedReason,
                browserError = state.browserError,
                clientCertPreferenceState = state.clientCertPreferenceState,
                globalClearResult = state.globalClearResult,
            ),
            onRetry = when {
                state.clientCertPreferenceState == ClientCertPreferenceBarrierState.FAILED ||
                    state.browserError == BrowserErrorCode.CLIENT_CERT_PREFERENCES ->
                    onRecoverClientCertPreferences
                state.browserError != null -> onRetryBrowserError
                else -> null
            },
        )
    }
    BrowserLoadingIndicator(
        visible = browserLoadingVisible(
            clientCertPreferenceState = state.clientCertPreferenceState,
            clientAuthPreparing = state.clientAuthPreparing,
            pageLoading = state.pageLoading && !state.hasTerminalLoadNotice,
        ),
    )
}
