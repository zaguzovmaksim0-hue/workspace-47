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
    diagnosticUrl: String? = null,
) {
    val showSlow = state.shouldShowSlow()
    BrowserPageNotice(state, showSlow, onRecoverClientCertPreferences, onRetryBrowserError, onRetrySlowLoad)
    BrowserPageConnectivityAction(state, showSlow, diagnosticUrl)
    BrowserLoadingIndicator(
        visible = browserLoadingVisible(
            clientCertPreferenceState = state.clientCertPreferenceState,
            clientAuthPreparing = state.clientAuthPreparing,
            pageLoading = state.pageLoading && !state.hasTerminalLoadNotice,
        ),
    )
}

private fun BrowserPageStatusState.shouldShowSlow(): Boolean =
    slowLoad && pageLoading && !hasTerminalLoadNotice &&
        clientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE &&
        siteClearResult != SiteClearResult.FAILED && globalClearResult != false

private fun BrowserPageStatusState.shouldShowRecovery(): Boolean =
    recovery != null && !compatibilityError &&
        clientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE &&
        browserError in setOf(BrowserErrorCode.NETWORK_ERROR, BrowserErrorCode.HTTP_ERROR)

private fun BrowserPageStatusState.retryAction(
    onRecover: () -> Unit,
    onRetry: () -> Unit,
): (() -> Unit)? = when {
    clientCertPreferenceState == ClientCertPreferenceBarrierState.FAILED ||
        browserError == BrowserErrorCode.CLIENT_CERT_PREFERENCES -> onRecover
    browserError != null && (permitsRetry() || canReturnToPortalStart(browserError, dedicatedClientAuth)) -> onRetry
    else -> null
}

// Legacy status-only callers retain their contract; the live screen always supplies retryAllowed.
private fun BrowserPageStatusState.permitsRetry(): Boolean =
    retryAllowed && (recovery == null || recovery.retryGetUrl != null)

@Composable
private fun BrowserPageNotice(
    state: BrowserPageStatusState,
    showSlow: Boolean,
    onRecover: () -> Unit,
    onRetry: () -> Unit,
    onRetrySlow: () -> Unit,
) {
    val notice = browserNotice(
        compatibilityError = state.compatibilityError,
        blockedReason = state.blockedReason,
        browserError = state.browserError,
        clientCertPreferenceState = state.clientCertPreferenceState,
        dataNotice = browserDataNotice(state.siteClearResult, state.globalClearResult),
    )
    val recoveryMessage = state.recovery?.let {
        stringResource(it.issue.titleRes) + "\n" + stringResource(it.adviceRes)
    }
    if (showSlow) {
        BrowserNoticeBanner(
            message = listOfNotNull(
                notice, recoveryMessage ?: stringResource(R.string.browser_slow_load), state.interactionNotice,
            ).joinToString("\n"),
            onRetry = onRetrySlow.takeIf { state.permitsRetry() },
            liveRegionMode = LiveRegionMode.Polite,
            informational = true,
        )
    } else {
        val showRecovery = state.shouldShowRecovery()
        val primary = if (showRecovery) recoveryMessage ?: notice else notice
        val message = listOfNotNull(primary, state.interactionNotice).joinToString("\n")
        if (message.isNotEmpty()) BrowserNoticeBanner(
            message = message,
            informational = showRecovery || state.interactionNotice != null,
            liveRegionMode = if (primary == null) LiveRegionMode.Polite else browserNoticeLiveRegionMode(
                compatibilityError = state.compatibilityError,
                blockedReason = state.blockedReason,
                browserError = state.browserError,
                clientCertPreferenceState = state.clientCertPreferenceState,
                globalClearResult = state.globalClearResult,
            ),
            onRetry = state.retryAction(onRecover, onRetry),
        )
    }
}

@Composable
private fun BrowserPageConnectivityAction(
    state: BrowserPageStatusState,
    showSlow: Boolean,
    diagnosticUrl: String?,
) {
    val showNetworkError = state.browserError == BrowserErrorCode.NETWORK_ERROR &&
        !state.compatibilityError && state.clientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE
    if (diagnosticUrl != null && (showSlow || showNetworkError)) {
        BrowserConnectivityDiagnosticsAction(diagnosticUrl)
    }
}
