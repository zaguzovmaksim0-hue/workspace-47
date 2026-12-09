package dev.junta.firmamobile.browser

import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.ClientCertRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.certificate.certificateSelectionFingerprint
import dev.junta.firmamobile.certificate.keyMatchAlgorithm
import dev.junta.firmamobile.certificate.matchesCertificateFingerprint
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.matchesRequestContinuationUrl
import dev.junta.firmamobile.profile.matchesReturnUrl
import dev.junta.firmamobile.profile.strictClientAuthHttpsUri
import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.io.ByteArrayInputStream
import java.time.Clock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class ClientAuthGrant(
    val authorized: AuthorizedClientAuthTarget,
    val navigationEpoch: Long,
    val expectedCertificateFingerprint: String,
)

internal enum class ClientAuthRequestDiagnostic(val stage: String) {
    CHALLENGE_RECEIVED("client-cert-received"),
    PROCEEDED("client-cert-proceeded"),
    REJECTED_TERMINAL("client-cert-rejected-terminal"),
    REJECTED_NO_IDENTITY("client-cert-rejected-no-identity"),
    REJECTED_CERTIFICATE_MISMATCH("client-cert-rejected-certificate-mismatch"),
    REJECTED_EPOCH_TTL("client-cert-rejected-epoch-ttl"),
    REJECTED_HOST_PORT("client-cert-rejected-host-port"),
    REJECTED_ALGORITHM("client-cert-rejected-algorithm"),
    REJECTED_KEY_TYPE("client-cert-rejected-key-type"),
    REJECTED_VALIDITY("client-cert-rejected-validity"),
    REJECTED_KEY_USAGE("client-cert-rejected-key-usage"),
    REJECTED_EKU("client-cert-rejected-eku"),
    REJECTED_ISSUER("client-cert-rejected-issuer"),
    REJECTED_EXCEPTION("client-cert-rejected-exception"),
}

private data class ClientAuthValidation(
    val accepted: Boolean,
    val rejection: ClientAuthRequestDiagnostic? = null,
)

internal class ClientAuthRequestHandler(
    private val grant: ClientAuthGrant,
    private val identityProvider: () -> UnlockedIdentity?,
    private val currentNavigationEpoch: () -> Long,
    private val clearClientCertPreferences: () -> Unit,
    private val onDiagnostic: (ClientAuthRequestDiagnostic) -> Unit = {},
    private val clock: Clock = Clock.systemUTC(),
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
) {
    private val terminal = AtomicBoolean(false)
    private val decisionLock = Any()
    private var abandoned = false // Guarded by decisionLock.
    private val proceeded = AtomicBoolean(false)
    // Historical proceed is not authority: only a successful, non-revoked grant permits downloads.
    private val downloadAuthorized = AtomicBoolean(false)
    private val preferenceCleanupDelegated = AtomicBoolean(false)
    private val preferencesCleared = AtomicBoolean(false)

    fun handle(request: ClientCertRequest) {
        onDiagnostic(ClientAuthRequestDiagnostic.CHALLENGE_RECEIVED)
        if (!terminal.compareAndSet(false, true)) {
            request.ignore()
            onDiagnostic(ClientAuthRequestDiagnostic.REJECTED_TERMINAL)
            return
        }
        val identity = runCatching(identityProvider).getOrNull()
        if (identity == null) {
            request.ignore()
            onDiagnostic(ClientAuthRequestDiagnostic.REJECTED_NO_IDENTITY)
            clearPreferencesOnce()
            return
        }
        val validation = grant.validateFor(request, identity, clock, monotonicNanos())
        if (!validation.accepted) {
            request.ignore()
            onDiagnostic(checkNotNull(validation.rejection))
            clearPreferencesOnce()
            return
        }
        var proceeded = false
        try {
            val chain = identity.chain.ifEmpty { listOf(identity.certificate) }.toTypedArray()
            identity.withPrivateKey { privateKey ->
                check(keyMatchAlgorithm(privateKey, identity.certificate) != null)
                synchronized(decisionLock) {
                    val liveGrant = !abandoned && currentNavigationEpoch() == grant.navigationEpoch &&
                        !grant.authorized.isExpiredOrInvalid(monotonicNanos())
                    val sameIdentity = liveGrant &&
                        matchesCertificateFingerprint(identityProvider(), grant.expectedCertificateFingerprint)
                    if (sameIdentity) {
                        proceeded = true
                        request.proceed(privateKey, chain)
                        this.proceeded.set(true)
                        if (!abandoned) downloadAuthorized.set(true)
                    }
                }
            }
            if (proceeded) {
                onDiagnostic(ClientAuthRequestDiagnostic.PROCEEDED)
            } else {
                request.ignore()
                onDiagnostic(ClientAuthRequestDiagnostic.REJECTED_CERTIFICATE_MISMATCH)
                clearPreferencesOnce()
            }
        } catch (_: Exception) {
            if (!proceeded) request.ignore()
            onDiagnostic(ClientAuthRequestDiagnostic.REJECTED_EXCEPTION)
            clearPreferencesOnce()
        }
    }

    fun hasProceeded(): Boolean = proceeded.get()

    val expectedCertificateFingerprint: String get() = grant.expectedCertificateFingerprint

    /** Every credential read requires a live grant and the originally confirmed leaf. */
    fun identityForDownload(): UnlockedIdentity? {
        if (!downloadAuthorized.get()) return null
        return runCatching(identityProvider).getOrNull()?.takeIf {
            matchesCertificateFingerprint(it, expectedCertificateFingerprint) && downloadAuthorized.get()
        }
    }

    fun isAuthFlowUrl(rawUrl: String): Boolean {
        if (!hasProceeded()) return false
        val uri = strictClientAuthHttpsUri(rawUrl) ?: return false
        return uri == grant.authorized.target ||
            grant.authorized.policy.matchesRequestContinuationUrl(uri, grant.authorized.originalRequestUri) ||
            grant.authorized.policy.matchesReturnUrl(uri, grant.authorized.originalRequestUri)
    }

    fun resolveRequestContinuation(rawUrl: String): AuthorizedClientAuthTarget? {
        if (!hasProceeded() || currentNavigationEpoch() != grant.navigationEpoch ||
            grant.authorized.isExpiredOrInvalid(monotonicNanos())
        ) return null
        val uri = strictClientAuthHttpsUri(rawUrl) ?: return null
        if (!grant.authorized.policy.matchesRequestContinuationUrl(uri, grant.authorized.originalRequestUri)) {
            return null
        }
        return grant.authorized.copy(target = uri)
    }

    fun delegatePreferenceCleanup(): Boolean {
        if (!hasProceeded()) return false
        preferenceCleanupDelegated.set(true)
        return true
    }

    fun abandon() {
        synchronized(decisionLock) {
            abandoned = true
            terminal.set(true)
            downloadAuthorized.set(false)
        }
        clearPreferencesOnce()
    }

    /** Permitted in-session navigation closes handshakes, not the live download grant. */
    internal fun stopFurtherHandshakes() {
        synchronized(decisionLock) {
            abandoned = true
            terminal.set(true)
        }
        clearPreferencesOnce()
    }

    private fun clearPreferencesOnce() {
        if (preferenceCleanupDelegated.get()) return
        if (preferencesCleared.compareAndSet(false, true)) clearClientCertPreferences()
    }

    private fun ClientAuthGrant.validateFor(
        request: ClientCertRequest,
        identity: UnlockedIdentity,
        clock: Clock,
        nowNanos: Long,
    ): ClientAuthValidation {
        if (currentNavigationEpoch() != navigationEpoch || authorized.isExpiredOrInvalid(nowNanos)) {
            return ClientAuthValidation(false, ClientAuthRequestDiagnostic.REJECTED_EPOCH_TTL)
        }
        if (certificateSelectionFingerprint(identity) != expectedCertificateFingerprint) {
            return ClientAuthValidation(false, ClientAuthRequestDiagnostic.REJECTED_CERTIFICATE_MISMATCH)
        }
        val targetPort = if (authorized.target.port == -1) 443 else authorized.target.port
        if (!request.host.equals(authorized.target.host, ignoreCase = true) ||
            request.port != targetPort
        ) {
            return ClientAuthValidation(false, ClientAuthRequestDiagnostic.REJECTED_HOST_PORT)
        }
        val rejection = clientCertificateRejection(
            request = request,
            identity = identity,
            policy = ClientAuthMaterialPolicy(
                allowedKeyAlgorithms = authorized.certificateRules.allowedKeyAlgorithms,
                requireOfferedKeyTypeMatch = authorized.policy.requireOfferedKeyTypeMatch,
                requireDigitalSignatureKeyUsage = authorized.certificateRules.requireDigitalSignatureKeyUsage,
                requireTlsClientAuthExtendedKeyUsage = authorized.policy.requireTlsClientAuthExtendedKeyUsage,
                allowEmptyIssuerList = authorized.policy.allowEmptyIssuerList,
            ),
            clock = clock,
        )
        return ClientAuthValidation(rejection == null, rejection)
    }
}

/** One admitted main-frame return may advance the UI epoch while IO callbacks are running. */
private data class ClientAuthOwnerEpoch(val epoch: Long, val advancing: Boolean = false) {
    fun accepts(current: Long): Boolean =
        current == epoch || (advancing && epoch < Long.MAX_VALUE && current == epoch + 1)
}

/** A bridge-free, non-restored WebView client used only for one approved TLS flow. */
internal class ClientAuthWebViewClient(
    private val grant: ClientAuthGrant,
    private val requestHandler: ClientAuthRequestHandler,
    private val callbacks: BrowserNavigationCallbacks,
    private val ownerBinding: (WebView) -> DedicatedOwnerBinding?,
    private val isTerminalReturnUrl: (String) -> Boolean = { false },
    private val onTerminalReturnUrl: (String) -> Unit = {},
) : WebViewClient() {
    private val initialTargetStarted = AtomicBoolean(false)
    private val ownerEpoch = AtomicReference<ClientAuthOwnerEpoch?>(ClientAuthOwnerEpoch(grant.navigationEpoch))
    private val lastBlockedEpoch = AtomicLong(-1L)
    private val rendererRecoveryClaimed = AtomicBoolean(false)
    private val loadAttempts = NavigationAttemptTracker()
    private val loadOwner = AtomicReference<WebView?>(null)

    internal fun admitLoad(view: WebView, url: String, redirect: Boolean = false) {
        if (!isCurrentWebView(view)) return
        loadOwner.set(view)
        loadAttempts.onProvisionalNavigation(url, grant.navigationEpoch)
        // TLS requests may be POST; never manufacture a GET retry.
        callbacks.onTopLevelLoadAdmitted(null, redirect)
    }

    override fun onReceivedClientCertRequest(view: WebView, request: ClientCertRequest) {
        if (!isCurrentWebView(view)) {
            request.ignore()
            requestHandler.abandon()
            return
        }
        requestHandler.handle(request)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!isCurrentWebView(view)) {
            requestHandler.abandon()
            return true
        }
        if (isAllowed(request.url.toString())) {
            if (request.isForMainFrame) admitLoad(view, request.url.toString(), request.isRedirect)
            return false
        }
        blockNavigation(view, notifyApplication = request.isForMainFrame)
        return true
    }

    @Deprecated("Legacy callback is never allowed to expand the TLS grant")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
        if (!isCurrentWebView(view)) {
            requestHandler.abandon()
            return true
        }
        if (isAllowed(url)) return false
        blockNavigation(view, notifyApplication = false)
        return true
    }

    // Chromium does not guarantee interception of subsequent redirect hops.
    // onPageStarted is the best-effort fallback, not a network-level no-egress boundary.
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // Never apply document admission to CSS, scripts, images or other subresources.
        if (!request.isForMainFrame) return null
        val binding = currentOwnedBinding(view)
        val url = binding?.let { request.url.toString() }
        return when {
            binding == null || url == null -> blockedResponse()
            !isAllowed(url) -> {
                blockNavigation(view, notifyApplication = true, blockedBinding = binding)
                blockedResponse()
            }
            currentOwnedBinding(view) == binding -> {
                postObservedLoad(view, url, request.method == "POST", binding)
                null
            }
            else -> blockedResponse()
        }
    }

    private fun postObservedLoad(view: WebView, url: String, isPost: Boolean, binding: DedicatedOwnerBinding) {
        val revision = loadAttempts.onProvisionalNavigation(
            url, grant.navigationEpoch, explicit = false, isPost = isPost,
        ) ?: return
        Handler(Looper.getMainLooper()).post {
            if (currentOwnedBinding(view) == binding && loadAttempts.presentationRevisionSnapshot == revision) {
                loadOwner.set(view)
                // Dedicated flows never synthesize GET retries from TLS navigation.
                callbacks.onTopLevelLoadAdmitted(null, redirect = true)
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (!isCurrentWebView(view)) {
            // A revoked but still physically owned view must stop even an otherwise allowed URL.
            // Never mutate a replaced view or a view whose epoch merely became stale.
            stopRevokedOwner(view)
            requestHandler.abandon()
            return
        }
        if (!isAllowed(url)) {
            runCatching { view.stopLoading() }
            blockNavigation(view, notifyApplication = true)
            return
        }
        if (view is TrustedJuntaWebView &&
            !view.thirdPartyCookies.admitTopLevelNavigation(url, verifiedTlsContinuation = true)
        ) return
        loadOwner.set(view)
        loadAttempts.onStart(url, grant.navigationEpoch)
        callbacks.onTopLevelLoadStarted()
        val isInitialTarget = strictClientAuthHttpsUri(url) == grant.authorized.target &&
            initialTargetStarted.compareAndSet(false, true)
        if (isTerminalReturnUrl(url)) {
            requestHandler.abandon()
            if (grant.authorized.policy.returnUrlConstraints.isNotEmpty()) {
                postTerminalReturn(view, url)
                return
            }
        } else if (!isInitialTarget) {
            requestHandler.stopFurtherHandshakes()
        }
        if (!isInitialTarget) {
            if (grant.authorized.policy.returnUrlConstraints.isNotEmpty()) {
                callbacks.onTopLevelUrlChanged(url)
                return
            }
            startOwnedNavigation(view, url)
        }
        if (isCurrentWebView(view)) {
            callbacks.onTopLevelUrlChanged(url)
        } else {
            requestHandler.abandon()
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!isCurrentWebView(view)) {
            requestHandler.abandon()
            return
        }
        if (isAllowed(url)) {
            if (loadAttempts.snapshotForFinish(url, grant.navigationEpoch, view.url) == null) return
            callbacks.onTopLevelLoadSettled()
            callbacks.onTopLevelUrlChanged(url)
        }
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        val currentDocument = isCurrentWebView(view) && isAllowed(url) && view.url == url
        if (currentDocument && loadAttempts.snapshotForFinish(url, grant.navigationEpoch, view.url) != null) {
            callbacks.onTopLevelLoadSettled()
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        reportLoadFailure(view, request, BrowserErrorCode.NETWORK_ERROR)
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        reportLoadFailure(view, request, BrowserErrorCode.HTTP_ERROR)
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    override fun onSafeBrowsingHit(
        view: WebView,
        request: WebResourceRequest,
        threatType: Int,
        callback: SafeBrowsingResponse,
    ) {
        // Fail closed regardless of frame or renderer ownership.
        callback.backToSafety(true)
        reportLoadFailure(view, request, BrowserErrorCode.SAFE_BROWSING)
    }

    private fun reportLoadFailure(view: WebView, request: WebResourceRequest, error: BrowserErrorCode) {
        if (isCurrentWebView(view) && request.isForMainFrame &&
            loadAttempts.markFailed(request.url.toString(), grant.navigationEpoch, view.url)
        ) callbacks.onTopLevelLoadFailed(error)
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        val url = error.url
        val ownsFailedTarget = url != null &&
            !loadAttempts.isStaleError(url, url, grant.navigationEpoch, requireKnownTarget = true)
        val owned = isCurrentWebView(view)
        val activeLoadOwner = loadOwner.get()?.takeIf(::isCurrentWebView)
        val mainFrameFailure = owned && ownsFailedTarget &&
            loadAttempts.markFailed(checkNotNull(url), grant.navigationEpoch, view.url)
        // Revoke TLS authority before notifying UI. Unowned/subresource SSL
        // failure must still settle the load if it revoked the active owner.
        abandon()
        // The binding check finishes before the cookie transaction takes its
        // own admission lock. Do not clear the physical renderer owner here.
        if (ownsRenderer(view)) (view as? TrustedJuntaWebView)?.thirdPartyCookies?.revokeSession()
        if (owned || activeLoadOwner != null) {
            if (mainFrameFailure) callbacks.onTopLevelLoadFailed(BrowserErrorCode.SSL_ERROR)
            else callbacks.onTopLevelLoadSettled()
        }
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
        // Renderer recovery follows physical ownership, not the revoked TLS epoch.
        // SSL cancellation must deny all later admission without orphaning the still-owned view.
        (view as? CookieNetworkWebView)?.markRendererGone()
        abandon()
        if (ownsRenderer(view) && rendererRecoveryClaimed.compareAndSet(false, true)) {
            callbacks.onRenderProcessGone(view)
        }
        return true
    }

    fun abandon() {
        ownerEpoch.set(null)
        loadAttempts.retireRetryTargets()
        loadOwner.set(null)
        requestHandler.abandon()
    }

    fun identityForDownload(view: WebView): UnlockedIdentity? {
        if (!hasDownloadOwner(view)) return null
        val identity = requestHandler.identityForDownload()
        return identity.takeIf { hasDownloadOwner(view) }
    }

    private fun hasDownloadOwner(view: WebView): Boolean {
        val owned = ownerEpoch.get() != null && isCurrentWebView(view)
        if (!owned) requestHandler.abandon()
        return owned
    }

    private fun stopRevokedOwner(view: WebView) {
        if (ownerEpoch.get() == null && ownsRenderer(view) && (view as? CookieNetworkWebView)?.rendererGone != true) {
            runCatching { view.stopLoading() }
        }
    }

    private fun postTerminalReturn(view: WebView, url: String) {
        val binding = currentOwnedBinding(view) ?: return
        // SSL cancellation or an ownership transition before dispatch invalidates the handoff.
        Handler(Looper.getMainLooper()).post {
            if (currentOwnedBinding(view) == binding) onTerminalReturnUrl(url)
        }
    }

    private fun startOwnedNavigation(view: WebView, url: String) {
        // Only the admitted legacy return may carry ownership to its immediate successor.
        val previous = ownerEpoch.get() ?: return
        val window = previous.copy(advancing = true)
        if (!ownerEpoch.compareAndSet(previous, window)) return
        try {
            callbacks.onTopLevelNavigationStarted(url)
        } finally {
            val current = ownerBinding(view)?.epoch
            val next = current?.takeIf(window::accepts) ?: window.epoch
            // An intervening abandon must never be undone by this finally block.
            ownerEpoch.compareAndSet(window, ClientAuthOwnerEpoch(next))
        }
    }

    private fun currentOwnedBinding(view: WebView): DedicatedOwnerBinding? = try {
        val window = ownerEpoch.get()
        val binding = ownerBinding(view)
        binding?.takeIf { it.owner === view && window?.accepts(it.epoch) == true }
            ?.takeIf { ownerEpoch.get() === window }
    } catch (_: Exception) {
        null
    }

    private fun isCurrentWebView(view: WebView): Boolean = currentOwnedBinding(view) != null

    private fun ownsRenderer(view: WebView): Boolean = try {
        ownerBinding(view)?.owner === view
    } catch (_: Exception) {
        false
    }

    private fun blockNavigation(
        view: WebView,
        notifyApplication: Boolean,
        blockedBinding: DedicatedOwnerBinding? = currentOwnedBinding(view),
    ) {
        if (blockedBinding == null || currentOwnedBinding(view) != blockedBinding) return
        requestHandler.abandon()
        if (!notifyApplication || !scheduleBlock(blockedBinding.epoch)) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            notifyBlockedIfCurrent(view, blockedBinding)
        } else {
            Handler(Looper.getMainLooper()).post { notifyBlockedIfCurrent(view, blockedBinding) }
        }
    }

    // One notification per generation. A delayed older callback cannot overwrite a newer claim.
    private fun scheduleBlock(epoch: Long): Boolean {
        while (true) {
            val previous = lastBlockedEpoch.get()
            if (epoch <= previous) return false
            if (lastBlockedEpoch.compareAndSet(previous, epoch)) return true
        }
    }

    private fun notifyBlockedIfCurrent(view: WebView, blockedBinding: DedicatedOwnerBinding) {
        if (currentOwnedBinding(view) == blockedBinding) {
            callbacks.onNavigationBlocked(NavigationBlockReason.INVALID_URL)
        }
    }

    private fun blockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        BLOCKED_HTTP_STATUS,
        "Forbidden",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

    private companion object {
        const val BLOCKED_HTTP_STATUS = 403
    }

    private fun isAllowed(rawUrl: String): Boolean {
        val uri = strictClientAuthHttpsUri(rawUrl) ?: return false
        if (uri.rawFragment != null) {
            return false
        }
        val effectivePort = if (uri.port == -1) 443 else uri.port
        if (effectivePort !in 1..65_535) return false
        val origin = runCatching { ExactOrigin.parse("https://${uri.host}") }.getOrNull() ?: return false
        val policy = grant.authorized.policy
        if (uri == grant.authorized.target) return true
        if (policy.returnUrlConstraints.isNotEmpty()) {
            return effectivePort == 443 && policy.matchesReturnUrl(uri, grant.authorized.originalRequestUri)
        }
        val requestOrigins = policy.requestOrigins
        if (origin in requestOrigins && effectivePort == policy.requestPort) return true
        val returnOrigins = policy.sourceUrls.mapTo(linkedSetOf()) {
            ExactOrigin.parse("https://${it.host}")
        }
        return effectivePort == 443 && origin in returnOrigins
    }
}
