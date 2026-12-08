package dev.junta.firmamobile.browser

import android.net.Uri
import android.webkit.WebView
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.security.DiagnosticEventCode
import dev.junta.firmamobile.security.SanitizedLogger

internal class JuntaNavigationDispatcher(
    private val callbacks: BrowserNavigationCallbacks,
    private val logger: SanitizedLogger,
    private val navigationPolicy: JuntaNavigationPolicy,
) {
    fun dispatch(
        view: WebView,
        request: NavigationRequest,
        currentUrl: String?,
        requireUnifiedNativeAdmission: Boolean,
    ): Boolean {
        val (targetUrl, isModernMainFrame, method) = request
        return when (val decision = navigationPolicy.decide(targetUrl, currentUrl)) {
            NavigationDecision.AllowInWebView -> {
                if (isModernMainFrame) logAllowed(targetUrl, method)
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
        if (!request.modernGet) {
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                rawUrl = request.targetUrl,
                reason = NavigationBlockReason.INSECURE_HTTP.name,
                isMainFrame = request.isModernMainFrame,
                method = request.method,
            )
            if (request.isModernMainFrame) callbacks.onNavigationBlocked(NavigationBlockReason.INSECURE_HTTP)
        } else {
            val upgradedUrl = uri.toString()
            logAllowed(upgradedUrl, "GET")
            (view.webViewClient as? JuntaWebViewClient)?.admitExplicitNavigation(view, upgradedUrl)
            view.loadUrl(upgradedUrl)
        }
        return true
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
