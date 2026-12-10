package dev.junta.firmamobile.browser

import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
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

interface BrowserNavigationCallbacks : BrowserLoadFeedbackCallbacks {
    fun openExternal(uri: Uri)

    fun openOfficialAutoFirma(uri: Uri)

    fun onAfirmaRequest(request: AfirmaRequest)

    fun onNavigationBlocked(reason: NavigationBlockReason)

    fun onRenderProcessGone(view: WebView) {
        onBrowserError(BrowserErrorCode.RENDER_PROCESS_GONE)
    }

    fun onTopLevelNavigationStarted(url: String) = Unit

    fun onTopLevelUrlChanged(url: String) = Unit

    fun onTopLevelPageFinished(url: String) = Unit

    fun onTopLevelPageCommitted(view: WebView, url: String) = Unit
}

/** Presentation-only lifecycle; never grants navigation or credential authority. */
interface BrowserLoadFeedbackCallbacks {
    fun onBrowserError(error: BrowserErrorCode)

    fun onBrowserError(error: BrowserErrorCode, retryGetUrl: String?) = onBrowserError(error)

    fun onBrowserError(
        error: BrowserErrorCode,
        retryGetUrl: String?,
        statusCode: Int?,
        requestMethod: String?,
        timedOut: Boolean = false,
    ) = onBrowserError(error, retryGetUrl)

    fun onTopLevelLoadAdmitted(retryUrl: String?, redirect: Boolean = false) = Unit

    fun onTopLevelLoadStarted() = Unit

    fun onTopLevelLoadStarted(retryGetUrl: String?) = onTopLevelLoadStarted()

    fun onTopLevelLoadFailed(error: BrowserErrorCode) = Unit

    fun onTopLevelLoadSettled() = Unit
}

// Existing WebView callback injection seam; the epoch-aware callbacks do not add parameters.
@Suppress("LargeClass")
class JuntaWebViewClient @Suppress("LongParameterList") constructor(
    private val callbacks: BrowserNavigationCallbacks,
    private val logger: SanitizedLogger,
    private val navigationPolicy: JuntaNavigationPolicy,
    private val currentPageUrl: (WebView) -> String? = { webView -> webView.url },
    private val isActiveWebView: (WebView) -> Boolean = { true },
    private val clientAuthAuthorizer: ClientAuthNavigationAuthorizer? = null,
    private val activeProfileId: () -> ProfileId? = { null },
    private val currentNavigationEpoch: () -> Long = { 0L },
    private val onClientAuthTarget: (AuthorizedClientAuthTarget, Long) -> Unit = { _, _ -> },
    private val onPreconfirmedClientAuthNetworkTimeout: (AuthorizedClientAuthTarget, Long, String) -> Boolean =
        { _, _, _ -> false },
    private val onInPlaceClientAuthChallenge: (AuthorizedClientAuthTarget, ClientCertRequest, Long, String?) -> Unit =
        { _, request, _, _ -> request.ignore() },
    private val resolveConfirmedClientAuthContinuationUrl:
        (String) -> Pair<AuthorizedClientAuthTarget, String>? = { null },
    private val isConfirmedClientAuthReturnUrl: (String) -> Boolean = { false },
    private val onInteractiveClientAuthChallenge: (WebView, ClientCertRequest) -> Unit = { _, request -> request.ignore() },
    private val onInteractiveClientAuthSslError: (WebView, String?) -> Unit = { _, _ -> },
    private val onNativeAfirmaInvocation: (WebView, String, String) -> Boolean = { _, _, _ -> false },
    private val onExternalAppRequest: (WebView, ExternalAppLink) -> Boolean = { _, _ -> false },
) : WebViewClient() {
    internal var requireUnifiedNativeAdmission = false
    private val observedTopLevelUrl = AtomicReference<String?>(null)
    private val navigationAttempts = NavigationAttemptTracker()
    private val lastMainFrameRequest = AtomicReference<MainFrameRequest?>(null)
    private val pendingInPlaceClientAuth = AtomicReference<PendingInPlaceClientAuth?>(null)
    private val preconfirmedInPlaceSource = AtomicReference<PreconfirmedInPlaceSource?>(null)
    private val authObservation = ClientAuthObservationGuard(currentNavigationEpoch)
    private val grantDispatch = ClientAuthObservationGuard.Dispatch<PendingInPlaceClientAuth>(authObservation)
    private val grantLifecycle = ClientAuthGrantLifecycle(
        authObservation, pendingInPlaceClientAuth, grantDispatch, lastMainFrameRequest,
    )
    private val navigationAdmission = TopLevelNavigationAdmission(
        callbacks, authObservation, navigationAttempts, lastMainFrameRequest, observedTopLevelUrl,
    )
    private val navigationDispatcher = JuntaNavigationDispatcher(
        callbacks,
        logger,
        navigationPolicy,
        admitExplicitNavigation = { view, url ->
            navigationAdmission.admitExplicit(url, retryAsGet = true) { isCurrentWebView(view) }
        },
    )
    private val failureRecorder = MainFrameFailureRecorder(
        currentNavigationEpoch, authObservation, navigationAttempts, grantDispatch, pendingInPlaceClientAuth,
    )

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        val (entry, initial) = authObservation.capture(grantLifecycle::select)
        val active = isCurrentWebView(view)
        val mainFrame = request.isForMainFrame
        val (observation, selected) = authObservation.begin(entry, active && mainFrame, grantLifecycle::select)
        if (!active) return true
        val targetUrl = request.url.toString()
        val method = request.method
        if (mainFrame) revokeSelectedGet(view, targetUrl, method, selected ?: initial)
        if (observation != null) grantLifecycle.retireForNavigation(view, targetUrl, method, observation)
        return if (mainFrame && !authObservation.admission.isCurrent(entry)) {
            true
        } else if (!mainFrame && NativeAfirmaNavigation.extract(targetUrl) != null) {
            // WebResourceRequest does not identify the initiating frame's origin.
            // A trusted top-level page cannot authorize an embedded frame's request.
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NAVIGATION_BLOCKED,
                rawUrl = targetUrl,
                reason = NavigationBlockReason.UNSUPPORTED_AFIRMA_FRAME.name,
                isMainFrame = false,
                method = method,
            )
            callbacks.onNavigationBlocked(NavigationBlockReason.UNSUPPORTED_AFIRMA_FRAME)
            true
        } else handleNavigation(
            view,
            NavigationRequest(
                targetUrl, mainFrame, method,
                request.hasGesture() && !request.isRedirect, request.isRedirect, observation,
            ),
            entry.takeIf { mainFrame },
        )
    }

    @Deprecated("Legacy callback retained for old WebView implementations")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
        handleNavigation(view, NavigationRequest(url, false, UNKNOWN_METHOD, false, false, null))

    private fun handleNavigation(
        view: WebView,
        request: NavigationRequest,
        admission: ClientAuthObservationGuard.Entry? = null,
    ): Boolean {
        val observation = request.observation
        if (!isCurrentWebView(view) || (admission != null && !authObservation.admission.isCurrent(admission))) {
            return true
        }
        val redirectFromDisplayedDocument =
            navigationAdmission.redirectFromDisplayedDocument(request, currentNavigationEpoch())
        val nativeDecision = handleNativeNavigation(view, request)
        val currentUrl = if (nativeDecision == null) currentPageUrl(view) else null
        val authDecision = nativeDecision ?: observation?.takeIf(authObservation::isCurrent)?.let {
            handleClientAuthNavigation(view, request, currentUrl)
        }
        val handled = authDecision ?: navigationDispatcher.dispatch(
            view, request, currentUrl, requireUnifiedNativeAdmission,
        )
        val finallyHandled = handled || cookieNavigationBlocked(view, request, isCurrentWebView(view))
        navigationAdmission.complete(
            request, admission, finallyHandled, authDecision == null, redirectFromDisplayedDocument,
        )
        return finallyHandled
    }

    private fun revokeSelectedGet(view: WebView, targetUrl: String, method: String, selected: MethodRevocation) {
        if (!method.equals(GET_METHOD, ignoreCase = true) && isCurrentWebView(view)) {
            grantLifecycle.revoke(view, targetUrl, selected)
        }
    }

    private fun handleNativeNavigation(view: WebView, request: NavigationRequest): Boolean? {
        val nativeRoute = requireUnifiedNativeAdmission && NativeAfirmaNavigation.recognizes(request.targetUrl)
        return when {
            nativeRoute && !request.modernGet -> {
                callbacks.onNavigationBlocked(NavigationBlockReason.UNSUPPORTED_AFIRMA_FRAME)
                true
            }
            request.modernGet -> handleModernGet(view, request, nativeRoute)
            else -> null
        }
    }

    private fun handleModernGet(view: WebView, request: NavigationRequest, nativeRoute: Boolean): Boolean? {
        val nativeUri = NativeAfirmaNavigation.extract(request.targetUrl)
        val page = currentPageUrl(view)
        val handled = nativeUri != null && page != null && onNativeAfirmaInvocation(view, nativeUri, page)
        return when {
            nativeRoute -> {
                if (!handled) callbacks.onNavigationBlocked(NavigationBlockReason.INVALID_AFIRMA_URI)
                true
            }
            handled -> true
            else -> offerExternalApp(view, request, page)
        }
    }

    // Ordinary app links require a current, visible main-frame user click.
    private fun offerExternalApp(view: WebView, request: NavigationRequest, page: String?): Boolean? {
        val visibleOwner = view.isShown && view.hasWindowFocus()
        val link = if (request.hasUserGesture && page != null && visibleOwner) {
            navigationPolicy.externalAppForConsent(request.targetUrl, page)
        } else null
        return if (link != null && onExternalAppRequest(view, link)) true else null
    }

    private fun handleClientAuthNavigation(
        view: WebView,
        request: NavigationRequest,
        currentUrl: String?,
    ): Boolean? {
        val currentProfileId = activeProfileId()
        return handleConfirmedContinuation(view, request)
            ?: handlePostAuth(view, request, currentUrl, currentProfileId)
            ?: handlePreconfirmedAuth(view, request, currentProfileId)
            ?: handleObservedAuth(view, request, currentUrl, currentProfileId)
    }

    private fun handleConfirmedContinuation(view: WebView, request: NavigationRequest): Boolean? {
        val (targetUrl, _, method) = request
        // Confirmed continuations belong to the GET navigation, not just its URL.
        if (!request.modernGet) return null
        recordVeaAuthReturnDiagnostic(logger, targetUrl)
        val continuation = resolveConfirmedClientAuthContinuationUrl(targetUrl)
        return when {
            continuation != null && isLive(continuation.first) ->
                publishAndAllow(view, checkNotNull(request.observation), continuation, targetUrl, method)
            isConfirmedClientAuthReturnUrl(targetUrl) -> {
                logAllowed(targetUrl, method)
                false
            }
            else -> null
        }
    }

    private fun publishAndAllow(
        view: WebView,
        observation: ClientAuthObservationGuard.Snapshot,
        continuation: Pair<AuthorizedClientAuthTarget, String>,
        targetUrl: String,
        method: String,
    ): Boolean {
        val published = authObservation.ifCurrent(observation) {
            grantLifecycle.publish(view, observation, continuation.first, continuation.second)
        } != null
        if (published) logAllowed(targetUrl, method)
        return !published
    }

    private fun handlePostAuth(
        view: WebView,
        request: NavigationRequest,
        currentUrl: String?,
        currentProfileId: ProfileId?,
    ): Boolean? {
        val (targetUrl, isModernMainFrame, method) = request
        val observation = checkNotNull(request.observation)
        if (isModernMainFrame && !method.equals(GET_METHOD, ignoreCase = true)) {
            // The one-shot authorizer consumption and pending publication are
            // one state mutation; a duplicate callback cannot split them.
            val published = authObservation.ifCurrent(observation) {
                clientAuthAuthorizer?.observeTopLevelResourceRequest(
                    activeProfileId = currentProfileId,
                    currentUrl = currentUrl,
                    targetUrl = targetUrl,
                    method = method,
                    currentEpoch = observation.epoch,
                    isMainFrameRequest = true,
                )?.let { grantLifecycle.publish(view, observation, it) }
            }
            if (published != null) {
                logAllowed(targetUrl, method)
                return false
            }
        }
        return null
    }

    private fun handlePreconfirmedAuth(
        view: WebView,
        request: NavigationRequest,
        currentProfileId: ProfileId?,
    ): Boolean? {
        val (targetUrl, _, method) = request
        val observation = checkNotNull(request.observation)
        // A non-GET callback must not consume the armed GET preconfirmation.
        if (request.modernGet) {
            val preconfirmed = preconfirmedInPlaceSource.get()
            val target = strictClientAuthHttpsUri(targetUrl)
            if (preconfirmed != null && target != null &&
                preconfirmed.canConsume(observation.epoch, currentProfileId, target)
            ) {
                // This is the first observed, validated request of the newly confirmed flow.
                val refreshed = preconfirmed.authorized.copy(
                    target = target, originalRequestUri = target,
                ).refreshedAfterUserConfirmation()
                val consumed = consumePreconfirmation(view, observation, preconfirmed, refreshed)
                if (consumed) logAllowed(targetUrl, method)
                return !consumed
            }
        }
        return null
    }

    private fun PreconfirmedInPlaceSource.canConsume(epoch: Long, profileId: ProfileId?, target: URI): Boolean {
        val observedSource = sourceObserved && navigationEpoch == epoch && authorized.profileId == profileId
        val matchesPolicy = authorized.policy.matchesSourceUrl(authorized.source) &&
            authorized.policy.matchesRequestUrl(target)
        return observedSource && matchesPolicy && !authorized.isExpiredOrInvalid()
    }

    private fun consumePreconfirmation(
        view: WebView,
        observation: ClientAuthObservationGuard.Snapshot,
        preconfirmed: PreconfirmedInPlaceSource,
        refreshed: AuthorizedClientAuthTarget,
    ): Boolean = authObservation.ifCurrent(observation) {
        val previous = pendingInPlaceClientAuth.get()
        val consumed = preconfirmedInPlaceSource.compareAndSet(preconfirmed, null) &&
            pendingInPlaceClientAuth.compareAndSet(
                previous, PendingInPlaceClientAuth(
                    view, refreshed, observation.epoch, preconfirmed.expectedCertificateFingerprint, true,
                ),
            )
        if (consumed) grantDispatch.clear()
        consumed
    } == true

    private fun handleObservedAuth(
        view: WebView,
        request: NavigationRequest,
        currentUrl: String?,
        currentProfileId: ProfileId?,
    ): Boolean? {
        val targetUrl = request.targetUrl
        val observation = checkNotNull(request.observation)
        if (request.modernGet && currentProfileId?.value != EuskadiClientAuthPostBridgeAdapter.PROFILE_ID) {
            val reserved = authObservation.ifCurrent(observation) {
                clientAuthAuthorizer?.observeTopLevelNavigation(
                    activeProfileId = currentProfileId,
                    currentUrl = currentUrl,
                    targetUrl = targetUrl,
                    currentEpoch = observation.epoch,
                    isModernMainFrameRequest = request.isModernMainFrame,
                    redirectingRequestUrl = navigationAdmission.redirectingRequestUrl(request, observation.epoch),
                )?.let { grantDispatch.reserve(observation, PendingInPlaceClientAuth(view, it, observation.epoch)) }
            }
            if (reserved != null) {
                // Sanitized marker: separates a missing grant from a grant the confirmation UI then dropped.
                val authorized = reserved.grant.authorized
                logger.recordPortalCallback("client-auth-target-authorized", authorized.target.host.orEmpty())
                val eligible = isLive(authorized) && isCurrentWebView(view)
                return grantLifecycle.deliverObserved(reserved, eligible, onClientAuthTarget)
            }
            clientAuthAuthorizer?.declineReason(currentProfileId, targetUrl)?.let { reason ->
                logger.recordPortalCallback("client-auth-decline-$reason", Uri.parse(targetUrl).host.orEmpty())
            }
        }
        return null
    }

    private fun logAllowed(targetUrl: String, method: String) {
        logger.recordNavigationEvent(
            code = DiagnosticEventCode.NAVIGATION_ALLOWED,
            rawUrl = targetUrl,
            isMainFrame = true,
            method = method,
        )
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (!isCurrentWebView(view)) return
        if (view is TrustedJuntaWebView && !view.thirdPartyCookies.admitTopLevelNavigation(url)) return
        val (start, ownership) = authObservation.beginPageStart { epoch ->
            val attempt = navigationAttempts.onStart(url, epoch, awaitingEpochRebind = true)
            attempt to selectPageStartGrants(view, url, epoch)
        }
        val (attempt, grants) = ownership
        recordVeaAuthReturnDiagnostic(logger, url)
        logger.recordNavigationEvent(
            code = DiagnosticEventCode.PAGE_STARTED,
            rawUrl = url,
            isMainFrame = true,
            method = UNKNOWN_METHOD,
        )
        try {
            callbacks.onTopLevelLoadStarted(attempt.retryGetUrl)
            callbacks.onTopLevelNavigationStarted(url)
            callbacks.onTopLevelUrlChanged(url)
        } finally {
            // Profile changes revoke credential authority but preserve the displayed WebView.
            // Transfer only this still-owned presentation start, never its revoked TLS grants.
            if (isCurrentWebView(view)) {
                synchronized(currentNavigationEpoch) {
                    navigationAttempts.rebindStartedAttemptEpoch(attempt, currentNavigationEpoch())
                }
            }
            val profile = activeProfileId()
            authObservation.finishPageStart(start) { epoch ->
                rebindPageStartGrants(grants, epoch, profile)
                clientAuthAuthorizer?.onTopLevelPageStarted(url, epoch)
            }
        }
    }

    private fun selectPageStartGrants(view: WebView, url: String, epoch: Long): PageStartGrants {
        observedTopLevelUrl.set(url)
        grantDispatch.clear()
        val pending = pendingInPlaceClientAuth.get()
        val targetStart = pending?.takeIf {
            it.owner === view && it.navigationEpoch == epoch && strictClientAuthHttpsUri(url) == it.authorized.target
        }
        if (targetStart == null) pendingInPlaceClientAuth.compareAndSet(pending, null)
        val preconfirmed = preconfirmedInPlaceSource.get()
        val sourceStart = preconfirmed?.takeIf {
            it.navigationEpoch == epoch && strictClientAuthHttpsUri(url) == it.authorized.source
        }
        if (sourceStart == null) preconfirmedInPlaceSource.compareAndSet(preconfirmed, null)
        return PageStartGrants(targetStart, sourceStart)
    }

    private fun rebindPageStartGrants(grants: PageStartGrants, epoch: Long, profile: ProfileId?) {
        val pending = grants.pending
        if (pending != null) {
            val rebound = pending.copy(navigationEpoch = epoch, identity = pending.identity.transferred())
                .takeIf { isLive(pending.authorized, profile) }
            pendingInPlaceClientAuth.compareAndSet(pending, rebound)
        }
        val started = grants.preconfirmed
        val current = preconfirmedInPlaceSource.get()
        val sameSource = current != null && current.armToken === started?.armToken &&
            current.navigationEpoch == started?.navigationEpoch
        if (current != null && sameSource) {
            val rebound = current.copy(navigationEpoch = epoch).takeIf { isLive(current.authorized, profile) }
            preconfirmedInPlaceSource.compareAndSet(current, rebound)
        }
    }

    private data class PageStartGrants(
        val pending: PendingInPlaceClientAuth?,
        val preconfirmed: PreconfirmedInPlaceSource?,
    )

    private fun isLive(authorized: AuthorizedClientAuthTarget, profile: ProfileId? = activeProfileId()): Boolean =
        authorized.profileId == profile && !authorized.isExpiredOrInvalid()

    internal fun clearPendingClientAuth() {
        authObservation.invalidate {
            grantDispatch.clear()
            pendingInPlaceClientAuth.set(null)
            preconfirmedInPlaceSource.set(null)
            lastMainFrameRequest.set(null)
            clientAuthAuthorizer?.invalidate()
        }
    }

    /** A native user navigation owns its known destination even before Chromium emits a start. */
    internal fun admitExplicitNavigation(view: WebView, url: String, retryAsGet: Boolean = true) {
        navigationDispatcher.onExplicitTopLevelNavigation()
        navigationAdmission.admitExplicit(url, retryAsGet) { isCurrentWebView(view) }
    }

    internal fun retireLoadFeedback() = navigationAttempts.retireRetryTargets()

    internal fun hasPendingClientAuth(): Boolean =
        pendingInPlaceClientAuth.get() != null || preconfirmedInPlaceSource.get() != null

    internal fun armConfirmedInPlaceClientAuth(
        authorized: AuthorizedClientAuthTarget,
        navigationEpoch: Long,
        expectedCertificateFingerprint: String,
    ): Boolean {
        val observation = authObservation.begin()
        val eligiblePolicy = authorized.policy.transitionMode in CONFIRMED_IN_PLACE_TRANSITIONS &&
            authorized.policy.requestMethod == HttpMethod.GET
        val liveSource = isLive(authorized) && authorized.policy.matchesSourceUrl(authorized.source)
        val eligibleSource = eligiblePolicy && liveSource
        if (!eligibleSource || observation == null || navigationEpoch != observation.epoch) return false
        return authObservation.ifCurrent(observation) {
            grantDispatch.clear()
            pendingInPlaceClientAuth.set(null)
            lastMainFrameRequest.set(null)
            clientAuthAuthorizer?.invalidate()
            preconfirmedInPlaceSource.set(
                PreconfirmedInPlaceSource(authorized, navigationEpoch, false, expectedCertificateFingerprint),
            )
            true
        } == true
    }

    override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
        val claimed = grantLifecycle.claim(view) { isCurrentWebView(view) }
        if (claimed == null) request.ignore() else deliverClientCertChallenge(view, request, claimed)
    }

    // Chromium and certificate/UI callbacks run outside the epoch monitor.
    private fun deliverClientCertChallenge(view: WebView, request: ClientCertRequest, claimed: ClaimedChallenge) {
        val pending = claimed.reserved?.grant
        val fallbackStage = claimed.fallbackStage
            ?: inPlaceFallbackStage(pending, request, currentNavigationEpoch(), activeProfileId())
        val ownerMatches = isCurrentWebView(view) && (pending == null || pending.owner === view)
        if (!grantLifecycle.take(claimed, ownerMatches)) {
            request.ignore()
        } else if (fallbackStage != null) {
            logger.recordPortalCallback(stage = fallbackStage, host = request.host)
            onInteractiveClientAuthChallenge(view, request)
        } else {
            val grant = checkNotNull(pending)
            onInPlaceClientAuthChallenge(grant.authorized, request, claimed.entry.epoch, grant.confirmedFingerprint)
        }
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        if (isCurrentWebView(view) && view.url == url) {
            navigationDispatcher.onTopLevelNavigationCompleted()
            navigationAdmission.commit(view, url)
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!isCurrentWebView(view)) return
        val displayedUrl = runCatching { view.url }.getOrNull()
        val attempt = navigationAttempts.snapshotForFinish(url, currentNavigationEpoch(), displayedUrl)
            ?.takeIf { it.navigationEpoch == currentNavigationEpoch() } ?: return
        observedTopLevelUrl.set(url)
        logger.recordNavigationEvent(DiagnosticEventCode.PAGE_FINISHED, url, null, true, UNKNOWN_METHOD)
        callbacks.onTopLevelUrlChanged(url)
        if (!attempt.failed) {
            navigationDispatcher.onTopLevelNavigationCompleted()
            callbacks.onTopLevelLoadSettled()
        }
        callbacks.onTopLevelPageFinished(url)
        OfvirtualPageCompatibility.apply(view, url)
        navigationAttempts.cancelPendingBlankProbe()
        val eligibleForProbe = !attempt.failed && !attempt.blankReported
        if (eligibleForProbe && (displayedUrl == null || displayedUrl == url)) {
            val exp = NavigationAttemptTracker.BlankProbeExpectation(attempt.attemptId, attempt.navigationEpoch, url)
            navigationAttempts.scheduleBlankProbe(
                view, exp,
                isStillCurrent = { expected ->
                    val shown = runCatching { view.url }.getOrNull()
                    isCurrentWebView(view) && navigationAttempts.isCurrentForBlankProbe(
                        expected, currentNavigationEpoch(), observedTopLevelUrl.get(), shown,
                    )
                },
                onBlankConfirmed = {
                    logger.recordBrowserEvent(DiagnosticEventCode.BLANK_DOCUMENT)
                    callbacks.onBrowserError(BrowserErrorCode.BLANK_DOCUMENT)
                },
            )
        }
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val (entry, initial) = authObservation.capture(grantLifecycle::select)
        val eligible = isCurrentWebView(view) && request.isForMainFrame
        val (observation, selected) = authObservation.begin(entry, eligible, grantLifecycle::select)
        if (!eligible) return null
        val targetUrl = request.url.toString()
        val method = request.method
        revokeSelectedGet(view, targetUrl, method, selected ?: initial)
        if (observation != null) {
            recordVeaAuthReturnDiagnostic(logger, targetUrl)
            logger.recordNavigationEvent(
                code = DiagnosticEventCode.NETWORK_REQUEST,
                rawUrl = targetUrl,
                isMainFrame = true,
                method = method,
            )
            navigationAdmission.observeIntercept(entry, observation, targetUrl, method) {
                isCurrentWebView(view) && navigationPolicy.decide(targetUrl, observedTopLevelUrl.get()) ==
                    NavigationDecision.AllowInWebView
            }
            val profile = activeProfileId()
            authObservation.ifCurrent(observation) {
                observeMainFrameRequest(view, observation, targetUrl, method, profile)
            }
        }
        return null
    }

    private fun observeMainFrameRequest(
        view: WebView,
        observation: ClientAuthObservationGuard.Snapshot,
        targetUrl: String,
        method: String,
        profileId: ProfileId?,
    ) {
        val preconfirmed = preconfirmedInPlaceSource.get()
        val isGet = method.equals(GET_METHOD, ignoreCase = true)
        val sourceMatches = isGet && strictClientAuthHttpsUri(targetUrl) == preconfirmed?.authorized?.source
        if (preconfirmed != null && preconfirmed.navigationEpoch == observation.epoch && sourceMatches) {
            preconfirmedInPlaceSource.compareAndSet(preconfirmed, preconfirmed.copy(sourceObserved = true))
        }
        // A POST replaces the GET source rather than lending its authority to a redirect.
        lastMainFrameRequest.set(MainFrameRequest(targetUrl, observation.epoch).takeIf { isGet })
        clientAuthAuthorizer?.observeTopLevelResourceRequest(
            activeProfileId = profileId,
            currentUrl = observedTopLevelUrl.get(),
            targetUrl = targetUrl,
            method = method,
            currentEpoch = observation.epoch,
            isMainFrameRequest = true,
        )?.let { grantLifecycle.publish(view, observation, it) }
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
            val epoch = currentNavigationEpoch()
            val shown = runCatching { view.url }.getOrNull()
            if (failedUrl != null && navigationAttempts.isStaleError(failedUrl, failedUrl, epoch)) return
            onInteractiveClientAuthSslError(view, failedUrl)
            // Only the observed main document owns the visible page error. A TLS
            // failure in an iframe, image or another resource must not replace it.
            val ownsFailedTarget = failedUrl != null &&
                navigationAttempts.isKnownTlsFailure(failedUrl, observedTopLevelUrl.get(), epoch)
            if (ownsFailedTarget) {
                navigationAttempts.recordFailure(checkNotNull(failedUrl), epoch, shown)?.let { failure ->
                    callbacks.onBrowserError(BrowserErrorCode.SSL_ERROR, failure.retryGetUrl)
                }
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
            if (request.isForMainFrame) {
                failureRecorder.reportNonRetryable(view, request, BrowserErrorCode.SAFE_BROWSING, callbacks)
            }
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        val failedUrl = request.url.toString()
        val shown = runCatching { view.url }.getOrNull()
        if (!request.isForMainFrame || !isCurrentWebView(view)) return
        // Capture and check ownership before mutating either observation or dispatch authority.
        val (observation, failure) = failureRecorder.begin(view, failedUrl, shown) ?: return
        val pending = pendingInPlaceClientAuth.get()
        if (!handlePreTlsTimeoutRetry(view, request, error, observation, pending)) {
            failureRecorder.retirePending(observation, failedUrl, pending)
            logger.recordBrowserEvent(DiagnosticEventCode.NETWORK_ERROR)
            callbacks.reportNetworkFailure(failure, request, error)
        }
    }

    private fun handlePreTlsTimeoutRetry(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
        observation: ClientAuthObservationGuard.Snapshot,
        pending: PendingInPlaceClientAuth?,
    ): Boolean {
        val retryable = pending != null &&
            isRetryablePreTlsTimeout(request, error, pending, currentNavigationEpoch, activeProfileId)
        val claimed = retryable &&
            authObservation.ifCurrent(observation) { pendingInPlaceClientAuth.compareAndSet(pending, null) } == true
        val handled = claimed && isCurrentWebView(view) && authObservation.isCurrent(observation) && runCatching {
            onPreconfirmedClientAuthNetworkTimeout(
                checkNotNull(pending).authorized, observation.epoch, checkNotNull(pending.confirmedFingerprint),
            )
        }.getOrDefault(false)
        if (handled) {
            val host = checkNotNull(pending).authorized.target.host
            logger.recordPortalCallback("client-auth-pre-tls-timeout-retry", host)
        }
        return handled
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        val mainFrameHttpError = request.isForMainFrame && errorResponse.statusCode >= HTTP_ERROR_START
        if (mainFrameHttpError && isCurrentWebView(view)) {
            failureRecorder.reportNonRetryable(
                view, request, BrowserErrorCode.HTTP_ERROR, callbacks, errorResponse.statusCode,
            )
        }
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
        (view as? CookieNetworkWebView)?.markRendererGone()
        if (isCurrentWebView(view)) callbacks.onRenderProcessGone(view)
        return true
    }

    private fun isCurrentWebView(view: WebView): Boolean = try {
        isActiveWebView(view)
    } catch (_: Exception) {
        false
    }

    private companion object {
        const val HTTP_ERROR_START = 400
        const val UNKNOWN_METHOD = "UNKNOWN"
        const val GET_METHOD = "GET"
        val CONFIRMED_IN_PLACE_TRANSITIONS = setOf(
            ClientAuthTransitionMode.IN_PLACE_FROM_SOURCE,
            ClientAuthTransitionMode.REDIRECT_AFTER_SOURCE,
        )
    }
}

private data class MainFrameRequest(val url: String, val navigationEpoch: Long)

private data class MethodRevocation(
    val grants: List<PendingInPlaceClientAuth>,
    val redirect: MainFrameRequest?,
)

private class ClaimedChallenge(
    val entry: ClientAuthObservationGuard.Entry,
    val reserved: ReservedGrant?,
    val fallbackStage: String? = null,
)

private class ClientAuthGrantLifecycle(
    private val guard: ClientAuthObservationGuard,
    private val pending: AtomicReference<PendingInPlaceClientAuth?>,
    private val dispatch: ClientAuthObservationGuard.Dispatch<PendingInPlaceClientAuth>,
    private val redirect: AtomicReference<MainFrameRequest?>,
) {
    fun deliverObserved(
        reserved: ReservedGrant,
        eligible: Boolean,
        onTarget: (AuthorizedClientAuthTarget, Long) -> Unit,
    ): Boolean {
        val owner = reserved.grant.owner as? TrustedJuntaWebView
        if (eligible && owner?.thirdPartyCookies?.sessionEnabled == true) {
            // Retire the exact dispatch reservation and publish its same identity atomically.
            var transferred = false
            guard.revokeSelected {
                dispatch.take(reserved)?.let {
                    pending.set(it)
                    transferred = true
                }
            }
            return !transferred
        }
        if (dispatch.take(reserved) != null && eligible) {
            onTarget(reserved.grant.authorized, reserved.epoch)
        }
        return true
    }

    // Called only inside ifCurrent, including the authorizer's consume transaction.
    fun publish(
        view: WebView,
        observation: ClientAuthObservationGuard.Snapshot,
        authorized: AuthorizedClientAuthTarget,
        fingerprint: String? = null,
    ) {
        // An identical continuation can be reported again while the TLS callback
        // is claiming it. Preserve its identity instead of publishing a replay.
        val existing = dispatch.selected() ?: pending.get()
        if (existing?.matchesPublication(view, authorized, observation.epoch) != true ||
            (fingerprint != null && existing?.confirmedFingerprint != fingerprint)) {
            dispatch.clear()
            pending.set(PendingInPlaceClientAuth(view, authorized, observation.epoch, fingerprint))
        }
    }

    // Owner probes are external. Validate them before each monitor entry;
    // owner retirement invalidates admission under the shared epoch monitor.
    fun claim(view: WebView, isActive: () -> Boolean): ClaimedChallenge? {
        val (entry, selected) = guard.capture(pending::get)
        val claim = guard.admission.beginClaim(entry, isActive()) ?: return null
        return if (isActive()) reserveClaim(view, claim, selected) else null
    }

    // Claim exactly the selected pending identity; replacement or revocation is
    // not a benign revision. Selection, consumption and reservation are atomic.
    private fun reserveClaim(
        view: WebView,
        entry: ClientAuthObservationGuard.Entry,
        selected: PendingInPlaceClientAuth?,
    ): ClaimedChallenge? = guard.admission.ifCurrent(entry) {
        when {
            pending.get() !== selected -> null
            selected == null -> ClaimedChallenge(entry, null)
            selected.owner !== view -> null
            selected.navigationEpoch != entry.epoch -> {
                // A stale grant cannot be reserved. Retire it without blocking
                // independent consent for a fresh challenge in the current epoch.
                pending.set(null)
                ClaimedChallenge(entry, null, "client-auth-fallback-epoch")
            }
            else -> {
                pending.set(null)
                dispatch.reserveClaim(entry, selected)?.let { ClaimedChallenge(entry, it) }
            }
        }
    }

    fun take(claimed: ClaimedChallenge, ownerMatches: Boolean): Boolean {
        val reserved = claimed.reserved
        return if (reserved == null) {
            ownerMatches && guard.admission.isCurrent(claimed.entry)
        } else {
            dispatch.take(reserved) != null && ownerMatches
        }
    }

    // Selection follows the same GET identity from publication into claim.
    fun select() = MethodRevocation(
        listOfNotNull(pending.get(), dispatch.selected())
            .filter { it.authorized.policy.requestMethod == HttpMethod.GET },
        redirect.get(),
    )

    // A non-GET callback may outlive its publication snapshot; it can only
    // revoke the selected grant or its immediate page-start successor.
    fun revoke(view: WebView, targetUrl: String, selected: MethodRevocation) {
        val target = strictClientAuthHttpsUri(targetUrl)
        guard.revokeSelected {
            redirect.compareAndSet(selected.redirect, null)
            val live = pending.get()
            if (live != null && selected.grants.any { live.matchesRevocation(it, view, target) }) {
                pending.compareAndSet(live, null)
            }
            dispatch.cancelIf { reserved -> selected.grants.any { reserved.matchesRevocation(it, view, target) } }
        }
    }

    // Unlike ordinary intercepts, a distinct explicit main-frame navigation
    // supersedes the reserved action. An exact duplicate retains its authority.
    fun retireForNavigation(
        view: WebView,
        targetUrl: String,
        method: String,
        observation: ClientAuthObservationGuard.Snapshot,
    ) {
        val target = strictClientAuthHttpsUri(targetUrl)
        guard.ifCurrent(observation) {
            dispatch.cancelIf {
                it.owner !== view || it.authorized.target != target ||
                    !method.equals(it.authorized.policy.requestMethod.name, ignoreCase = true)
            }
        }
    }
}

private data class PreconfirmedInPlaceSource(
    val authorized: AuthorizedClientAuthTarget,
    val navigationEpoch: Long,
    val sourceObserved: Boolean,
    val expectedCertificateFingerprint: String,
    val armToken: Any = Any(),
)

private typealias ReservedGrant = ClientAuthObservationGuard.Dispatch.Reservation<PendingInPlaceClientAuth>

private data class PendingInPlaceClientAuth(
    val owner: WebView,
    val authorized: AuthorizedClientAuthTarget,
    val navigationEpoch: Long,
    val confirmedFingerprint: String? = null,
    val wasPreconfirmedByUser: Boolean = false,
    val identity: ClientAuthGrantIdentity = ClientAuthGrantIdentity(),
) {
    fun matchesPublication(view: WebView, target: AuthorizedClientAuthTarget, epoch: Long): Boolean =
        owner === view && authorized == target && navigationEpoch == epoch

    fun matchesRevocation(selected: PendingInPlaceClientAuth, view: WebView, target: URI?): Boolean =
        owner === view && identity.matches(selected.identity) && authorized.target == target
}

private const val NANOS_PER_SECOND = 1_000_000_000L
private const val FALLBACK_SHORT_SECONDS = 15L
private const val FALLBACK_MEDIUM_SECONDS = 30L
private const val FALLBACK_LONG_SECONDS = 60L
private val EXPIRED_FALLBACK_BUCKETS = listOf(
    FALLBACK_SHORT_SECONDS to "lt15s",
    FALLBACK_MEDIUM_SECONDS to "15-30s",
    FALLBACK_LONG_SECONDS to "30-60s",
)

// Names the first reason an in-place grant cannot answer this challenge; null when it can.
private fun inPlaceFallbackStage(
    pending: PendingInPlaceClientAuth?,
    request: ClientCertRequest,
    epoch: Long,
    profile: ProfileId?,
): String? {
    if (pending == null) return "client-auth-fallback-no-pending"
    val authorized = pending.authorized
    val nowNanos = MonotonicSecurityTime.nowNanos()
    return when {
        pending.navigationEpoch != epoch -> "client-auth-fallback-epoch"
        authorized.profileId != profile -> "client-auth-fallback-profile"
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


private fun recordVeaAuthReturnDiagnostic(logger: SanitizedLogger, rawUrl: String) {
    val uri = strictClientAuthHttpsUri(rawUrl) ?: return
    val host = uri.host?.lowercase() ?: return
    val names = uri.rawQuery?.split('&')
        ?.mapNotNull { part -> part.substringBefore('=').takeIf(String::isNotEmpty) }
        ?.toSet().orEmpty()
    veaAuthStage(host, uri.rawPath, names)?.let { logger.recordPortalCallback(stage = it, host = host) }
}

private fun veaAuthStage(host: String, path: String?, names: Set<String>): String? = when {
    host == "api-veaja.cloud.juntadeandalucia.es" && path == "/auth/returnLogin" -> when {
        names == setOf("resCode") -> "vea-auth-return-rescode"
        names.isNotEmpty() -> "vea-auth-return-shape-" + names.sorted().joinToString("-")
        else -> null
    }
    host == "veaja.cloud.juntadeandalucia.es" && path == "/authFacade" -> when (names) {
        setOf("token", "redirectUrl") -> "vea-auth-success"
        setOf("error", "redirectUrl") -> "vea-auth-error"
        else -> null
    }
    else -> null
}

/** Optional lifecycle observer for admitted user navigation or an independently observed redirect hop. */
internal interface ExplicitTopLevelNavigationCallbacks {
    fun onExplicitTopLevelNavigation()
    fun onAdmittedRedirectFromDisplayedDocument(url: String) = Unit
}

/** Capture redirect evidence before dispatch changes the last admitted GET. */
private class TopLevelNavigationAdmission(
    private val callbacks: BrowserNavigationCallbacks,
    private val guard: ClientAuthObservationGuard,
    private val attempts: NavigationAttemptTracker,
    private val lastRequest: AtomicReference<MainFrameRequest?>,
    private val observedUrl: AtomicReference<String?>,
) {
    fun admitExplicit(url: String, retryAsGet: Boolean, isCurrentView: () -> Boolean) {
        val entry = guard.capture()
        guard.admission.ifCurrent(entry) {
            if (isCurrentView()) {
                val retryGetUrl = url.takeIf { retryAsGet }
                attempts.onProvisionalNavigation(url, entry.epoch, retryGetUrl = retryGetUrl)
                callbacks.onTopLevelLoadAdmitted(retryGetUrl)
            }
        }
    }

    fun redirectingRequestUrl(request: NavigationRequest, epoch: Long): String? =
        lastRequest.get()?.takeIf {
            request.isModernMainFrame && request.isRedirect && it.navigationEpoch == epoch
        }?.url

    fun redirectFromDisplayedDocument(request: NavigationRequest, epoch: Long): Boolean {
        val source = redirectingRequestUrl(request, epoch)
        return source != null && source == observedUrl.get()
    }

    fun complete(
        request: NavigationRequest,
        admission: ClientAuthObservationGuard.Entry?,
        handled: Boolean,
        dispatched: Boolean,
        redirectFromDisplayedDocument: Boolean,
    ) {
        val observation = request.observation
        if (observation != null && request.modernGet && request.isRedirect) {
            // Only a hop admitted by the dispatcher can be a redirect source.
            guard.ifCurrent(observation) {
                lastRequest.set(
                    MainFrameRequest(request.targetUrl, observation.epoch).takeIf { dispatched && !handled },
                )
            }
        }
        if (!handled && admission != null) {
            val admitted = guard.admission.ifCurrent(admission) {
                attempts.onProvisionalNavigation(
                    request.targetUrl, admission.epoch, retryGetUrl = request.targetUrl.takeIf { request.modernGet },
                )
                true
            } == true
            if (admitted) {
                callbacks.onTopLevelLoadAdmitted(request.targetUrl.takeIf { request.modernGet }, request.isRedirect)
                notifyLifecycle(request, redirectFromDisplayedDocument)
            }
        }
    }

    fun commit(view: WebView, url: String) {
        val epoch = guard.capture().epoch
        val attempt = attempts.snapshotForFinish(url, epoch, view.url) ?: return
        if (attempt.navigationEpoch != guard.capture().epoch) return
        if (!attempt.failed) callbacks.onTopLevelLoadSettled()
        if (observedUrl.get() == url) callbacks.onTopLevelPageCommitted(view, url)
    }

    // Presentation only. A delayed IO notification cannot reopen a settled load.
    fun observeIntercept(
        entry: ClientAuthObservationGuard.Entry,
        observation: ClientAuthObservationGuard.Snapshot,
        url: String,
        method: String,
        isAllowedCurrentView: () -> Boolean,
    ) {
        if (!isAllowedCurrentView()) return
        val revision = guard.ifCurrent(observation) {
            attempts.onProvisionalNavigation(
                url, observation.epoch, explicit = false, isPost = method == "POST",
                retryGetUrl = url.takeIf { method == "GET" },
            )
        } ?: return
        Handler(Looper.getMainLooper()).post {
            if (guard.admission.isCurrent(entry) && attempts.presentationRevisionSnapshot == revision &&
                isAllowedCurrentView()
            ) {
                callbacks.onTopLevelLoadAdmitted(url.takeIf { method == "GET" }, redirect = true)
            }
        }
    }

    private fun notifyLifecycle(request: NavigationRequest, redirectFromDisplayedDocument: Boolean) {
        val observer = callbacks as? ExplicitTopLevelNavigationCallbacks ?: return
        if (request.hasUserGesture) {
            observer.onExplicitTopLevelNavigation()
        } else if (redirectFromDisplayedDocument && request.isRedirect) {
            observer.onAdmittedRedirectFromDisplayedDocument(request.targetUrl)
        }
    }
}

/**
 * Main-frame failures retire delivery authority only after current navigation
 * ownership is established, including an independently reserved TLS target.
 */
private class MainFrameFailureRecorder(
    private val currentEpoch: () -> Long,
    private val guard: ClientAuthObservationGuard,
    private val attempts: NavigationAttemptTracker,
    private val dispatch: ClientAuthObservationGuard.Dispatch<PendingInPlaceClientAuth>,
    private val pending: AtomicReference<PendingInPlaceClientAuth?>,
) {
    fun begin(
        view: WebView,
        failedUrl: String,
        displayedUrl: String?,
    ): Pair<ClientAuthObservationGuard.Snapshot, NavigationAttemptTracker.Failure>? =
        synchronized(currentEpoch) {
            val entry = guard.capture()
            val alreadyStarted = attempts.currentAttempt?.let {
                it.hasStarted && it.startedUrl == failedUrl && it.navigationEpoch == entry.epoch
            } == true
            val needsIndependentAdmission = attempts.isStaleError(
                failedUrl, failedUrl, entry.epoch, requireKnownTarget = true,
            )
            if (!alreadyStarted && needsIndependentAdmission && ownsClientAuthFailure(view, failedUrl, entry.epoch)) {
                attempts.onProvisionalNavigation(failedUrl, entry.epoch)
            }
            val eligible = !attempts.isStaleError(failedUrl, displayedUrl, entry.epoch)
            val (snapshot, recorded) = guard.begin(entry, eligible) {
                attempts.recordFailure(failedUrl, entry.epoch, displayedUrl)?.also { dispatch.clear() }
            }
            if (snapshot != null && recorded != null) snapshot to recorded else null
        }

    fun reportNonRetryable(
        view: WebView,
        request: WebResourceRequest,
        error: BrowserErrorCode,
        callbacks: BrowserNavigationCallbacks,
        statusCode: Int? = null,
    ) {
        val failure = recordNonRetryable(view, request.url.toString()) ?: return
        val retryGetUrl = failure.retryGetUrl.takeIf {
            request.method == "GET" && error != BrowserErrorCode.SAFE_BROWSING
        }
        callbacks.onBrowserError(error, retryGetUrl, statusCode, request.method)
    }

    private fun recordNonRetryable(view: WebView, url: String): NavigationAttemptTracker.Failure? {
        val shown = runCatching { view.url }.getOrNull()
        val (observation, failure) = begin(view, url, shown) ?: return null
        retirePending(observation, url, pending.get())
        return failure
    }

    fun retirePending(
        observation: ClientAuthObservationGuard.Snapshot,
        url: String,
        selected: PendingInPlaceClientAuth?,
    ) {
        // A failed target must never retain a usable client-cert grant.
        if (selected != null && strictClientAuthHttpsUri(url) == selected.authorized.target) {
            guard.ifCurrent(observation) { pending.compareAndSet(selected, null) }
        }
    }

    private fun ownsClientAuthFailure(view: WebView, url: String, epoch: Long): Boolean =
        listOfNotNull(pending.get(), dispatch.selected()).any {
            val sameTarget = it.owner === view && it.navigationEpoch == epoch &&
                strictClientAuthHttpsUri(url) == it.authorized.target
            sameTarget && !it.authorized.isExpiredOrInvalid()
        }
}

private fun NavigationAttemptTracker.isKnownTlsFailure(url: String, observed: String?, epoch: Long): Boolean =
    url == observed || !isStaleError(url, url, epoch, requireKnownTarget = true)

private const val CHROMIUM_CONNECTION_TIMED_OUT = "net::ERR_CONNECTION_TIMED_OUT"

// Retrying restarts a GET flow; never replay a failed non-GET request.
private fun isRetryablePreTlsTimeout(
    request: WebResourceRequest,
    error: WebResourceError,
    pending: PendingInPlaceClientAuth?,
    currentNavigationEpoch: () -> Long,
    activeProfileId: () -> ProfileId?,
): Boolean = request.method.equals("GET", ignoreCase = true) &&
    isNetworkTimeout(error) &&
    pending?.wasPreconfirmedByUser == true &&
    pending.navigationEpoch == currentNavigationEpoch() &&
    pending.authorized.profileId == activeProfileId() &&
    strictClientAuthHttpsUri(request.url.toString()) == pending.authorized.target

private fun isNetworkTimeout(error: WebResourceError): Boolean =
    error.errorCode == WebViewClient.ERROR_TIMEOUT || error.description?.toString() == CHROMIUM_CONNECTION_TIMED_OUT

private fun BrowserNavigationCallbacks.reportNetworkFailure(
    failure: NavigationAttemptTracker.Failure,
    request: WebResourceRequest,
    error: WebResourceError,
) = onBrowserError(
    BrowserErrorCode.NETWORK_ERROR, failure.retryGetUrl.takeIf { request.method == "GET" },
    statusCode = null, requestMethod = request.method,
    timedOut = isNetworkTimeout(error),
)
