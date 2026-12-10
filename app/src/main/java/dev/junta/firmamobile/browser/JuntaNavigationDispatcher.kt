package dev.junta.firmamobile.browser

import android.net.Uri
import android.webkit.WebView
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.security.DiagnosticEventCode
import dev.junta.firmamobile.security.MonotonicSecurityTime
import dev.junta.firmamobile.security.SanitizedLogger
import java.time.Duration

@Suppress("TooManyFunctions")
internal class JuntaNavigationDispatcher(
    private val callbacks: BrowserNavigationCallbacks,
    private val logger: SanitizedLogger,
    private val navigationPolicy: JuntaNavigationPolicy,
    private val admitExplicitNavigation: (WebView, String) -> Unit = { targetView, url ->
        (targetView.webViewClient as? JuntaWebViewClient)?.admitExplicitNavigation(targetView, url)
    },
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
) {
    private class UpgradeAttemptState(val startedAtNanos: Long) {
        val upgradedUrls = mutableSetOf<String>()
        var upgradeCount = 0
    }

    private var activeUpgradeAttempt: UpgradeAttemptState? = null

    fun dispatch(
        view: WebView,
        request: NavigationRequest,
        currentUrl: String?,
        requireUnifiedNativeAdmission: Boolean,
    ): Boolean {
        val (targetUrl, isModernMainFrame, method) = request
        return when (val decision = navigationPolicy.decide(targetUrl, currentUrl)) {
            NavigationDecision.AllowInWebView -> {
                if (isModernMainFrame) {
                    if (request.hasUserGesture && !request.isRedirect) {
                        resetUpgradeAttempt()
                    }
                    logAllowed(targetUrl, method)
                }
                false
            }
            is NavigationDecision.OpenOfficialAutoFirma ->
                handleOfficialAutoFirma(request, decision.uri, requireUnifiedNativeAdmission)
            is NavigationDecision.UpgradeToHttps -> handleHttpsUpgrade(view, request, decision.uri)
            is NavigationDecision.OpenExternal -> handleExternalNavigation(request, decision.uri)
            is NavigationDecision.HandleAfirma ->
                handleLegacyAfirma(request, decision.request, requireUnifiedNativeAdmission)
            is NavigationDecision.Block -> handleBlockedNavigation(request, decision.reason)
        }
    }

    private fun handleOfficialAutoFirma(
        request: NavigationRequest,
        uri: Uri,
        requireUnifiedNativeAdmission: Boolean,
    ): Boolean {
        val (targetUrl, isModernMainFrame, method) = request
        if (requireUnifiedNativeAdmission || !request.modernGet) {
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                rawUrl = targetUrl,
                reason = NavigationBlockReason.UNSUPPORTED_EXTERNAL_INTENT.name,
                isMainFrame = isModernMainFrame,
                method = method,
            )
        } else {
            logger.recordBrowserEvent(DiagnosticEventCode.EXTERNAL_NAVIGATION, "AutoFirma")
            callbacks.openOfficialAutoFirma(uri)
        }
        return true
    }

    private fun handleHttpsUpgrade(view: WebView, request: NavigationRequest, uri: Uri): Boolean {
        val upgradedUrl = uri.toString()
        val deliberateNewNavigation = request.hasUserGesture && !request.isRedirect
        if (!request.modernGet || !recordHttpsUpgradeAttempt(upgradedUrl, deliberateNewNavigation)) {
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                rawUrl = request.targetUrl,
                reason = NavigationBlockReason.INSECURE_HTTP.name,
                isMainFrame = request.isModernMainFrame,
                method = request.method,
            )
            if (request.isModernMainFrame) callbacks.onNavigationBlocked(NavigationBlockReason.INSECURE_HTTP)
        } else {
            logAllowed(upgradedUrl, "GET")
            admitExplicitNavigation(view, upgradedUrl)
            view.loadUrl(upgradedUrl)
        }
        return true
    }

    @Synchronized
    private fun recordHttpsUpgradeAttempt(
        upgradedUrl: String,
        deliberateNewNavigation: Boolean,
    ): Boolean {
        val now = monotonicNanos()
        val current = activeUpgradeAttempt
        val attempt = if (
            deliberateNewNavigation ||
            current == null ||
            MonotonicSecurityTime.isExpiredOrInvalid(current.startedAtNanos, UPGRADE_WINDOW_NANOS, now)
        ) {
            UpgradeAttemptState(now).also { activeUpgradeAttempt = it }
        } else {
            current
        }
        if (attempt.upgradeCount >= MAX_CONSECUTIVE_UPGRADES || !attempt.upgradedUrls.add(upgradedUrl)) {
            return false
        }
        attempt.upgradeCount += 1
        return true
    }

    @Synchronized
    internal fun onTopLevelNavigationCompleted() {
        activeUpgradeAttempt = null
    }

    @Synchronized
    internal fun onExplicitTopLevelNavigation() {
        activeUpgradeAttempt = null
    }

    @Synchronized
    private fun resetUpgradeAttempt() {
        activeUpgradeAttempt = null
    }

    private fun handleExternalNavigation(request: NavigationRequest, uri: Uri): Boolean {
        if (!request.modernGet) {
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                rawUrl = request.targetUrl,
                reason = NavigationBlockReason.UNTRUSTED_EXTERNAL_NAVIGATION.name,
                isMainFrame = false,
                method = request.method,
            )
        } else {
            logger.recordBrowserEvent(DiagnosticEventCode.EXTERNAL_NAVIGATION, uri.host)
            callbacks.openExternal(uri)
        }
        return true
    }

    private fun handleLegacyAfirma(
        request: NavigationRequest,
        afirma: AfirmaRequest,
        requireUnifiedNativeAdmission: Boolean,
    ): Boolean {
        if (requireUnifiedNativeAdmission || !request.isModernMainFrame) {
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                rawUrl = request.targetUrl,
                reason = NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN.name,
                isMainFrame = false,
                method = request.method,
            )
        } else {
            logger.recordAfirmaRequest(afirma)
            callbacks.onAfirmaRequest(afirma)
        }
        return true
    }

    private fun handleBlockedNavigation(request: NavigationRequest, reason: NavigationBlockReason): Boolean {
        val event = if (reason == NavigationBlockReason.PLAY_STORE_FALLBACK) {
            DiagnosticEventCode.PLAY_STORE_FALLBACK_INTERCEPTED
        } else {
            DiagnosticEventCode.NAVIGATION_BLOCKED
        }
        logger.recordNavigationEvent(
            code = event,
            rawUrl = request.targetUrl,
            reason = reason.name,
            isMainFrame = request.isModernMainFrame,
            method = request.method,
        )
        if (request.isModernMainFrame) callbacks.onNavigationBlocked(reason)
        return true
    }

    private fun logAllowed(targetUrl: String, method: String) {
        logger.recordNavigationEvent(
            code = DiagnosticEventCode.NAVIGATION_ALLOWED,
            rawUrl = targetUrl,
            isMainFrame = true,
            method = method,
        )
    }

    private companion object {
        val UPGRADE_WINDOW: Duration = Duration.ofSeconds(10)
        val UPGRADE_WINDOW_NANOS: Long = MonotonicSecurityTime.durationNanos(UPGRADE_WINDOW)
        const val MAX_CONSECUTIVE_UPGRADES = 4
    }
}

internal data class NavigationRequest(
    val targetUrl: String,
    val isModernMainFrame: Boolean,
    val method: String,
    val hasUserGesture: Boolean,
    val isRedirect: Boolean,
    val observation: ClientAuthObservationGuard.Snapshot?,
) {
    val modernGet: Boolean get() = isModernMainFrame && method.equals("GET", ignoreCase = true)
}
