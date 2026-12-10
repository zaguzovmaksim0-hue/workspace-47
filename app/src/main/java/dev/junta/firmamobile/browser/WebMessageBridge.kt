package dev.junta.firmamobile.browser

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.junta.firmamobile.BuildConfig
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.ShimFeatureResolver
import dev.junta.firmamobile.security.DiagnosticEventCode
import dev.junta.firmamobile.security.BoundedReplayLedger
import dev.junta.firmamobile.security.MonotonicSecurityTime
import dev.junta.firmamobile.security.SanitizedLogger
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningContext
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

internal enum class EuskadiClientAuthPostSettlementStatus {
    COMPLETED,
    FAILED,
    CANCELLED,
    REJECTED,
    EXPIRED,
}

internal class EuskadiClientAuthPostReplyChannel internal constructor(
    val requestId: UUID,
    private val postMessage: (String) -> Unit,
) {
    private val settled = AtomicBoolean(false)

    fun settle(status: EuskadiClientAuthPostSettlementStatus): Boolean {
        if (!settled.compareAndSet(false, true)) return false
        val payload = JSONObject()
            .put("type", "EUSKADI_CLIENT_AUTH_POST_SETTLED")
            .put("requestId", requestId.toString())
            .put("status", status.name)
            .toString()
        runCatching { postMessage(payload) }
        return true
    }
}

internal class EuskadiClientAuthPostSettlementSlot {
    private val current = AtomicReference<EuskadiClientAuthPostReplyChannel?>()

    fun adopt(reply: EuskadiClientAuthPostReplyChannel) {
        current.getAndSet(reply)?.settle(EuskadiClientAuthPostSettlementStatus.CANCELLED)
    }

    fun currentReply(): EuskadiClientAuthPostReplyChannel? = current.get()

    fun settleCurrent(status: EuskadiClientAuthPostSettlementStatus): Boolean =
        current.getAndSet(null)?.settle(status) ?: false

    fun settleExpected(
        expected: EuskadiClientAuthPostReplyChannel?,
        status: EuskadiClientAuthPostSettlementStatus,
    ): Boolean {
        if (expected == null) return false
        current.compareAndSet(expected, null)
        return expected.settle(status)
    }
}

class WebMessageBridge @Suppress("LongParameterList") internal constructor(
    private val profileId: ProfileId,
    private val logger: SanitizedLogger,
    private val onAfirmaRequest: (AfirmaRequest) -> Unit,
    private val onMiniAppletRequest: ((MiniAppletBridgeRequest, MiniAppletReplyChannel) -> Unit)? =
        null,
    private val onMiniAppletCancel: (UUID) -> Unit = {},
    private val onCertificateSelectionRequest:
        ((CertificateSelectionBridgeRequest, CertificateSelectionReplyChannel) -> Unit)? = null,
    private val onCertificateSelectionCancel: (UUID) -> Unit = {},
    private val onEuskadiClientAuthPostRequest:
        ((EuskadiClientAuthPostBridgeRequest, EuskadiClientAuthPostReplyChannel) -> Unit)? = null,
    private val onMelillaBatchRequest:
        ((MelillaBatchRequest, MelillaBatchReplyChannel) -> Unit)? = null,
    private val onMelillaBatchCancel: (UUID) -> Unit = {},
    private val router: WebMessageRouter = WebMessageRouter(profileId),
    private val activeProfileId: () -> ProfileId? = { null },
    clock: Clock = Clock.systemUTC(),
    monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
    private val miniAppletAdapter: MiniAppletBridgeAdapter = MiniAppletBridgeAdapter(
        clock = clock,
        monotonicNanos = monotonicNanos,
        activeProfileId = activeProfileId,
    ),
    isciiiCertificateSelectionAdapter: IsciiiCertificateSelectionBridgeAdapter? = null,
    valenciaCertificateSelectionAdapter: ValenciaCertificateSelectionBridgeAdapter? = null,
    xuntaCertificateSelectionAdapter: XuntaCertificateSelectionBridgeAdapter? = null,
    euskadiClientAuthPostBridgeAdapter: EuskadiClientAuthPostBridgeAdapter? = null,
    private val miniAppletMode: MiniAppletBridgeMode = MiniAppletBridgeMode.OBSERVATION,
    private val currentNavigationEpoch: () -> Long = { 0L },
    private val currentOrigin: () -> TrustedOrigin? = { null },
    private val currentPageUrl: () -> String? = { null },
    private val currentDocumentId: () -> UUID? = { null },
    private val qaDiagnosticsEnabled: Boolean = BuildConfig.ALLOW_QA_PROFILES,
    melillaBatchAdapter: MelillaBatchBridgeAdapter? = null,
    extremaduraBatchAdapter: ExtremaduraBatchBridgeAdapter? = null,
    laPalmaBatchAdapter: LaPalmaBatchBridgeAdapter? = null,
    huescaBatchAdapter: HuescaBatchBridgeAdapter? = null,
    lugoBatchAdapter: LugoBatchBridgeAdapter? = null,
    caibBatchAdapter: CaibBatchBridgeAdapter? = null,
    burgosBatchAdapter: BurgosBatchBridgeAdapter? = null,
) {
    internal var onNativeAfirmaRequest: ((WebBridgeMessage) -> NativeAfirmaOutcome)? = null
    private var batchDocumentId: UUID? = null
    private var batchDocumentEpoch: Long? = null

    private val shimFeatureResolver = ShimFeatureResolver(BuiltInSiteProfiles.catalog)

    private val euskadiClientAuthPostBridgeAdapter = when (profileId.value) {
        EuskadiClientAuthPostBridgeAdapter.PROFILE_ID ->
            euskadiClientAuthPostBridgeAdapter ?: EuskadiClientAuthPostBridgeAdapter(
                activeProfileId = activeProfileId,
                monotonicNanos = monotonicNanos,
            )
        else -> null
    }

    private val certificateSelectionAdapter: (
        rawMessage: String,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
        navigationEpoch: Long,
        currentPageUrl: String?,
    ) -> CertificateSelectionBridgeRouteResult = when (profileId.value) {
        IsciiiCertificateSelectionBridgeAdapter.PROFILE_ID -> {
            val adapter = isciiiCertificateSelectionAdapter ?: IsciiiCertificateSelectionBridgeAdapter(
                activeProfileId = activeProfileId,
                clock = clock,
            )
            adapter::route
        }
        ValenciaCertificateSelectionBridgeAdapter.PROFILE_ID -> {
            val adapter = valenciaCertificateSelectionAdapter ?: ValenciaCertificateSelectionBridgeAdapter(
                activeProfileId = activeProfileId,
                clock = clock,
            )
            adapter::route
        }
        XuntaCertificateSelectionBridgeAdapter.PROFILE_ID -> {
            val adapter = xuntaCertificateSelectionAdapter ?: XuntaCertificateSelectionBridgeAdapter(
                activeProfileId = activeProfileId,
                clock = clock,
            )
            adapter::route
        }
        else -> { _, _, _, _, _ -> CertificateSelectionBridgeRouteResult.NotApplicable }
    }

    private val batchRuntime: StaBatchBridgeRuntime? = when (profileId.value) {
        MelillaBatchBridgeAdapter.PROFILE_ID -> StaBatchBridgeRuntime(
            sourceOrigin = MelillaBatchBridgeAdapter.SOURCE_ORIGIN,
            trustedOrigin = httpsTrustedOrigin(MelillaBatchBridgeAdapter.SOURCE_ORIGIN),
            adapter = StaBatchBridgeAdapterOps.from(
                melillaBatchAdapter ?: MelillaBatchBridgeAdapter(
                    activeProfileId = activeProfileId,
                    currentNavigationEpoch = currentNavigationEpoch,
                    currentDocumentId = { batchCurrentDocumentId() },
                    currentOrigin = currentOrigin,
                ),
            ),
        )
        ExtremaduraBatchBridgeAdapter.PROFILE_ID -> StaBatchBridgeRuntime(
            sourceOrigin = ExtremaduraBatchBridgeAdapter.SOURCE_ORIGIN,
            trustedOrigin = httpsTrustedOrigin(ExtremaduraBatchBridgeAdapter.SOURCE_ORIGIN),
            adapter = StaBatchBridgeAdapterOps.from(
                extremaduraBatchAdapter ?: ExtremaduraBatchBridgeAdapter(
                    activeProfileId = activeProfileId,
                    currentNavigationEpoch = currentNavigationEpoch,
                    currentDocumentId = { batchCurrentDocumentId() },
                    currentOrigin = currentOrigin,
                ),
            ),
        )
        LaPalmaBatchBridgeAdapter.PROFILE_ID -> StaBatchBridgeRuntime(
            sourceOrigin = LaPalmaBatchBridgeAdapter.SOURCE_ORIGIN,
            trustedOrigin = httpsTrustedOrigin(LaPalmaBatchBridgeAdapter.SOURCE_ORIGIN),
            adapter = StaBatchBridgeAdapterOps.from(
                laPalmaBatchAdapter ?: LaPalmaBatchBridgeAdapter(
                    activeProfileId = activeProfileId,
                    currentNavigationEpoch = currentNavigationEpoch,
                    currentDocumentId = { batchCurrentDocumentId() },
                    currentOrigin = currentOrigin,
                ),
            ),
        )
        HuescaBatchBridgeAdapter.PROFILE_ID -> StaBatchBridgeRuntime(
            sourceOrigin = HuescaBatchBridgeAdapter.SOURCE_ORIGIN,
            trustedOrigin = httpsTrustedOrigin(HuescaBatchBridgeAdapter.SOURCE_ORIGIN),
            adapter = StaBatchBridgeAdapterOps.from(
                huescaBatchAdapter ?: HuescaBatchBridgeAdapter(
                    activeProfileId = activeProfileId,
                    currentNavigationEpoch = currentNavigationEpoch,
                    currentDocumentId = { batchCurrentDocumentId() },
                    currentOrigin = currentOrigin,
                ),
            ),
        )
        LugoBatchBridgeAdapter.PROFILE_ID -> StaBatchBridgeRuntime(
            sourceOrigin = LugoBatchBridgeAdapter.SOURCE_ORIGIN,
            trustedOrigin = httpsTrustedOrigin(LugoBatchBridgeAdapter.SOURCE_ORIGIN),
            adapter = StaBatchBridgeAdapterOps.from(
                lugoBatchAdapter ?: LugoBatchBridgeAdapter(
                    activeProfileId = activeProfileId,
                    currentNavigationEpoch = currentNavigationEpoch,
                    currentDocumentId = { batchCurrentDocumentId() },
                    currentOrigin = currentOrigin,
                ),
            ),
        )
        CaibBatchBridgeAdapter.PROFILE_ID -> StaBatchBridgeRuntime(
            sourceOrigin = CaibBatchBridgeAdapter.SOURCE_ORIGIN,
            trustedOrigin = httpsTrustedOrigin(CaibBatchBridgeAdapter.SOURCE_ORIGIN),
            adapter = StaBatchBridgeAdapterOps.from(
                caibBatchAdapter ?: CaibBatchBridgeAdapter(
                    activeProfileId = activeProfileId,
                    currentNavigationEpoch = currentNavigationEpoch,
                    currentDocumentId = { batchCurrentDocumentId() },
                    currentOrigin = currentOrigin,
                ),
            ),
        )
        BurgosBatchBridgeAdapter.PROFILE_ID -> StaBatchBridgeRuntime(
            sourceOrigin = BurgosBatchBridgeAdapter.SOURCE_ORIGIN,
            trustedOrigin = httpsTrustedOrigin(BurgosBatchBridgeAdapter.SOURCE_ORIGIN),
            adapter = StaBatchBridgeAdapterOps.from(
                burgosBatchAdapter ?: BurgosBatchBridgeAdapter(
                    activeProfileId = activeProfileId,
                    currentNavigationEpoch = currentNavigationEpoch,
                    currentDocumentId = { batchCurrentDocumentId() },
                    currentOrigin = currentOrigin,
                ),
            ),
        )
        else -> null
    }

    private val staBatchEnabled: Boolean
        get() = batchRuntime != null &&
            miniAppletMode == MiniAppletBridgeMode.FUNCTIONAL &&
            onMelillaBatchRequest != null

    private val replyRegistry = MiniAppletReplyRegistry(
        currentNavigationEpoch = currentNavigationEpoch,
        currentOrigin = currentOrigin,
        currentPageUrl = currentPageUrl,
        monotonicNanos = monotonicNanos,
    )

    private val certificateSelectionReplyRegistry = CertificateSelectionReplyRegistry(
        activeProfileId = activeProfileId,
        currentNavigationEpoch = currentNavigationEpoch,
        currentOrigin = currentOrigin,
        currentPageUrl = currentPageUrl,
        monotonicNanos = monotonicNanos,
    )

    private val melillaBatchReplyRegistry = MelillaBatchReplyRegistry(
        activeProfileId = activeProfileId,
        currentNavigationEpoch = currentNavigationEpoch,
        currentOrigin = currentOrigin,
        currentDocumentId = { batchCurrentDocumentId() },
        monotonicNanos = monotonicNanos,
        onTerminal = { requestId ->
            batchRuntime?.adapter?.abandon(requestId)
        },
    )

    internal fun attach(
        webView: WebView,
        binding: PopupAdapterBinding? = null,
        isCurrent: () -> Boolean = { true },
    ): WebMessageBridgeAttachment {
        val profileRules = (
            JuntaOriginPolicy.webMessageOriginRules(profileId) +
                if (staBatchEnabled) {
                    setOf(checkNotNull(batchRuntime).sourceOrigin)
                } else {
                    emptySet()
                }
            ).toSet()
        val originRules = binding?.origins?.intersect(profileRules) ?: profileRules
        val bridgeName = binding?.bridgeName ?: BRIDGE_NAME
        val listenerSupported = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        if (!listenerSupported || originRules.isEmpty()) {
            if (!listenerSupported) logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_FEATURE_UNAVAILABLE)
            return WebMessageBridgeAttachment(webView = webView)
        }
        val shimFlags = AfirmaShimCompatibilityFlags.fromFeatures(
            shimFeatureResolver.resolve(
                registry = BuiltInSiteProfiles.runtimeRegistry,
                profileId = profileId,
                staBatchEnabled = staBatchEnabled,
                staBatchSourceOrigin = batchRuntime?.sourceOrigin,
            ),
        )
        WebViewCompat.addWebMessageListener(
            webView,
            bridgeName,
            originRules,
        ) { owner, message, sourceOrigin, isMainFrame, replyProxy ->
            if (owner === webView && isCurrent()) {
                receive(message, sourceOrigin, isMainFrame, replyProxy)
            }
        }

        val scriptHandler = runCatching {
            installBridgeScript(webView, originRules, logger) {
                val script = AfirmaJavascriptShim.load(
                    webView.context,
                    miniAppletMode,
                    qaDiagnosticsEnabled,
                    flags = shimFlags,
                    staBatchOrigin = batchRuntime?.sourceOrigin ?: MelillaBatchBridgeAdapter.SOURCE_ORIGIN,
                )
                AfirmaJavascriptShim.forBridgeName(script, bridgeName)
            }
        }.getOrElse { failure ->
            WebViewCompat.removeWebMessageListener(webView, bridgeName)
            throw failure
        }

        return WebMessageBridgeAttachment(
            webView = webView,
            listenerAttached = true,
            scriptHandler = scriptHandler,
            abandonPending = ::abandonAllMiniAppletRequests,
            bridgeName = bridgeName,
        )
    }

    private fun receive(
        message: WebMessageCompat,
        sourceOrigin: android.net.Uri,
        isMainFrame: Boolean,
        replyProxy: JavaScriptReplyProxy,
    ) {
        val rawMessage = message.stringDataOrNull()
        if (rawMessage == null) {
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
            return
        }
        if (receiveMiniAppletShimDiagnostic(rawMessage, sourceOrigin, isMainFrame)) {
            return
        }
        if (receiveBatchDocumentReady(rawMessage, sourceOrigin, isMainFrame)) {
            return
        }

        when (
            val diagnostic = PortalCallbackDiagnosticProtocol.parse(
                rawMessage = rawMessage,
                sourceOrigin = sourceOrigin,
                isMainFrame = isMainFrame,
                expectedProfileId = profileId,
                registry = BuiltInSiteProfiles.runtimeRegistry,
                enabled = qaDiagnosticsEnabled,
            )
        ) {
            is PortalCallbackDiagnosticParseResult.Accepted -> {
                logger.recordPortalCallback(diagnostic.stage.name, sourceOrigin.host.orEmpty())
                return
            }
            PortalCallbackDiagnosticParseResult.Rejected -> {
                logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                return
            }
            PortalCallbackDiagnosticParseResult.NotApplicable -> Unit
        }

        euskadiClientAuthPostBridgeAdapter?.let { adapter ->
            when (
                val postResult = adapter.route(
                    rawMessage = rawMessage,
                    sourceOrigin = sourceOrigin,
                    isMainFrame = isMainFrame,
                    navigationEpoch = currentNavigationEpoch(),
                    currentPageUrl = currentPageUrl(),
                )
            ) {
                is EuskadiClientAuthPostBridgeRouteResult.Accepted -> {
                    val requestId = postResult.request.requestId
                    val reply = EuskadiClientAuthPostReplyChannel(requestId, replyProxy::postMessage)
                    val handler = onEuskadiClientAuthPostRequest
                    if (handler == null) {
                        postResult.request.postBody.fill(0)
                        logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                        reply.settle(EuskadiClientAuthPostSettlementStatus.REJECTED)
                    } else {
                        runCatching { handler(postResult.request, reply) }.onFailure {
                            postResult.request.postBody.fill(0)
                            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                            reply.settle(EuskadiClientAuthPostSettlementStatus.FAILED)
                        }
                    }
                    return
                }
                is EuskadiClientAuthPostBridgeRouteResult.Rejected -> {
                    logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                    postResult.requestId?.let { requestId ->
                        EuskadiClientAuthPostReplyChannel(requestId, replyProxy::postMessage)
                            .settle(EuskadiClientAuthPostSettlementStatus.REJECTED)
                    }
                    return
                }
                EuskadiClientAuthPostBridgeRouteResult.NotApplicable -> Unit
            }
        }

        when (
            val selectionResult = certificateSelectionAdapter(
                rawMessage,
                sourceOrigin,
                isMainFrame,
                currentNavigationEpoch(),
                currentPageUrl(),
            )
        ) {
            is CertificateSelectionBridgeRouteResult.Accepted -> {
                val reply = certificateSelectionReplyRegistry.create(
                    request = selectionResult.request,
                    postMessage = replyProxy::postMessage,
                )
                val handler = onCertificateSelectionRequest
                if (reply == null || handler == null) {
                    reply?.failure(SigningErrorCode.UNSUPPORTED_PROTOCOL)
                    logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                    return
                }
                runCatching { handler(selectionResult.request, reply) }.onFailure {
                    logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                    reply.failure(SigningErrorCode.PROTOCOL_FAILED)
                }
                return
            }
            is CertificateSelectionBridgeRouteResult.Cancelled -> {
                if (certificateSelectionReplyRegistry.abandon(
                        selectionResult.requestId,
                        selectionResult.navigationId,
                    )
                ) {
                    runCatching { onCertificateSelectionCancel(selectionResult.requestId) }
                }
                return
            }
            is CertificateSelectionBridgeRouteResult.Rejected -> {
                logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                selectionResult.requestId?.let { requestId ->
                    CertificateSelectionReplyChannel(
                        requestId = requestId,
                        postMessage = replyProxy::postMessage,
                    ).failure(selectionResult.code)
                }
                return
            }
            CertificateSelectionBridgeRouteResult.NotApplicable -> Unit
        }

        if (staBatchEnabled) {
            val runtime = checkNotNull(batchRuntime)
            val batchConsumer = checkNotNull(onMelillaBatchRequest)
            val isLugoBatch = qaDiagnosticsEnabled && profileId.value == LugoBatchBridgeAdapter.PROFILE_ID &&
                rawMessage.length <= LugoBatchBridgeAdapter.MAX_MESSAGE_CHARS &&
                runCatching { JSONObject(rawMessage).optString("type") == LugoBatchBridgeAdapter.TYPE }
                    .getOrDefault(false)
            fun recordLugoBatch(stage: String, code: SigningErrorCode? = null) {
                if (isLugoBatch) logger.recordMiniAppletBridge(
                    stage = "LUGO_BATCH_$stage",
                    originHost = sourceOrigin.host.orEmpty(),
                    errorCode = code?.name,
                )
            }
            recordLugoBatch("RECEIVED")
            when (
                val batchResult = runtime.adapter.route(
                    rawMessage,
                    sourceOrigin,
                    isMainFrame,
                    currentNavigationEpoch(),
                )
            ) {
                is MelillaBatchBridgeRouteResult.Accepted -> {
                    val reply = melillaBatchReplyRegistry.create(
                        request = batchResult.request,
                        postMessage = replyProxy::postMessage,
                    )
                    if (reply == null) {
                        recordLugoBatch("REJECTED", SigningErrorCode.PROTOCOL_FAILED)
                        runtime.adapter.abandon(batchResult.request.requestId)
                        replyStaBatchFailure(runtime,
                            replyProxy = replyProxy,
                            sourceOrigin = sourceOrigin,
                            isMainFrame = isMainFrame,
                            requestId = batchResult.request.requestId,
                            code = SigningErrorCode.PROTOCOL_FAILED,
                        )
                        logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                        return
                    }
                    runCatching { batchConsumer(batchResult.request, reply) }.onSuccess {
                        recordLugoBatch("ACCEPTED")
                    }.onFailure {
                        recordLugoBatch("REJECTED", SigningErrorCode.PROTOCOL_FAILED)
                        logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                        reply.failure(SigningErrorCode.PROTOCOL_FAILED)
                    }
                    return
                }
                is MelillaBatchBridgeRouteResult.Cancelled -> {
                    val owned = melillaBatchReplyRegistry.abandon(batchResult.requestId)
                    runtime.adapter.abandon(batchResult.requestId)
                    if (owned) {
                        runCatching { onMelillaBatchCancel(batchResult.requestId) }
                    }
                    return
                }
                is MelillaBatchBridgeRouteResult.Rejected -> {
                    recordLugoBatch("REJECTED", batchResult.code)
                    logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                    replyStaBatchFailure(runtime,
                        replyProxy = replyProxy,
                        sourceOrigin = sourceOrigin,
                        isMainFrame = isMainFrame,
                        requestId = batchResult.requestId,
                        code = batchResult.code,
                    )
                    return
                }
                MelillaBatchBridgeRouteResult.NotApplicable -> Unit
            }
        }

        when (
            val directResult = miniAppletAdapter.route(
                rawMessage = rawMessage,
                sourceOrigin = sourceOrigin,
                isMainFrame = isMainFrame,
                navigationEpoch = currentNavigationEpoch(),
                currentPageUrl = currentPageUrl(),
            )
        ) {
            is MiniAppletBridgeRouteResult.Accepted -> {
                logger.recordMiniAppletBridge(
                    stage = "ACCEPTED",
                    originHost = sourceOrigin.host.orEmpty(),
                    algorithm = directResult.request.normalized.algorithm.name,
                    format = directResult.request.normalized.format.name,
                )
                receiveMiniAppletRequest(directResult.request, replyProxy)
                return
            }
            is MiniAppletBridgeRouteResult.Rejected -> {
                logger.recordMiniAppletBridge(
                    stage = "REJECTED",
                    originHost = sourceOrigin.host.orEmpty(),
                    errorCode = directResult.code.name,
                )
                logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                directResult.requestId?.let { requestId ->
                    MiniAppletReplyChannel(
                        requestId = requestId,
                        postMessage = replyProxy::postMessage,
                    ).failure(directResult.code)
                }
                return
            }
            is MiniAppletBridgeRouteResult.Cancelled -> {
                if (replyRegistry.abandon(
                        directResult.requestId,
                        directResult.navigationId,
                    )
                ) {
                    runCatching { onMiniAppletCancel(directResult.requestId) }
                }
                return
            }
            MiniAppletBridgeRouteResult.NotApplicable -> Unit
        }

        when (
            val result = router.route(
                rawMessage = rawMessage,
                sourceOrigin = sourceOrigin,
                isMainFrame = isMainFrame,
                nativeUriOnly = onNativeAfirmaRequest != null,
            )
        ) {
            is WebMessageRouteResult.NativeAccepted -> {
                val outcome = runCatching { onNativeAfirmaRequest?.invoke(result.message) }
                    .getOrNull() ?: NativeAfirmaOutcome.Rejected
                val status = outcome.replyStatus
                val error = ERROR_NATIVE_HANDLER_FAILURE.takeIf { status == WebMessageReplyStatus.REJECTED }
                if (error != null) logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                reply(replyProxy, result.message.requestId, status, error)
            }
            is WebMessageRouteResult.Accepted -> {
                logger.recordAfirmaRequest(result.request)
                val delivered = runCatching { onAfirmaRequest(result.request) }.isSuccess
                val outcome = if (delivered) NativeAfirmaOutcome.Consumed else NativeAfirmaOutcome.Rejected
                val status = outcome.replyStatus
                val error = ERROR_NATIVE_HANDLER_FAILURE.takeIf { status == WebMessageReplyStatus.REJECTED }
                if (error != null) logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                reply(replyProxy, result.requestId, status, error)
            }
            is WebMessageRouteResult.Rejected -> {
                logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
                result.requestId?.let { requestId ->
                    reply(
                        replyProxy = replyProxy,
                        requestId = requestId,
                        status = WebMessageReplyStatus.REJECTED,
                        errorCode = result.errorCode,
                    )
                }
            }
        }
    }

    private fun receiveMiniAppletShimDiagnostic(
        rawMessage: String,
        sourceOrigin: android.net.Uri,
        isMainFrame: Boolean,
    ): Boolean {
        if (!qaDiagnosticsEnabled || rawMessage.length > MAX_SHIM_DIAGNOSTIC_CHARS) {
            return false
        }
        val json = runCatching { JSONObject(rawMessage) }.getOrNull() ?: return false
        if (json.optString(SHIM_DIAGNOSTIC_TYPE_FIELD) != SHIM_DIAGNOSTIC_TYPE) {
            return false
        }
        if (!isMainFrame) {
            logger.recordMiniAppletBridge(
                stage = "SHIM_DIAGNOSTIC_NON_MAIN_FRAME",
                originHost = sourceOrigin.host.orEmpty(),
            )
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
            return true
        }
        if (
            json.length() != SHIM_DIAGNOSTIC_KEYS.size ||
                SHIM_DIAGNOSTIC_KEYS.any { !json.has(it) }
        ) {
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
            return true
        }
        val stage = json.opt(SHIM_DIAGNOSTIC_STAGE_FIELD) as? String
        if (stage !in SHIM_DIAGNOSTIC_STAGES) {
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
            return true
        }
        logger.recordMiniAppletBridge(
            stage = "SHIM_$stage",
            originHost = sourceOrigin.host.orEmpty(),
        )
        return true
    }

    private fun receiveMiniAppletRequest(
        request: MiniAppletBridgeRequest,
        replyProxy: JavaScriptReplyProxy,
    ) {
        if (miniAppletMode != MiniAppletBridgeMode.FUNCTIONAL) {
            request.normalized.close()
            MiniAppletReplyChannel(
                requestId = request.normalized.requestId,
                postMessage = replyProxy::postMessage,
            ).failure(SigningErrorCode.UNSUPPORTED_PROTOCOL)
            return
        }
        val reply = replyRegistry.create(
            requestId = request.normalized.requestId,
            context = request.normalized.context,
            postMessage = replyProxy::postMessage,
        )
        if (reply == null) {
            request.normalized.close()
            MiniAppletReplyChannel(
                requestId = request.normalized.requestId,
                postMessage = replyProxy::postMessage,
            ).failure(SigningErrorCode.PROTOCOL_FAILED)
            return
        }
        val handler = onMiniAppletRequest
        if (handler == null) {
            request.normalized.close()
            reply.failure(SigningErrorCode.UNSUPPORTED_PROTOCOL)
            return
        }
        runCatching { handler(request, reply) }.onFailure {
            request.normalized.close()
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
            reply.failure(SigningErrorCode.PROTOCOL_FAILED)
        }
    }

    @Synchronized
    private fun receiveBatchDocumentReady(
        rawMessage: String,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
    ): Boolean {
        val json = runCatching { JSONObject(rawMessage) }.getOrNull()
            ?: return false
        if (json.optString(DOCUMENT_READY_FIELD) != DOCUMENT_READY_TYPE) return false

        val runtime = batchRuntime
        val accepted = staBatchEnabled &&
            runtime != null &&
            isMainFrame &&
            isExactStaSourceOrigin(sourceOrigin, runtime)
        if (!accepted || json.keys().asSequence().toSet() != DOCUMENT_READY_KEYS) {
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
            return true
        }

        val rawDocumentId = json.opt("documentId") as? String
        val documentId = rawDocumentId
            ?.takeIf { DOCUMENT_UUID_PATTERN.matches(it) }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?.takeIf { it.toString() == rawDocumentId.lowercase() }
        val epoch = currentNavigationEpoch()
        if (documentId == null || epoch < 0L || epoch == Long.MAX_VALUE ||
            currentDocumentId()?.let { it != documentId } == true
        ) {
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
            return true
        }
        if (batchDocumentId != null && batchDocumentId != documentId) {
            runtime.adapter.invalidateDocument(batchDocumentId)
        }
        batchDocumentId = documentId
        batchDocumentEpoch = epoch
        return true
    }

    @Synchronized
    private fun batchCurrentDocumentId(): UUID? {
        val externallyBound = runCatching { currentDocumentId() }.getOrNull()
        if (externallyBound != null) return externallyBound
        return batchDocumentEpoch
            ?.takeIf { it == runCatching { currentNavigationEpoch() }.getOrNull() }
            ?.let { batchDocumentId }
    }

    private fun abandonAllMiniAppletRequests() {
        euskadiClientAuthPostBridgeAdapter?.invalidate()
        certificateSelectionReplyRegistry.abandonAll().forEach { requestId ->
            runCatching { onCertificateSelectionCancel(requestId) }
        }
        batchRuntime?.adapter?.invalidateDocument(batchCurrentDocumentId())
        batchRuntime?.adapter?.abandonAll()
        melillaBatchReplyRegistry.abandonAll().forEach { requestId ->
            runCatching { onMelillaBatchCancel(requestId) }
        }
        batchDocumentId = null
        batchDocumentEpoch = null
        replyRegistry.abandonAll().forEach { requestId ->
            runCatching { onMiniAppletCancel(requestId) }
        }
    }

    private fun isExactStaSourceOrigin(uri: Uri, runtime: StaBatchBridgeRuntime): Boolean =
        uri.scheme == runtime.trustedOrigin.scheme &&
            uri.host == runtime.trustedOrigin.host &&
            uri.port in setOf(-1, runtime.trustedOrigin.port) &&
            uri.encodedUserInfo == null &&
            uri.path.isNullOrEmpty() &&
            uri.query == null &&
            uri.fragment == null

    private fun replyStaBatchFailure(
        runtime: StaBatchBridgeRuntime,
        replyProxy: JavaScriptReplyProxy,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
        requestId: UUID?,
        code: SigningErrorCode,
    ) {
        if (!isMainFrame || requestId == null ||
            !isExactStaSourceOrigin(sourceOrigin, runtime)
        ) {
            return
        }
        MelillaBatchReplyChannel(
            requestId = requestId,
            postMessage = replyProxy::postMessage,
        ).failure(code)
    }

    private fun reply(
        replyProxy: JavaScriptReplyProxy,
        requestId: String,
        status: WebMessageReplyStatus,
        errorCode: String? = null,
    ) {
        runCatching {
            replyProxy.postMessage(
                WebMessageProtocol.replyJson(
                    requestId = requestId,
                    status = status,
                    errorCode = errorCode,
                ),
            )
        }.onFailure {
            logger.recordBrowserEvent(DiagnosticEventCode.WEB_MESSAGE_REJECTED)
        }
    }

    companion object {
        const val BRIDGE_NAME = "JuntaFirmaMobile"
        private const val CANTABRIA_PROFILE_ID = "cantabria-rec-cert-login"
        private const val UGR_PROFILE_ID = "ugr-certificado-login"
        private const val JCCM_PROFILE_ID = "jccm-certificate-login-probe"
        private const val JCCM_REGISTRO_PROFILE_ID = "jccm-registro-generico"
        private const val SEVILLA_ATSE_PROFILE_ID = "sevilla-atse-certificate-login"
        private const val AIREF_PROFILE_ID = "airef-instancia-general"
        private const val CDTI_PROFILE_ID = "cdti-certificate-validation"
        private const val ISCIII_PROFILE_ID = "isciii-certificate-selection"
        private const val VALENCIA_PROFILE_ID = "diputacion-valencia-sede"
        private const val POLICIA_PROFILE_ID = "policia-solicitud-generica"
        private const val GRAN_CANARIA_PROFILE_ID = "gran-canaria-sede-electronica"
        private const val FUERTEVENTURA_PROFILE_ID = "fuerteventura-sede-electronica"
        private const val XUNTA_PROFILE_ID = "xunta-galicia-solicitude-xenerica"
        private const val ACCEDA_PROFILE_ID = "age-acceda"
        private const val AEMET_PROFILE_ID = "aemet-public-solicitud-navigation"
        private const val CANARIAS_PROFILE_ID = "canarias-sede"
        private const val MINECO_PROFILE_ID = "ministerio-economia-instancia-generica"
        private const val BADAJOZ_PROFILE_ID = "diputacion-badajoz-portal"

        // Retained only for step 5b parity tests; removed in step 6.
        internal fun shimCompatibilityFlags(
            profileId: ProfileId,
            profileActive: Boolean,
            melillaBatchEnabled: Boolean,
        ): AfirmaShimCompatibilityFlags = AfirmaShimCompatibilityFlags(
            ugr = profileActive && profileId.value == UGR_PROFILE_ID,
            cantabria = profileActive && profileId.value == CANTABRIA_PROFILE_ID,
            jccm = profileActive && profileId.value == JCCM_PROFILE_ID,
            jccmRegistro = profileActive && profileId.value == JCCM_REGISTRO_PROFILE_ID,
            sevillaAtse = profileActive && profileId.value == SEVILLA_ATSE_PROFILE_ID,
            airef = profileActive && profileId.value == AIREF_PROFILE_ID,
            cdti = profileActive && profileId.value == CDTI_PROFILE_ID,
            policia = profileActive && profileId.value == POLICIA_PROFILE_ID,
            granCanaria = profileActive && profileId.value == GRAN_CANARIA_PROFILE_ID,
            fuerteventura = profileActive && profileId.value == FUERTEVENTURA_PROFILE_ID,
            canarias = profileActive && profileId.value == CANARIAS_PROFILE_ID,
            aemet = profileActive && profileId.value == AEMET_PROFILE_ID,
            mineco = profileActive && profileId.value == MINECO_PROFILE_ID,
            melillaBatch = melillaBatchEnabled && profileId.value != LugoBatchBridgeAdapter.PROFILE_ID && profileId.value != CaibBatchBridgeAdapter.PROFILE_ID,
            lugoBatch = melillaBatchEnabled && profileId.value == LugoBatchBridgeAdapter.PROFILE_ID,
            caibBatch = melillaBatchEnabled && profileId.value == CaibBatchBridgeAdapter.PROFILE_ID,
            isciiiCertificateSelection = profileActive && profileId.value == ISCIII_PROFILE_ID,
            valenciaCertificateSelection = profileActive && profileId.value == VALENCIA_PROFILE_ID,
            xuntaGalicia = profileActive && profileId.value == XUNTA_PROFILE_ID,
            euskadiClientAuthPost = profileActive &&
                profileId.value == EuskadiClientAuthPostBridgeAdapter.PROFILE_ID,
            acceda = profileActive && profileId.value == ACCEDA_PROFILE_ID,
            badajoz = profileActive && profileId.value == BADAJOZ_PROFILE_ID,
        )

        private const val ERROR_NATIVE_HANDLER_FAILURE = "NATIVE_HANDLER_FAILURE"
        private const val DOCUMENT_READY_FIELD = "type"
        private const val DOCUMENT_READY_TYPE = "MINIAPPLET_DOCUMENT_READY"
        private val DOCUMENT_READY_KEYS = setOf("type", "documentId")
        private const val SHIM_DIAGNOSTIC_TYPE = "MINIAPPLET_SHIM_DIAGNOSTIC"
        private const val SHIM_DIAGNOSTIC_TYPE_FIELD = "type"
        private const val SHIM_DIAGNOSTIC_STAGE_FIELD = "stage"
        private const val MAX_SHIM_DIAGNOSTIC_CHARS = 256
        private val SHIM_DIAGNOSTIC_KEYS = setOf(
            SHIM_DIAGNOSTIC_TYPE_FIELD,
            SHIM_DIAGNOSTIC_STAGE_FIELD,
        )
        private val SHIM_DIAGNOSTIC_STAGES = setOf(
            "SCRIPT_INSTALLED",
            "MINIAPPLET_DOMCONTENTLOADED_REWRAP",
            "MINIAPPLET_LOAD_REWRAP",
            "AUTOSCRIPT_REWRAP",
            "SIGN_INTERCEPT_ENTRY",
            "SIGN_INTERCEPT_ACCEPTED",
            "SIGN_MESSAGE_POSTED",
            "BADAJOZ_LATE_REWRAP_STARTED",
            "BADAJOZ_SIGN_HOOK_READY",
            "BADAJOZ_CERT_BUTTON_CLICK",
            "BADAJOZ_PULSAR_SIGN_ENTRY",
            "BADAJOZ_FIRMAR_ENTRY",
            "BADAJOZ_GET_BASE64_ENTRY",
            "BADAJOZ_ECHO_ENTRY",
            "BADAJOZ_FORCE_WS_ENTRY",
        )
        private val DOCUMENT_UUID_PATTERN = Regex(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-" +
                "[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}",
        )
    }
}

private data class StaBatchBridgeRuntime(
    val sourceOrigin: String,
    val trustedOrigin: TrustedOrigin,
    val adapter: StaBatchBridgeAdapterOps,
)

private class StaBatchBridgeAdapterOps(
    val route: (String, Uri, Boolean, Long) -> MelillaBatchBridgeRouteResult,
    val abandon: (UUID?) -> Boolean,
    val invalidateDocument: (UUID?) -> Unit,
    val abandonAll: () -> Unit,
) {
    companion object {
        fun from(adapter: MelillaBatchBridgeAdapter) = StaBatchBridgeAdapterOps(
            route = { raw, origin, mainFrame, epoch ->
                adapter.route(raw, origin, mainFrame, epoch)
            },
            abandon = adapter::abandon,
            invalidateDocument = adapter::invalidateDocument,
            abandonAll = adapter::abandonAll,
        )

        fun from(adapter: ExtremaduraBatchBridgeAdapter) = StaBatchBridgeAdapterOps(
            route = { raw, origin, mainFrame, epoch ->
                adapter.route(raw, origin, mainFrame, epoch)
            },
            abandon = adapter::abandon,
            invalidateDocument = adapter::invalidateDocument,
            abandonAll = adapter::abandonAll,
        )

        fun from(adapter: LaPalmaBatchBridgeAdapter) = StaBatchBridgeAdapterOps(
            route = { raw, origin, mainFrame, epoch ->
                adapter.route(raw, origin, mainFrame, epoch)
            },
            abandon = adapter::abandon,
            invalidateDocument = adapter::invalidateDocument,
            abandonAll = adapter::abandonAll,
        )

        fun from(adapter: HuescaBatchBridgeAdapter) = StaBatchBridgeAdapterOps(
            route = { raw, origin, mainFrame, epoch ->
                adapter.route(raw, origin, mainFrame, epoch)
            },
            abandon = adapter::abandon,
            invalidateDocument = adapter::invalidateDocument,
            abandonAll = adapter::abandonAll,
        )

        fun from(adapter: LugoBatchBridgeAdapter) = StaBatchBridgeAdapterOps(
            route = { raw, origin, mainFrame, epoch ->
                adapter.route(raw, origin, mainFrame, epoch)
            },
            abandon = adapter::abandon,
            invalidateDocument = adapter::invalidateDocument,
            abandonAll = adapter::abandonAll,
        )
        fun from(adapter: CaibBatchBridgeAdapter) = StaBatchBridgeAdapterOps(
            route = { raw, origin, mainFrame, epoch ->
                adapter.route(raw, origin, mainFrame, epoch)
            },
            abandon = adapter::abandon,
            invalidateDocument = adapter::invalidateDocument,
            abandonAll = adapter::abandonAll,
        )
        fun from(adapter: BurgosBatchBridgeAdapter) = StaBatchBridgeAdapterOps(
            route = { raw, origin, mainFrame, epoch ->
                adapter.route(raw, origin, mainFrame, epoch)
            },
            abandon = adapter::abandon,
            invalidateDocument = adapter::invalidateDocument,
            abandonAll = adapter::abandonAll,
        )
    }
}

private fun installBridgeScript(
    webView: WebView,
    originRules: Set<String>,
    logger: SanitizedLogger,
    script: () -> String,
): ScriptHandler? = if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
    WebViewCompat.addDocumentStartJavaScript(webView, script(), originRules)
} else {
    logger.recordBrowserEvent(DiagnosticEventCode.DOCUMENT_START_SCRIPT_UNAVAILABLE)
    null
}

class WebMessageBridgeAttachment internal constructor(
    private val webView: WebView,
    val listenerAttached: Boolean = false,
    private val scriptHandler: ScriptHandler? = null,
    private val abandonPending: () -> Unit = {},
    private val bridgeName: String = WebMessageBridge.BRIDGE_NAME,
    private val children: List<WebMessageBridgeAttachment> = emptyList(),
) : AutoCloseable {
    val documentStartScriptAttached: Boolean
        get() = if (children.isEmpty()) scriptHandler != null else children.all { it.documentStartScriptAttached }

    private var closed = false

    fun abandonMiniAppletRequests() {
        runPopupCleanup(listOf(abandonPending) + children.map { child -> { child.abandonMiniAppletRequests() } })
    }

    override fun close() {
        if (closed) return
        closed = true
        runPopupCleanup(
            listOf<() -> Unit>(
                abandonPending,
                { scriptHandler?.remove() },
                {
                    if (listenerAttached && children.isEmpty()) {
                        WebViewCompat.removeWebMessageListener(webView, bridgeName)
                    }
                },
            ) + children.map { child -> { child.close() } },
        )
    }

    companion object {
        internal fun combine(webView: WebView, attachments: List<WebMessageBridgeAttachment>) =
            WebMessageBridgeAttachment(
                webView = webView,
                listenerAttached = attachments.all { it.listenerAttached },
                children = attachments,
            )
    }
}

internal class MiniAppletReplyRegistry(
    private val currentNavigationEpoch: () -> Long = { 0L },
    private val currentOrigin: () -> TrustedOrigin? = { null },
    private val currentPageUrl: () -> String? = { null },
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
    replayRetention: Duration = DEFAULT_REPLAY_RETENTION,
    maxReplayEntries: Int = MAX_SEEN_REQUESTS,
) {
    private val pending = linkedMapOf<UUID, PendingReply>()
    private val replyTtlNanos = MonotonicSecurityTime.durationNanos(REPLY_TTL)
    private val replayLedger = BoundedReplayLedger<UUID>(
        monotonicNanos = monotonicNanos,
        retention = replayRetention,
        maxEntries = maxReplayEntries,
    )

    @Synchronized
    fun create(
        requestId: UUID,
        context: SigningContext,
        postMessage: (String) -> Unit,
    ): MiniAppletReplyChannel? {
        expireInvalidPending()
        if (pending.isNotEmpty() || replayLedger.contains(requestId)) return null
        val binding = PendingBinding(
            profileId = context.profileId,
            origin = context.origin,
            pageUrl = context.pageUrl,
            navigationId = context.navigationId,
            navigationEpoch = context.navigationEpoch,
            observedAtMonotonicNanos = monotonicNanos(),
        )
        if (!isCurrent(binding) || !replayLedger.recordNew(requestId)) return null
        lateinit var channel: MiniAppletReplyChannel
        channel = MiniAppletReplyChannel(
            requestId = requestId,
            postMessage = postMessage,
            onTerminal = { remove(requestId, channel) },
            canDeliver = { isCurrent(binding) },
        )
        pending[requestId] = PendingReply(binding, channel)
        return channel
    }

    @Synchronized
    fun abandon(requestId: UUID, navigationId: NavigationId): Boolean {
        val pendingReply = pending[requestId]
            ?.takeIf { it.binding.navigationId == navigationId }
            ?: return false
        return pendingReply.channel.abandon()
    }

    fun abandonAll(): List<UUID> {
        val replies = synchronized(this) { pending.toMap() }
        return replies.mapNotNull { (requestId, reply) ->
            requestId.takeIf { reply.channel.abandon() }
        }
    }

    @Synchronized
    private fun remove(requestId: UUID, channel: MiniAppletReplyChannel) {
        if (pending[requestId]?.channel === channel) {
            pending.remove(requestId)
            replayLedger.refresh(requestId)
        }
    }

    private fun expireInvalidPending() {
        pending.values
            .filterNot { isCurrent(it.binding) }
            .forEach { it.channel.abandon() }
    }

    private fun isCurrent(binding: PendingBinding): Boolean = runCatching {
        if (MonotonicSecurityTime.isExpiredOrInvalid(
                binding.observedAtMonotonicNanos,
                replyTtlNanos,
                monotonicNanos(),
            ) ||
            currentNavigationEpoch() != binding.navigationEpoch ||
            currentOrigin() != binding.origin ||
            (binding.pageUrl != null && currentPageUrl() != binding.pageUrl)
        ) return@runCatching false
        BuiltInSiteProfiles.runtimeRegistry.resolveForProfile(
            ProfileId(binding.profileId),
            URI(binding.origin.serialized),
        )?.profile?.profileId?.value == binding.profileId
    }.getOrDefault(false)

    private companion object {
        const val MAX_SEEN_REQUESTS = 64
        val REPLY_TTL: Duration = Duration.ofMinutes(2)
        val DEFAULT_REPLAY_RETENTION: Duration = Duration.ofMinutes(5)
    }

    private data class PendingReply(
        val binding: PendingBinding,
        val channel: MiniAppletReplyChannel,
    )

    private data class PendingBinding(
        val profileId: String,
        val origin: TrustedOrigin,
        val pageUrl: String?,
        val navigationId: NavigationId,
        val navigationEpoch: Long,
        val observedAtMonotonicNanos: Long,
    )
}


internal class MelillaBatchReplyRegistry(
    private val activeProfileId: () -> ProfileId?,
    private val currentNavigationEpoch: () -> Long,
    private val currentOrigin: () -> TrustedOrigin?,
    private val currentDocumentId: () -> UUID?,
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
    private val onTerminal: (UUID) -> Unit = {},
) {
    private val pending = linkedMapOf<UUID, PendingReply>()
    private val replyTtlNanos = MonotonicSecurityTime.durationNanos(REPLY_TTL)

    @Synchronized
    fun create(
        request: MelillaBatchRequest,
        postMessage: (String) -> Unit,
    ): MelillaBatchReplyChannel? {
        expireInvalidPending()
        if (pending.isNotEmpty()) return null
        val binding = PendingBinding(
            profileId = request.profileId.value,
            origin = request.sourceOrigin,
            documentId = request.documentId,
            navigationEpoch = request.navigationEpoch,
            observedAtMonotonicNanos = monotonicNanos(),
        )
        if (!isCurrent(binding)) return null
        lateinit var channel: MelillaBatchReplyChannel
        channel = MelillaBatchReplyChannel(
            requestId = request.requestId,
            postMessage = postMessage,
            onTerminal = {
                remove(request.requestId, channel)
                onTerminal(request.requestId)
            },
            canDeliver = { isCurrent(binding) },
            validationMode = if (request.profileId.value == LugoBatchBridgeAdapter.PROFILE_ID) {
                BatchReplyValidationMode.BASE64_XML
            } else {
                BatchReplyValidationMode.STRICT_JSON
            },
        )
        pending[request.requestId] = PendingReply(binding, channel)
        return channel
    }

    @Synchronized
    fun abandon(requestId: UUID): Boolean =
        pending[requestId]?.channel?.abandon() == true

    fun abandonAll(): List<UUID> {
        val replies = synchronized(this) { pending.toMap() }
        return replies.mapNotNull { (requestId, reply) ->
            requestId.takeIf { reply.channel.abandon() }
        }
    }

    @Synchronized
    private fun remove(requestId: UUID, channel: MelillaBatchReplyChannel) {
        if (pending[requestId]?.channel === channel) {
            pending.remove(requestId)
        }
    }

    private fun expireInvalidPending() {
        pending.values
            .filterNot { isCurrent(it.binding) }
            .forEach { it.channel.abandon() }
    }

    private fun isCurrent(binding: PendingBinding): Boolean = runCatching {
        activeProfileId()?.value == binding.profileId &&
            currentNavigationEpoch() == binding.navigationEpoch &&
            currentOrigin() == binding.origin &&
            currentDocumentId()?.let { it == binding.documentId } != false &&
            !MonotonicSecurityTime.isExpiredOrInvalid(
                binding.observedAtMonotonicNanos,
                replyTtlNanos,
                monotonicNanos(),
            )
    }.getOrDefault(false)

    private data class PendingReply(
        val binding: PendingBinding,
        val channel: MelillaBatchReplyChannel,
    )

    private data class PendingBinding(
        val profileId: String,
        val origin: TrustedOrigin,
        val documentId: UUID,
        val navigationEpoch: Long,
        val observedAtMonotonicNanos: Long,
    )

    private companion object {
        val REPLY_TTL: Duration = Duration.ofMinutes(2)
    }
}

private val NativeAfirmaOutcome.replyStatus: WebMessageReplyStatus
    get() = when (this) {
        NativeAfirmaOutcome.Consumed -> WebMessageReplyStatus.ACCEPTED
        NativeAfirmaOutcome.Duplicate -> WebMessageReplyStatus.DUPLICATE
        else -> WebMessageReplyStatus.REJECTED
    }
