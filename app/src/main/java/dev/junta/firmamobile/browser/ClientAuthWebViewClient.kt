package dev.junta.firmamobile.browser

import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.webkit.ClientCertRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.matchesRequestContinuationUrl
import dev.junta.firmamobile.profile.matchesReturnUrl
import dev.junta.firmamobile.profile.strictClientAuthHttpsUri
import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.io.ByteArrayInputStream
import java.net.URI
import java.security.MessageDigest
import java.time.Clock
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

internal data class ClientAuthGrant(
    val authorized: AuthorizedClientAuthTarget,
    val navigationEpoch: Long,
    val expectedCertificateFingerprint: String,
)

internal fun clientAuthCertificateFingerprint(identity: UnlockedIdentity): String? = runCatching {
    val der = identity.certificate.encoded
    try {
        val digest = MessageDigest.getInstance("SHA-256").digest(der)
        try {
            Base64.getEncoder().encodeToString(digest)
        } finally {
            digest.fill(0)
        }
    } finally {
        der.fill(0)
    }
}.getOrNull()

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
    private val proceeded = AtomicBoolean(false)
    private val preferenceCleanupDelegated = AtomicBoolean(false)
    private val preferencesCleared = AtomicBoolean(false)

    fun handle(request: ClientCertRequest) {
        onDiagnostic(ClientAuthRequestDiagnostic.CHALLENGE_RECEIVED)
        if (!terminal.compareAndSet(false, true)) {
            request.ignore()
            onDiagnostic(ClientAuthRequestDiagnostic.REJECTED_TERMINAL)
            return
        }
        val identity = identityProvider()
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
                check(privateKey.algorithm.equals(identity.certificate.publicKey.algorithm, ignoreCase = true))
                proceeded = true
                request.proceed(privateKey, chain)
            }
            this.proceeded.set(true)
            onDiagnostic(ClientAuthRequestDiagnostic.PROCEEDED)
        } catch (_: Exception) {
            if (!proceeded) request.ignore()
            onDiagnostic(ClientAuthRequestDiagnostic.REJECTED_EXCEPTION)
            clearPreferencesOnce()
        }
    }

    fun hasProceeded(): Boolean = proceeded.get()

    internal fun isGrantEpochCurrent(): Boolean = currentNavigationEpoch() == grant.navigationEpoch

    internal val expectedCertificateFingerprint: String
        get() = grant.expectedCertificateFingerprint

    fun isAuthFlowUrl(rawUrl: String): Boolean {
        if (!hasProceeded()) return false
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        return uri == grant.authorized.target ||
            grant.authorized.policy.matchesRequestContinuationUrl(uri, grant.authorized.target) ||
            grant.authorized.policy.matchesReturnUrl(uri, grant.authorized.target)
    }

    fun resolveRequestContinuation(rawUrl: String): AuthorizedClientAuthTarget? {
        if (!hasProceeded() || currentNavigationEpoch() != grant.navigationEpoch ||
            grant.authorized.isExpiredOrInvalid(monotonicNanos())
        ) return null
        val uri = strictClientAuthHttpsUri(rawUrl) ?: return null
        if (!grant.authorized.policy.matchesRequestContinuationUrl(uri, grant.authorized.target)) return null
        return grant.authorized.copy(target = uri)
    }

    fun delegatePreferenceCleanup(): Boolean {
        if (!hasProceeded()) return false
        preferenceCleanupDelegated.set(true)
        return true
    }

    fun abandon() {
        terminal.compareAndSet(false, true)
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
        if (clientAuthCertificateFingerprint(identity) != expectedCertificateFingerprint) {
            return ClientAuthValidation(
                false,
                ClientAuthRequestDiagnostic.REJECTED_CERTIFICATE_MISMATCH,
            )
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
            allowedKeyAlgorithms = authorized.certificateRules.allowedKeyAlgorithms,
            requireOfferedKeyTypeMatch = authorized.policy.requireOfferedKeyTypeMatch,
            requireDigitalSignatureKeyUsage = authorized.certificateRules.requireDigitalSignatureKeyUsage,
            requireTlsClientAuthExtendedKeyUsage = authorized.policy.requireTlsClientAuthExtendedKeyUsage,
            allowEmptyIssuerList = authorized.policy.allowEmptyIssuerList,
            clock = clock,
        )
        return ClientAuthValidation(rejection == null, rejection)
    }
}

/** A bridge-free, non-restored WebView client used only for one approved TLS flow. */
internal class ClientAuthWebViewClient(
    private val grant: ClientAuthGrant,
    private val requestHandler: ClientAuthRequestHandler,
    private val callbacks: BrowserNavigationCallbacks,
    private val isActiveWebView: (WebView) -> Boolean = { true },
    private val isTerminalReturnUrl: (String) -> Boolean = { false },
    private val onTerminalReturnUrl: (String) -> Unit = {},
) : WebViewClient() {
    private val initialTargetStarted = AtomicBoolean(false)
    private val blockNotified = AtomicBoolean(false)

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
        if (isAllowed(request.url.toString())) return false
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

    // WebView only guarantees interception of the initial request, not every redirect hop.
    // onPageStarted is a fallback; this is not a network-level no-egress boundary.
    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? = when {
        !isCurrentWebView(view) -> {
            requestHandler.abandon()
            blockedResponse()
        }
        request.isForMainFrame && !isAllowed(request.url.toString()) -> {
            blockNavigation(view, notifyApplication = true)
            blockedResponse()
        }
        else -> null
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (!isCurrentWebView(view)) {
            requestHandler.abandon()
            return
        }
        if (!isAllowed(url)) {
            view.stopLoading()
            blockNavigation(view, notifyApplication = true)
            return
        }
        val isInitialTarget = url == grant.authorized.target.toASCIIString() &&
            initialTargetStarted.compareAndSet(false, true)
        if (!isInitialTarget) {
            if (grant.authorized.policy.returnUrlConstraints.isNotEmpty()) {
                requestHandler.abandon()
                if (isTerminalReturnUrl(url)) {
                    onTerminalReturnUrl(url)
                    return
                }
                callbacks.onTopLevelUrlChanged(url)
                return
            }
            requestHandler.abandon()
            callbacks.onTopLevelNavigationStarted(url)
        }
        callbacks.onTopLevelUrlChanged(url)
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!isCurrentWebView(view)) {
            requestHandler.abandon()
            return
        }
        callbacks.onTopLevelUrlChanged(url)
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        requestHandler.abandon()
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
        requestHandler.abandon()
        if (isCurrentWebView(view)) callbacks.onRenderProcessGone(view)
        return true
    }

    fun abandon() = requestHandler.abandon()

    private fun isCurrentWebView(view: WebView): Boolean = try {
        isActiveWebView(view)
    } catch (_: Exception) {
        false
    }

    private fun blockNavigation(view: WebView, notifyApplication: Boolean) {
        requestHandler.abandon()
        if (!notifyApplication) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            notifyBlockedIfCurrent(view)
        } else {
            Handler(Looper.getMainLooper()).post { notifyBlockedIfCurrent(view) }
        }
    }

    private fun notifyBlockedIfCurrent(view: WebView) {
        if (isCurrentWebView(view) && requestHandler.isGrantEpochCurrent() &&
            blockNotified.compareAndSet(false, true)
        ) {
            callbacks.onNavigationBlocked(NavigationBlockReason.INVALID_URL)
        }
    }

    private fun isAllowed(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        if (uri.scheme != "https" || uri.host == null || uri.userInfo != null || uri.rawFragment != null) {
            return false
        }
        val effectivePort = if (uri.port == -1) 443 else uri.port
        if (effectivePort !in 1..65_535) return false
        val origin = runCatching { ExactOrigin.parse("https://${uri.host}") }.getOrNull() ?: return false
        val policy = grant.authorized.policy
        if (uri == grant.authorized.target) return true
        if (policy.returnUrlConstraints.isNotEmpty()) {
            return effectivePort == 443 && policy.matchesReturnUrl(uri, grant.authorized.target)
        }
        val requestOrigins = policy.requestOrigins
        if (origin in requestOrigins && effectivePort == policy.requestPort) return true
        val returnOrigins = policy.sourceUrls.mapTo(linkedSetOf()) {
            ExactOrigin.parse("https://${it.host}")
        }
        return effectivePort == 443 && origin in returnOrigins
    }

    private fun blockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        BLOCKED_HTTP_STATUS,
        "Blocked",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

    private companion object {
        const val BLOCKED_HTTP_STATUS = 403
    }
}
