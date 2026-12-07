package dev.junta.firmamobile.browser

import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.net.http.SslError
import android.os.Build
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.ClientCertRequest
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.security.DiagnosticEventCode
import dev.junta.firmamobile.security.SanitizedLogger
import dev.junta.firmamobile.profile.ClientAuthTransitionMode
import dev.junta.firmamobile.profile.HttpMethod
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.strictClientAuthHttpsUri
import dev.junta.firmamobile.profile.matchesSourceUrl
import dev.junta.firmamobile.profile.matchesRequestUrl
import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class BrowserErrorCode {
    NETWORK_ERROR,
    HTTP_ERROR,
    SSL_ERROR,
    RENDER_PROCESS_GONE,
    SAFE_BROWSING,
    CLIENT_CERT_PREFERENCES,
    BLANK_DOCUMENT,
}

interface BrowserNavigationCallbacks {
    fun openExternal(uri: Uri)

    fun openOfficialAutoFirma(uri: Uri)

    fun onAfirmaRequest(request: AfirmaRequest)

    fun onNavigationBlocked(reason: NavigationBlockReason)

    fun onBrowserError(error: BrowserErrorCode)

    fun onRenderProcessGone(view: WebView) {
        onBrowserError(BrowserErrorCode.RENDER_PROCESS_GONE)
    }

    fun onTopLevelNavigationStarted(url: String) = Unit

    fun onTopLevelUrlChanged(url: String) = Unit

    fun onTopLevelPageFinished(url: String) = Unit
}

class JuntaWebViewClient(
    private val callbacks: BrowserNavigationCallbacks,
    private val logger: SanitizedLogger,
    private val navigationPolicy: JuntaNavigationPolicy,
    private val currentPageUrl: (WebView) -> String? = { webView -> webView.url },
    private val isActiveWebView: (WebView) -> Boolean = { true },
    private val clientAuthAuthorizer: ClientAuthNavigationAuthorizer? = null,
    private val activeProfileId: () -> ProfileId? = { null },
    private val currentNavigationEpoch: () -> Long = { 0L },
    private val onClientAuthTarget: (AuthorizedClientAuthTarget) -> Unit = {},
    private val onPreconfirmedClientAuthNetworkTimeout:
        (AuthorizedClientAuthTarget, String) -> Boolean = { _, _ -> false },
    private val onInPlaceClientAuthChallenge:
        (AuthorizedClientAuthTarget, ClientCertRequest, String?) -> Unit = { _, request, _ -> request.ignore() },
    private val resolveConfirmedClientAuthContinuationUrl: (String) -> AuthorizedClientAuthTarget? = { null },
    private val isConfirmedClientAuthReturnUrl: (String) -> Boolean = { false },
    private val onInteractiveClientAuthChallenge: (WebView, ClientCertRequest) -> Unit = { _, request -> request.ignore() },
    private val onInteractiveClientAuthSslError: (WebView, String?) -> Unit = { _, _ -> },
    private val onNativeAfirmaInvocation: (WebView, String, String) -> Boolean = { _, _, _ -> false },
    private val onExternalAppRequest: (WebView, ExternalAppLink) -> Boolean = { _, _ -> false },
) : WebViewClient() {
    private val authState = ClientAuthObservationState()
    private val authObserver = MainFrameAuthObserver(
        authState, clientAuthAuthorizer, activeProfileId, currentNavigationEpoch, logger,
    )

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        if (!isCurrentWebView(view)) return true
        val targetUrl = request.url.toString()
        return if (!request.isForMainFrame && NativeAfirmaNavigation.extract(targetUrl) != null) {
            // WebResourceRequest does not identify the initiating frame's origin.
            // A trusted top-level page cannot authorize an embedded frame's request.
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                rawUrl = targetUrl,
                reason = NavigationBlockReason.UNSUPPORTED_AFIRMA_FRAME.name,
                isMainFrame = false,
                method = request.method,
            )
            callbacks.onNavigationBlocked(NavigationBlockReason.UNSUPPORTED_AFIRMA_FRAME)
            true
        } else handleNavigation(
            view,
            targetUrl,
            request.isForMainFrame,
            request.method,
            request.hasGesture() && !request.isRedirect,
            request.isRedirect,
        )
    }

    @Deprecated("Legacy callback retained for old WebView implementations")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
        handleNavigation(view, url, false, UNKNOWN_METHOD)

    private fun handleNavigation(
        view: WebView,
        targetUrl: String,
        isModernMainFrame: Boolean,
        method: String,
        hasUserGesture: Boolean = false,
        isRedirect: Boolean = false,
    ): Boolean {
        if (!isCurrentWebView(view)) return true
        if (isModernMainFrame && method.equals(GET_METHOD, ignoreCase = true)) {
            val nativeUri = NativeAfirmaNavigation.extract(targetUrl)
            val page = currentPageUrl(view)
            if (nativeUri != null && page != null && onNativeAfirmaInvocation(view, nativeUri, page)) return true
            // Ordinary app links are not a new AutoFirma trust path. Only the
            // current, visible main-frame user click can offer a separate
            // confirmation; no external Activity is started from this callback.
            if (hasUserGesture && page != null && PublicBrowserAddress.parse(page) != null &&
                view.isShown && view.hasWindowFocus()
            ) {
                ExternalAppLink.parse(targetUrl)?.let { link ->
                    if (onExternalAppRequest(view, link)) return true
                }
            }
        }
        if (isModernMainFrame) {
            recordVeaAuthReturnDiagnostic(targetUrl)
            val continuation = resolveConfirmedClientAuthContinuationUrl(targetUrl)
            if (continuation != null && continuation.profileId == activeProfileId() &&
                !continuation.isExpiredOrInvalid()
            ) {
                authState.pendingInPlaceClientAuth.set(
                    PendingInPlaceClientAuth(continuation, currentNavigationEpoch()),
                )
                logger.recordNavigationEvent(
                    code = DiagnosticEventCode.NAVIGATION_ALLOWED,
                    rawUrl = targetUrl,
                    isMainFrame = true,
                    method = method,
                )
                return false
            }
            if (isConfirmedClientAuthReturnUrl(targetUrl)) {
                logger.recordNavigationEvent(
                    code = DiagnosticEventCode.NAVIGATION_ALLOWED,
                    rawUrl = targetUrl,
                    isMainFrame = true,
                    method = method,
                )
                return false
            }
        }
        val currentUrl = currentPageUrl(view)
        val currentProfileId = activeProfileId()
        if (isModernMainFrame && !method.equals(GET_METHOD, ignoreCase = true)) {
            clientAuthAuthorizer?.observeTopLevelResourceRequest(
                activeProfileId = currentProfileId,
                currentUrl = currentUrl,
                targetUrl = targetUrl,
                method = method,
                currentEpoch = currentNavigationEpoch(),
                isMainFrameRequest = true,
            )?.let { authorized ->
                authState.pendingInPlaceClientAuth.set(
                    PendingInPlaceClientAuth(authorized, currentNavigationEpoch()),
                )
                logger.recordNavigationEvent(
                    code = DiagnosticEventCode.NAVIGATION_ALLOWED,
                    rawUrl = targetUrl,
                    isMainFrame = true,
                    method = method,
                )
                return false
            }
        }
        if (isModernMainFrame) {
            val preconfirmed = authState.preconfirmedInPlaceSource.get()
            val target = strictClientAuthHttpsUri(targetUrl)
            if (preconfirmed != null && target != null && preconfirmed.sourceObserved &&
                preconfirmed.navigationEpoch == currentNavigationEpoch() &&
                preconfirmed.authorized.profileId == currentProfileId &&
                !preconfirmed.authorized.isExpiredOrInvalid() &&
                preconfirmed.authorized.policy.matchesSourceUrl(preconfirmed.authorized.source) &&
                preconfirmed.authorized.policy.matchesRequestUrl(target)
            ) {
                val refreshed = preconfirmed.authorized.copy(target = target).refreshedAfterUserConfirmation()
                if (!authState.preconfirmedInPlaceSource.compareAndSet(preconfirmed, null)) return true
                authState.pendingInPlaceClientAuth.set(
                    PendingInPlaceClientAuth(
                        authorized = refreshed,
                        navigationEpoch = currentNavigationEpoch(),
                        preconfirmedFingerprint = preconfirmed.expectedCertificateFingerprint,
                    ),
                )
                logger.recordNavigationEvent(
                    code = DiagnosticEventCode.NAVIGATION_ALLOWED,
                    rawUrl = targetUrl,
                    isMainFrame = true,
                    method = method,
                )
                return false
            }
        }
        if (currentProfileId?.value != EuskadiClientAuthPostBridgeAdapter.PROFILE_ID) {
            clientAuthAuthorizer?.observeTopLevelNavigation(
                activeProfileId = currentProfileId,
                currentUrl = currentUrl,
                targetUrl = targetUrl,
                currentEpoch = currentNavigationEpoch(),
                isModernMainFrameRequest = isModernMainFrame,
                redirectingRequestUrl = redirectingMainFrameRequestUrl(isModernMainFrame, isRedirect),
            )?.let { authorized ->
                // Sanitized marker: separates a missing grant from a grant the confirmation UI then dropped.
                logger.recordPortalCallback("client-auth-target-authorized", authorized.target.host.orEmpty())
                onClientAuthTarget(authorized)
                return true
            }
            clientAuthAuthorizer?.declineReason(currentProfileId, targetUrl)?.let { reason ->
                logger.recordPortalCallback("client-auth-decline-$reason", Uri.parse(targetUrl).host.orEmpty())
            }
        }
        if (isModernMainFrame && isRedirect) {
            // shouldInterceptRequest is not called for redirect hops, so the next hop's origin is this target.
            authState.lastMainFrameRequest.set(MainFrameRequest(targetUrl, currentNavigationEpoch()))
        }
        return when (val decision = navigationPolicy.decide(targetUrl, currentUrl)) {
            NavigationDecision.AllowInWebView -> {
                if (isModernMainFrame) {
                    logger.recordNavigationEvent(
                        code = DiagnosticEventCode.NAVIGATION_ALLOWED,
                        rawUrl = targetUrl,
                        isMainFrame = true,
                        method = method,
                    )
                }
                false
            }
            is NavigationDecision.OpenOfficialAutoFirma -> {
                if (!isModernMainFrame || !method.equals(GET_METHOD, ignoreCase = true)) {
                    logger.recordNavigationEvent(
                        code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                        rawUrl = targetUrl,
                        reason = NavigationBlockReason.UNSUPPORTED_EXTERNAL_INTENT.name,
                        isMainFrame = isModernMainFrame,
                        method = method,
                    )
                } else {
                    logger.recordBrowserEvent(DiagnosticEventCode.EXTERNAL_NAVIGATION, "AutoFirma")
                    callbacks.openOfficialAutoFirma(decision.uri)
                }
                true
            }
            is NavigationDecision.UpgradeToHttps -> {
                if (!isModernMainFrame || !method.equals(GET_METHOD, ignoreCase = true)) {
                    logger.recordNavigationEvent(
                        code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                        rawUrl = targetUrl,
                        reason = NavigationBlockReason.INSECURE_HTTP.name,
                        isMainFrame = isModernMainFrame,
                        method = method,
                    )
                    if (isModernMainFrame) {
                        callbacks.onNavigationBlocked(NavigationBlockReason.INSECURE_HTTP)
                    }
                } else {
                    val upgradedUrl = decision.uri.toString()
                    logger.recordNavigationEvent(
                        code = DiagnosticEventCode.NAVIGATION_ALLOWED,
                        rawUrl = upgradedUrl,
                        isMainFrame = true,
                        method = GET_METHOD,
                    )
                    view.loadUrl(upgradedUrl)
                }
                true
            }
            is NavigationDecision.OpenExternal -> {
                if (!isModernMainFrame || !method.equals(GET_METHOD, ignoreCase = true)) {
                    logger.recordNavigationEvent(
                        code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                        rawUrl = targetUrl,
                        reason = NavigationBlockReason.UNTRUSTED_EXTERNAL_NAVIGATION.name,
                        isMainFrame = false,
                        method = method,
                    )
                } else {
                    logger.recordBrowserEvent(
                        DiagnosticEventCode.EXTERNAL_NAVIGATION,
                        decision.uri.host,
                    )
                    callbacks.openExternal(decision.uri)
                }
                true
            }
            is NavigationDecision.HandleAfirma -> {
                if (!isModernMainFrame) {
                    logger.recordNavigationEvent(
                        code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                        rawUrl = targetUrl,
                        reason = NavigationBlockReason.UNTRUSTED_AFIRMA_ORIGIN.name,
                        isMainFrame = false,
                        method = method,
                    )
                } else {
                    logger.recordAfirmaRequest(decision.request)
                    callbacks.onAfirmaRequest(decision.request)
                }
                true
            }
            is NavigationDecision.Block -> {
                val event = if (decision.reason == NavigationBlockReason.PLAY_STORE_FALLBACK) {
                    DiagnosticEventCode.PLAY_STORE_FALLBACK_INTERCEPTED
                } else {
                    DiagnosticEventCode.NAVIGATION_BLOCKED
                }
                logger.recordNavigationEvent(
                    code = event,
                    rawUrl = targetUrl,
                    reason = decision.reason.name,
                    isMainFrame = isModernMainFrame,
                    method = method,
                )
                if (isModernMainFrame) {
                    callbacks.onNavigationBlocked(decision.reason)
                }
                true
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (!isCurrentWebView(view)) return
        val epochBeforeStart = currentNavigationEpoch()
        authState.observedTopLevelUrl.set(url)
        val inPlaceTargetStart = authState.pendingInPlaceClientAuth.get()?.let { pending ->
            if (pending.navigationEpoch == epochBeforeStart &&
                url == pending.authorized.target.toASCIIString()
            ) {
                pending
            } else {
                authState.pendingInPlaceClientAuth.compareAndSet(pending, null)
                null
            }
        }
        val preconfirmedSourceStart = authState.preconfirmedSourceStart(url, epochBeforeStart)
        recordVeaAuthReturnDiagnostic(url)
        logger.recordNavigationEvent(
            code = DiagnosticEventCode.PAGE_STARTED,
            rawUrl = url,
            isMainFrame = true,
            method = UNKNOWN_METHOD,
        )
        callbacks.onTopLevelNavigationStarted(url)
        callbacks.onTopLevelUrlChanged(url)
        preconfirmedSourceStart?.let { started ->
            val current = authState.preconfirmedInPlaceSource.get()
            if (current != null &&
                current.authorized == started.authorized &&
                current.navigationEpoch == started.navigationEpoch &&
                current.authorized.profileId == activeProfileId() &&
                !current.authorized.isExpiredOrInvalid()
            ) {
                authState.preconfirmedInPlaceSource.compareAndSet(
                    current,
                    current.copy(navigationEpoch = currentNavigationEpoch()),
                )
            }
        }
        inPlaceTargetStart?.let { pending ->
            val current = authState.pendingInPlaceClientAuth.get()
            if (current === pending &&
                pending.authorized.profileId == activeProfileId() &&
                !pending.authorized.isExpiredOrInvalid()
            ) {
                authState.pendingInPlaceClientAuth.compareAndSet(
                    pending,
                    pending.copy(navigationEpoch = currentNavigationEpoch()),
                )
            }
        }
        clientAuthAuthorizer?.onTopLevelPageStarted(url, currentNavigationEpoch())
    }

    internal fun clearPendingClientAuth() {
        synchronized(authState.clientAuthPublicationLock) {
            authState.clientAuthGeneration.incrementAndGet()
            authState.pendingInPlaceClientAuth.set(null)
            authState.preconfirmedInPlaceSource.set(null)
            authState.lastMainFrameRequest.set(null)
            clientAuthAuthorizer?.invalidate()
        }
    }

    internal fun hasPendingClientAuth(): Boolean =
        authState.pendingInPlaceClientAuth.get() != null || authState.preconfirmedInPlaceSource.get() != null

    internal fun armConfirmedInPlaceClientAuth(
        authorized: AuthorizedClientAuthTarget,
        navigationEpoch: Long,
        expectedCertificateFingerprint: String,
    ): Boolean {
        val eligiblePolicy = authorized.policy.transitionMode in CONFIRMED_IN_PLACE_TRANSITIONS &&
            authorized.policy.requestMethod == HttpMethod.GET
        val liveSource = !authorized.isExpiredOrInvalid() && authorized.policy.matchesSourceUrl(authorized.source)
        if (!eligiblePolicy || !liveSource || navigationEpoch != currentNavigationEpoch()) return false
        synchronized(authState.clientAuthPublicationLock) {
            clearPendingClientAuth()
            authState.preconfirmedInPlaceSource.set(
                PreconfirmedInPlaceClientAuth(
                    authorized,
                    navigationEpoch,
                    sourceObserved = false,
                    expectedCertificateFingerprint = expectedCertificateFingerprint,
                ),
            )
        }
        return true
    }

    override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
        if (!isCurrentWebView(view)) {
            request.ignore()
            return
        }
        val pending = authState.pendingInPlaceClientAuth.getAndSet(null)
        val fallbackStage = inPlaceFallbackStage(pending, request)
        if (fallbackStage != null) {
            logger.recordPortalCallback(stage = fallbackStage, host = request.host)
            // This is a real platform TLS challenge, not permission inferred
            // from a navigation recipe. The optional delegate requires consent.
            onInteractiveClientAuthChallenge(view, request)
            return
        }
        val accepted = checkNotNull(pending)
        onInPlaceClientAuthChallenge(accepted.authorized, request, accepted.preconfirmedFingerprint)
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!isCurrentWebView(view)) return
        authState.observedTopLevelUrl.set(url)
        logger.recordNavigationEvent(
            code = DiagnosticEventCode.PAGE_FINISHED,
            rawUrl = url,
            isMainFrame = true,
            method = UNKNOWN_METHOD,
        )
        callbacks.onTopLevelUrlChanged(url)
        callbacks.onTopLevelPageFinished(url)
        OfvirtualPageCompatibility.apply(view, url)
        detectBlankDocument(view)
    }

    private fun detectBlankDocument(view: WebView) {
        val navigationEpoch = currentNavigationEpoch()
        val finishedUrl = authState.observedTopLevelUrl.get()
        // Many portals finish an empty shell, then render or script-navigate within ~3 s.
        Handler(Looper.getMainLooper()).postDelayed(
            {
                runCatching {
                    if (!isSameFinishedNavigation(view, navigationEpoch, finishedUrl)) return@runCatching
                    view.evaluateJavascript(BLANK_DOCUMENT_PROBE) { result ->
                        if (isCurrentBlankProbeResult(view, result, navigationEpoch, finishedUrl)) {
                            logger.recordBrowserEvent(DiagnosticEventCode.BLANK_DOCUMENT)
                            callbacks.onBrowserError(BrowserErrorCode.BLANK_DOCUMENT)
                        }
                    }
                }
            },
            BLANK_DOCUMENT_SETTLE_MILLIS,
        )
    }

    private fun isSameFinishedNavigation(view: WebView, navigationEpoch: Long, finishedUrl: String?): Boolean =
        isCurrentWebView(view) && currentNavigationEpoch() == navigationEpoch &&
            authState.observedTopLevelUrl.get() == finishedUrl

    private fun isCurrentBlankProbeResult(
        view: WebView,
        result: String?,
        navigationEpoch: Long,
        finishedUrl: String?,
    ): Boolean {
        val isBlankDocument = result?.removeSurrounding("\"", "\"") == BLANK_DOCUMENT_RESULT
        return isBlankDocument && isSameFinishedNavigation(view, navigationEpoch, finishedUrl)
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val generation = authState.clientAuthGeneration.get()
        val requestEpoch = currentNavigationEpoch()
        if (isCurrentWebView(view) && request.isForMainFrame) {
            authObserver.observeMainFrameRequest(request, requestEpoch, generation, ::recordVeaAuthReturnDiagnostic)
        }
        return null
    }

    // WebView reports a server redirect without its origin URL. Before any page commits, the redirecting
    // document is the last main-frame GET this navigation requested; a later navigation start makes it stale.
    private fun redirectingMainFrameRequestUrl(isModernMainFrame: Boolean, isRedirect: Boolean): String? {
        if (!isModernMainFrame || !isRedirect) return null
        return authState.lastMainFrameRequest.get()?.takeIf { it.navigationEpoch == currentNavigationEpoch() }?.url
    }


    override fun onReceivedSslError(
        view: WebView,
        handler: SslErrorHandler,
        error: SslError,
    ) {
        handler.cancel()
        if (isCurrentWebView(view)) {
            logger.recordBrowserEvent(DiagnosticEventCode.SSL_ERROR_CANCELLED)
            val failedUrl = runCatching { error.url }.getOrNull()
            onInteractiveClientAuthSslError(view, failedUrl)
            // Only the observed main document owns the visible page error. A TLS
            // failure in an iframe, image or another resource must not replace it.
            if (failedUrl != null && failedUrl == authState.observedTopLevelUrl.get()) {
                callbacks.onBrowserError(BrowserErrorCode.SSL_ERROR)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    override fun onSafeBrowsingHit(
        view: WebView,
        request: WebResourceRequest,
        threatType: Int,
        callback: SafeBrowsingResponse,
    ) {
        callback.backToSafety(true)
        if (isCurrentWebView(view)) {
            logger.recordBrowserEvent(DiagnosticEventCode.SAFE_BROWSING_BLOCKED)
            if (request.isForMainFrame) callbacks.onBrowserError(BrowserErrorCode.SAFE_BROWSING)
        }
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        if (!request.isForMainFrame || !isCurrentWebView(view)) return

        val pending = authState.pendingInPlaceClientAuth.get()
        if (pending != null && isRetryablePreTlsTimeout(pending, request, error) &&
            authState.pendingInPlaceClientAuth.compareAndSet(pending, null)
        ) {
            val handled = runCatching {
                onPreconfirmedClientAuthNetworkTimeout(
                    pending.authorized,
                    checkNotNull(pending.preconfirmedFingerprint),
                )
            }.getOrDefault(false)
            if (handled) {
                logger.recordPortalCallback(
                    stage = "client-auth-pre-tls-timeout-retry",
                    host = pending.authorized.target.host,
                )
                return
            }
        } else if (pending != null &&
            request.url.toString() == pending.authorized.target.toASCIIString()
        ) {
            // A failed main-frame target must never retain a usable client-cert grant.
            authState.pendingInPlaceClientAuth.compareAndSet(pending, null)
        }

        logger.recordBrowserEvent(DiagnosticEventCode.NETWORK_ERROR)
        callbacks.onBrowserError(BrowserErrorCode.NETWORK_ERROR)
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        if (request.isForMainFrame && errorResponse.statusCode >= HTTP_ERROR_START &&
            isCurrentWebView(view)
        ) {
            callbacks.onBrowserError(BrowserErrorCode.HTTP_ERROR)
        }
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
        if (isCurrentWebView(view)) callbacks.onRenderProcessGone(view)
        return true
    }

    private fun recordVeaAuthReturnDiagnostic(rawUrl: String) {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return
        if (!uri.scheme.equals("https", ignoreCase = true)) return
        val host = uri.host?.lowercase() ?: return
        val names = uri.rawQuery
            ?.split('&')
            ?.mapNotNull { part -> part.substringBefore('=').takeIf(String::isNotEmpty) }
            ?.toSet()
            .orEmpty()
        val stage = when {
            host == "api-veaja.cloud.juntadeandalucia.es" &&
                uri.rawPath == "/auth/returnLogin" && names == setOf("resCode") ->
                "vea-auth-return-rescode"

            host == "api-veaja.cloud.juntadeandalucia.es" &&
                uri.rawPath == "/auth/returnLogin" && names.isNotEmpty() ->
                "vea-auth-return-shape-" + names.sorted().joinToString("-")

            host == "veaja.cloud.juntadeandalucia.es" &&
                uri.rawPath == "/authFacade" && names == setOf("token", "redirectUrl") ->
                "vea-auth-success"

            host == "veaja.cloud.juntadeandalucia.es" &&
                uri.rawPath == "/authFacade" && names == setOf("error", "redirectUrl") ->
                "vea-auth-error"

            else -> null
        } ?: return
        logger.recordPortalCallback(stage = stage, host = host)
    }

    private fun isCurrentWebView(view: WebView): Boolean = try {
        isActiveWebView(view)
    } catch (_: Exception) {
        false
    }

    private fun isRetryablePreTlsTimeout(
        pending: PendingInPlaceClientAuth,
        request: WebResourceRequest,
        error: WebResourceError,
    ): Boolean {
        val timedOut = error.errorCode == ERROR_TIMEOUT ||
            error.description.toString() == CHROMIUM_CONNECTION_TIMED_OUT
        val ownsNavigation = pending.navigationEpoch == currentNavigationEpoch() &&
            pending.authorized.profileId == activeProfileId()
        val matchesTarget = request.url.toString() == pending.authorized.target.toASCIIString()
        val confirmedTarget = matchesTarget && pending.preconfirmedFingerprint != null
        return timedOut && ownsNavigation && confirmedTarget
    }



    // Names the first reason an in-place grant cannot answer this challenge; null when it can.
    private fun inPlaceFallbackStage(pending: PendingInPlaceClientAuth?, request: ClientCertRequest): String? {
        if (pending == null) return "client-auth-fallback-no-pending"
        val authorized = pending.authorized
        val nowNanos = MonotonicSecurityTime.nowNanos()
        return when {
            pending.navigationEpoch != currentNavigationEpoch() -> "client-auth-fallback-epoch"
            authorized.profileId != activeProfileId() -> "client-auth-fallback-profile"
            authorized.isExpiredOrInvalid(nowNanos) -> {
                val elapsedSeconds = (nowNanos - authorized.observedAtMonotonicNanos) / NANOS_PER_SECOND
                val bucket = EXPIRED_FALLBACK_BUCKETS.firstOrNull { elapsedSeconds < it.first }?.second ?: "gt60s"
                "client-auth-fallback-expired-$bucket"
            }
            !request.host.equals(authorized.target.host, ignoreCase = true) -> "client-auth-fallback-host"
            request.port != authorized.policy.requestPort -> "client-auth-fallback-port"
            else -> null
        }
    }



    private companion object {
        const val HTTP_ERROR_START = 400
        const val NANOS_PER_SECOND = 1_000_000_000L
        val EXPIRED_FALLBACK_BUCKETS = listOf(15L to "lt15s", 30L to "15-30s", 60L to "30-60s")
        const val CHROMIUM_CONNECTION_TIMED_OUT = "net::ERR_CONNECTION_TIMED_OUT"
        const val BLANK_DOCUMENT_RESULT = "blank"
        val BLANK_DOCUMENT_PROBE = """
            (() => {
              const body = document.body;
              if (!body) return 'blank';
              const text = (body.innerText || '').trim();
              if (text.length > 0) return 'content';
              const visible = Array.from(body.querySelectorAll('*')).some((element) => {
                const rect = element.getBoundingClientRect();
                const style = getComputedStyle(element);
                return rect.width > 0 && rect.height > 0 &&
                  style.display !== 'none' && style.visibility !== 'hidden';
              });
              return visible ? 'content' : 'blank';
            })()
        """.trimIndent()
        const val BLANK_DOCUMENT_SETTLE_MILLIS = 3_000L
        const val UNKNOWN_METHOD = "UNKNOWN"
        const val GET_METHOD = "GET"
        val CONFIRMED_IN_PLACE_TRANSITIONS = setOf(
            ClientAuthTransitionMode.IN_PLACE_FROM_SOURCE,
            ClientAuthTransitionMode.REDIRECT_AFTER_SOURCE,
        )
    }
}

private class ClientAuthObservationState {
    val observedTopLevelUrl = AtomicReference<String?>(null)
    val lastMainFrameRequest = AtomicReference<MainFrameRequest?>(null)
    val clientAuthGeneration = AtomicLong()
    val clientAuthPublicationLock = Any()
    val pendingInPlaceClientAuth = AtomicReference<PendingInPlaceClientAuth?>(null)
    val preconfirmedInPlaceSource = AtomicReference<PreconfirmedInPlaceClientAuth?>(null)

    fun preconfirmedSourceStart(url: String, epochBeforeStart: Long): PreconfirmedInPlaceClientAuth? {
        return preconfirmedInPlaceSource.get()?.let { preconfirmed ->
            if (preconfirmed.navigationEpoch == epochBeforeStart &&
                url == preconfirmed.authorized.source.toASCIIString()
            ) {
                preconfirmed
            } else {
                preconfirmedInPlaceSource.compareAndSet(preconfirmed, null)
                null
            }
        }
    }
}

private class MainFrameAuthObserver(
    private val state: ClientAuthObservationState,
    private val clientAuthAuthorizer: ClientAuthNavigationAuthorizer?,
    private val activeProfileId: () -> ProfileId?,
    private val currentNavigationEpoch: () -> Long,
    private val logger: SanitizedLogger,
) {
    fun observeMainFrameRequest(
        request: WebResourceRequest,
        requestEpoch: Long,
        generation: Long,
        recordVeaAuthReturnDiagnostic: (String) -> Unit,
    ) {
        val previousGrant = state.pendingInPlaceClientAuth.get()
        val profile = activeProfileId()
        val source = state.observedTopLevelUrl.get()
        val targetUrl = request.url.toString()
        synchronized(state.clientAuthPublicationLock) {
            if (!isCurrentRequest(requestEpoch, generation)) return
            observePreconfirmedSource(request, requestEpoch, targetUrl)
            // A POST replaces the last GET; its redirect must not borrow a GET.
            val nextRequest = MainFrameRequest(targetUrl, requestEpoch)
                .takeIf { request.method.equals(MAIN_FRAME_GET_METHOD, ignoreCase = true) }
            state.lastMainFrameRequest.set(nextRequest)
        }
        recordVeaAuthReturnDiagnostic(targetUrl)
        logger.recordNavigationEvent(
            code = DiagnosticEventCode.NETWORK_REQUEST,
            rawUrl = targetUrl,
            isMainFrame = true,
            method = request.method,
        )
        val authorizer = clientAuthAuthorizer ?: return
        val authorized = synchronized(authorizer) {
            if (isCurrentRequest(requestEpoch, generation)) {
                authorizer.observeTopLevelResourceRequest(
                    activeProfileId = profile,
                    currentUrl = source,
                    targetUrl = targetUrl,
                    method = request.method,
                    currentEpoch = requestEpoch,
                    isMainFrameRequest = true,
                )
            } else null
        }
        if (authorized != null) publishInPlaceGrant(authorized, requestEpoch, generation, previousGrant)
    }

    private fun isCurrentRequest(epoch: Long, generation: Long): Boolean =
        currentNavigationEpoch() == epoch && state.clientAuthGeneration.get() == generation

    private fun observePreconfirmedSource(request: WebResourceRequest, epoch: Long, targetUrl: String) {
        val preconfirmed = state.preconfirmedInPlaceSource.get()
        if (preconfirmed != null && preconfirmed.navigationEpoch == epoch &&
            request.method.equals(MAIN_FRAME_GET_METHOD, ignoreCase = true)
        ) {
            if (strictClientAuthHttpsUri(targetUrl) == preconfirmed.authorized.source) {
                state.preconfirmedInPlaceSource.compareAndSet(preconfirmed, preconfirmed.copy(sourceObserved = true))
            }
        }
    }

    private fun publishInPlaceGrant(
        authorized: AuthorizedClientAuthTarget,
        requestEpoch: Long,
        generation: Long,
        previousGrant: PendingInPlaceClientAuth?,
    ) {
        val hasCurrentOrNewerGrant = previousGrant != null && previousGrant.navigationEpoch >= requestEpoch
        if (!isCurrentRequest(requestEpoch, generation) || hasCurrentOrNewerGrant) return
        val published = PendingInPlaceClientAuth(authorized, requestEpoch)
        synchronized(state.clientAuthPublicationLock) {
            val installed = isCurrentRequest(requestEpoch, generation) &&
                state.pendingInPlaceClientAuth.compareAndSet(previousGrant, published)
            if (installed && !isCurrentRequest(requestEpoch, generation)) {
                state.pendingInPlaceClientAuth.compareAndSet(published, null)
            }
        }
    }

    private companion object {
        const val MAIN_FRAME_GET_METHOD = "GET"
    }
}

private data class MainFrameRequest(val url: String, val navigationEpoch: Long)

private data class PreconfirmedInPlaceClientAuth(
    val authorized: AuthorizedClientAuthTarget,
    val navigationEpoch: Long,
    val sourceObserved: Boolean,
    val expectedCertificateFingerprint: String,
)

private data class PendingInPlaceClientAuth(
    val authorized: AuthorizedClientAuthTarget,
    val navigationEpoch: Long,
    val preconfirmedFingerprint: String? = null,
)
