package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.NavigationBlockReason
import dev.junta.firmamobile.browser.SiteClearResult

/** Presentation snapshot only; BrowserScreen retains operation state and WebView ownership. */
internal data class BrowserPageStatusState(
    val compatibilityError: Boolean = false,
    val blockedReason: NavigationBlockReason? = null,
    val browserError: BrowserErrorCode? = null,
    val clientCertPreferenceState: ClientCertPreferenceBarrierState = ClientCertPreferenceBarrierState.IDLE,
    val siteClearResult: SiteClearResult? = null,
    val globalClearResult: Boolean? = null,
    val clientAuthPreparing: Boolean = false,
    val pageLoading: Boolean = false,
    val slowLoad: Boolean = false,
    val recovery: PortalRecoveryFeedback? = null,
    val retryAllowed: Boolean = true,
    val interactionNotice: String? = null,
    val dedicatedClientAuth: Boolean = false,
) {
    val hasTerminalLoadNotice: Boolean
        get() = compatibilityError || blockedReason != null || browserError != null ||
            clientCertPreferenceState == ClientCertPreferenceBarrierState.FAILED
}

/** Returning to a portal entry is not replaying the failed document or form. */
internal fun canReturnToPortalStart(error: BrowserErrorCode?, dedicatedClientAuth: Boolean): Boolean =
    error == BrowserErrorCode.BLANK_DOCUMENT ||
        (dedicatedClientAuth && error == BrowserErrorCode.NETWORK_ERROR)
