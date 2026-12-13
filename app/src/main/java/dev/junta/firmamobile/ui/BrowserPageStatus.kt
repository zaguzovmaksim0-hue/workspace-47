package dev.junta.firmamobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import dev.junta.firmamobile.ui.browseraddons.LocalPageReadiness
import dev.junta.firmamobile.ui.browseraddons.readyForOutput
import dev.junta.firmamobile.ui.browseraddons.coverPermitted
import dev.junta.firmamobile.ui.browseraddons.liveDiagnostic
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
    val output = LocalPageReadiness.current
    SideEffect {
        output?.ready = state.readyForOutput()
        output?.loading = state.coverPermitted()
    }
    val showSlow = state.shouldShowSlow()
    BrowserPageNotice(state, onRecoverClientCertPreferences, onRetryBrowserError, onRetrySlowLoad)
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

internal enum class BrowserPageNoticeAction { RECOVER, RETRY, RETRY_SLOW }

private fun BrowserPageStatusState.retryAction(): BrowserPageNoticeAction? = when {
    clientCertPreferenceState == ClientCertPreferenceBarrierState.CLEARING -> null
    clientCertPreferenceState == ClientCertPreferenceBarrierState.FAILED -> BrowserPageNoticeAction.RECOVER
    compatibilityError -> null
    browserError == BrowserErrorCode.CLIENT_CERT_PREFERENCES -> BrowserPageNoticeAction.RECOVER
    browserError != null && (permitsRetry() || canReturnToPortalStart(browserError, dedicatedClientAuth)) ->
        BrowserPageNoticeAction.RETRY
    else -> null
}

// Legacy status-only callers retain their contract; the live screen always supplies retryAllowed.
private fun BrowserPageStatusState.permitsRetry(): Boolean =
    retryAllowed && (recovery == null || recovery.retryGetUrl != null)

@Composable
private fun BrowserPageNotice(
    state: BrowserPageStatusState,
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
    val advice = if (LocalPageReadiness.current != null) state.liveDiagnostic() else null
    val guidance = advice?.let { stringResource(it) }
    val suffix = guidance?.let { "\n$it" }.orEmpty()
    val presentation = browserPageNoticePresentation(
        state, notice, recoveryMessage, stringResource(R.string.browser_slow_load),
    )
    if (presentation != null) BrowserNoticeBanner(
        message = presentation.message + suffix,
        informational = presentation.informational,
        liveRegionMode = presentation.liveRegionMode,
        onRetry = when (presentation.action) {
            BrowserPageNoticeAction.RECOVER -> onRecover
            BrowserPageNoticeAction.RETRY -> onRetry
            BrowserPageNoticeAction.RETRY_SLOW -> onRetrySlow
            null -> null
        },
    )
}

internal data class BrowserPageNoticePresentation(
    val message: String,
    val liveRegionMode: LiveRegionMode,
    val action: BrowserPageNoticeAction?,
) {
    val informational: Boolean get() = liveRegionMode == LiveRegionMode.Polite
}

internal fun browserPageNoticePresentation(
    state: BrowserPageStatusState,
    notice: String?,
    recoveryMessage: String?,
    slowMessage: String,
): BrowserPageNoticePresentation? {
    val showSlow = state.shouldShowSlow()
    val primary = if (state.shouldShowRecovery()) recoveryMessage ?: notice else notice
    // Certificate clearing and terminal failures own the banner, including supplemental feedback.
    val interaction = state.interactionNotice.takeUnless {
        state.hasTerminalLoadNotice || state.clientCertPreferenceState == ClientCertPreferenceBarrierState.CLEARING
    }
    val message = listOfNotNull(
        primary,
        (recoveryMessage ?: slowMessage).takeIf { showSlow },
        interaction,
    ).filter { it.isNotBlank() }.distinct().joinToString("\n")
    if (message.isEmpty()) return null
    val mode = if (showSlow || primary == null) LiveRegionMode.Polite else browserNoticeLiveRegionMode(
        compatibilityError = state.compatibilityError,
        blockedReason = state.blockedReason,
        browserError = state.browserError,
        clientCertPreferenceState = state.clientCertPreferenceState,
        globalClearResult = state.globalClearResult,
    )
    val action = if (showSlow) BrowserPageNoticeAction.RETRY_SLOW.takeIf { state.permitsRetry() }
    else state.retryAction()
    return BrowserPageNoticePresentation(message, mode, action)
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
