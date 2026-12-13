package dev.junta.firmamobile.ui.browseraddons

import android.os.SystemClock
import android.webkit.WebViewClient
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.ui.BrowserPageStatusState
import dev.junta.firmamobile.ui.PortalRecoveryIssue
import dev.junta.firmamobile.ui.polish.DarkWebViewAntiFlashPolicy
import dev.junta.firmamobile.ui.theme.JuntaDarkPalette
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.LocalJuntaPalette
import kotlinx.coroutines.delay

internal fun BrowserPageStatusState.coverPermitted(): Boolean =
    pageLoading && !hasTerminalLoadNotice && !slowLoad && !clientAuthPreparing && !dedicatedClientAuth &&
        interactionNotice == null && clientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE

/** Supplement the existing message, never replace a blocked-request or unconfirmed-submission warning. */
internal fun BrowserPageStatusState.liveDiagnostic(): Int? {
    val error = browserError ?: return null
    val guarded = clientCertPreferenceState != ClientCertPreferenceBarrierState.IDLE || dedicatedClientAuth
    val receiptFirst = recovery != null && recovery.retryGetUrl == null
    return when {
        guarded || compatibilityError || blockedReason != null -> null
        receiptFirst -> null
        error == BrowserErrorCode.NETWORK_ERROR && recovery?.issue == PortalRecoveryIssue.TIMEOUT ->
            diagnosticLabel(error, WebViewClient.ERROR_TIMEOUT)
        else -> diagnosticLabel(error, null)
    }
}

@Composable
internal fun PortalCover(readiness: PageReadiness, epoch: Long) {
    if (LocalJuntaPalette.current != JuntaDarkPalette || LocalPortalOutput.current == null) return
    // Re-key the cover only. Recreating the actual browser here would lose the form and its session.
    key(readiness, epoch) {
        CoverForNavigation(readiness.loading, LocalPortalPreferences.current.reduceMotion)
    }
}

@Composable
private fun CoverForNavigation(loading: Boolean, reduce: Boolean) {
    val policy = remember(reduce) {
        val fade = if (reduce) 0L else DarkWebViewAntiFlashPolicy.DEFAULT_FADE_OUT_DURATION_MS
        DarkWebViewAntiFlashPolicy(darkModeEnabled = true, fadeOutDurationMs = fade)
    }
    var visible by remember(policy) { mutableStateOf(false) }
    val opacity = remember(policy) { Animatable(1f) }
    // The owner already retires failed and superseded requests. One timer per loading edge, never per frame.
    LaunchedEffect(policy, loading) {
        val state = if (loading) {
            opacity.snapTo(1f)
            val start = policy.onPageStarted(url = null, nowMs = SystemClock.elapsedRealtime())
            visible = start.isCoverVisible
            delay(policy.safetyTimeoutMs)
            policy.onSafetyTimeout(requireNotNull(start.timeoutDeadlineMs), start.navigationId)
        } else {
            policy.onPageFinished()
        }
        if (state.isCoverVisible) {
            opacity.animateTo(0f, tween(durationMillis = state.fadeOutDurationMs.toInt()))
            policy.onFadeOutCompleted(state.navigationId)
        }
        visible = false
    }
    if (!visible) return
    Box(
        Modifier.fillMaxSize().testTag("portal-loading-cover").graphicsLayer { alpha = opacity.value }
            .background(JuntaPaper)
            .pointerInput(Unit) {
                // Never forward an obscured tap to the page underneath.
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            },
    )
}
