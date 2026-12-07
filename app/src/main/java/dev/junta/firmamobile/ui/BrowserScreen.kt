package dev.junta.firmamobile.ui

import android.net.Uri
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.WebView
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.view.doOnAttach
import dev.junta.firmamobile.browser.BrowserPopupTransport
import dev.junta.firmamobile.browser.PopupOwnerLease
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentController
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackController
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser
import dev.junta.firmamobile.afirma.servlet.AfirmaServletParseResult
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaOperation
import dev.junta.firmamobile.afirma.servlet.PreparedAfirmaOperation
import dev.junta.firmamobile.afirma.servlet.AfirmaDeferredResolver
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalController
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaRequestResolver
import dev.junta.firmamobile.afirma.servlet.AfirmaRelayStore
import dev.junta.firmamobile.afirma.servlet.AfirmaServletTransport
import dev.junta.firmamobile.afirma.servlet.RelayRequestTransport
import dev.junta.firmamobile.afirma.servlet.relayScopeFor
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.BrowserSessionStatePolicy
import dev.junta.firmamobile.browser.BrowserNavigationCallbacks
import dev.junta.firmamobile.browser.BrowserTrustController
import dev.junta.firmamobile.browser.BrowserUrlPolicy
import dev.junta.firmamobile.browser.CarneJovenPreTlsRetryController
import dev.junta.firmamobile.browser.AuthorizedClientAuthTarget
import dev.junta.firmamobile.browser.ClientAuthGrant
import dev.junta.firmamobile.browser.InteractiveClientAuthController
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.browser.InteractiveClientAuthProblem
import dev.junta.firmamobile.browser.ClientCertPreferenceClearRequest
import dev.junta.firmamobile.browser.ClientCertPreferenceClearResult
import dev.junta.firmamobile.browser.recoverClientCertPreferences
import dev.junta.firmamobile.browser.ClientCertPreferenceCoordinator
import dev.junta.firmamobile.browser.CertificateSelectionBridgeRequest
import dev.junta.firmamobile.browser.CertificateSelectionReplyChannel
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.ClientAuthNavigationAuthorizer
import dev.junta.firmamobile.browser.ClientAuthRequestHandler
import dev.junta.firmamobile.browser.ClientAuthWebViewClient
import dev.junta.firmamobile.browser.EuskadiClientAuthPostBridgeAdapter
import dev.junta.firmamobile.browser.JuntaNavigationPolicy
import dev.junta.firmamobile.browser.JuntaWebViewClient
import dev.junta.firmamobile.browser.IfefSessionWarmupController
import dev.junta.firmamobile.browser.MiniAppletBridgeMode
import dev.junta.firmamobile.browser.MiniAppletBridgeRequest
import dev.junta.firmamobile.browser.MelillaBatchBridgeRequest
import dev.junta.firmamobile.browser.MelillaBatchReplyChannel
import dev.junta.firmamobile.browser.NavigationBlockReason
import dev.junta.firmamobile.browser.SensitiveFlowInvalidator
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.browser.WebMessageBridge
import dev.junta.firmamobile.browser.UniversalAfirmaRelayBridge
import dev.junta.firmamobile.browser.NativeAfirmaDocumentGate
import dev.junta.firmamobile.browser.NativeAfirmaAdmission
import dev.junta.firmamobile.browser.NativeAfirmaOutcome
import dev.junta.firmamobile.browser.NativeAfirmaNavigation
import dev.junta.firmamobile.browser.prepareRelayOperation
import dev.junta.firmamobile.browser.ValenciaCertificateSelectionBridgeAdapter
import dev.junta.firmamobile.browser.XuntaCertificateSelectionBridgeAdapter
import dev.junta.firmamobile.browser.WebMessageBridgeAttachment
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ClientAuthPolicy
import dev.junta.firmamobile.profile.ClientAuthTransitionMode
import dev.junta.firmamobile.profile.HttpMethod
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.matchesReturnUrl
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.SiteProfile
import dev.junta.firmamobile.security.SanitizedLogger
import dev.junta.firmamobile.signing.SigningCancelReason
import dev.junta.firmamobile.signing.SigningReplySink
import dev.junta.firmamobile.signing.SigningUiState
import java.util.UUID
import java.net.URI
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.concurrent.atomic.AtomicReference

@Composable
fun BrowserScreen(
    profileId: ProfileId?,
    entryUrl: URI,
    certificateState: CertificateUiState.Unlocked?,
    logger: SanitizedLogger,
    signingState: SigningUiState,
    onMiniAppletRequest: (MiniAppletBridgeRequest, SigningReplySink) -> Unit,
    onMiniAppletCancel: (UUID) -> Unit,
    onConfirmSigning: (UUID) -> Unit,
    onCancelSigning: (SigningCancelReason, UUID?) -> Unit,
    onDismissSigningState: () -> Unit,
    onExitBrowser: () -> Unit,
    onOpenExternal: (Uri) -> Unit,
    onOpenOfficialAutoFirma: (Uri) -> Unit,
    onChangeCertificate: () -> Unit,
    onLockCertificate: () -> Unit,
    onClearSession: () -> Unit,
    clientCertificateIdentityProvider: () -> UnlockedIdentity?,
    clientCertPreferenceCoordinator: ClientCertPreferenceCoordinator,
    onWebViewChanged: (WebView?) -> Unit,
    onNavigationEpochChanged: (Long) -> Unit = {},
    onMelillaBatchRequest: ((MelillaBatchBridgeRequest, MelillaBatchReplyChannel) -> Unit)? = null,
    onMelillaBatchCancel: (UUID) -> Unit = {},
    onShowFileChooser: ((WebView, android.webkit.ValueCallback<Array<Uri>>, android.webkit.WebChromeClient.FileChooserParams) -> Boolean)? = null,
    certificatePanelVisible: Boolean = false,
    mayRetainExternalReturn: () -> Boolean = { false },
    consumeExternalReturn: () -> Boolean = { false },
    popupTransport: BrowserPopupTransport? = null,
    onPopupWindowClose: () -> Unit = onExitBrowser,
    onRelatedClientCertPreferenceClear: (Boolean) -> Unit = {},
    onDocumentDownload: ((WebView, android.content.Intent) -> Boolean)? = null,
    onExternalAppRequest: ((WebView, dev.junta.firmamobile.browser.ExternalAppLink) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val selectedServiceId = profileId
    val currentIdentityProvider by rememberUpdatedState(clientCertificateIdentityProvider)
    val currentMayRetainExternalReturn by rememberUpdatedState(mayRetainExternalReturn)
    val currentConsumeExternalReturn by rememberUpdatedState(consumeExternalReturn)
    val currentSigningState by rememberUpdatedState(signingState)
    val currentExternalAppRequest by rememberUpdatedState(onExternalAppRequest)
    val clientCertPreferenceState by
        clientCertPreferenceCoordinator.state.collectAsState()
    val currentClientCertPreferenceState by rememberUpdatedState(clientCertPreferenceState)
    val webViewCapabilities = remember(context) { WebViewProfileCapabilities.current(context) }
    val siteDataCleaner = remember { SiteDataCleaner() }
    val sessionDataClearLease = remember { BrowserDataClearCompletionLease<ProfileId?>() }
    val globalDataClearLease = remember { BrowserDataClearCompletionLease<WebView>() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val validatedEntryUrl = remember(selectedServiceId, entryUrl) {
        checkNotNull(
            BrowserSessionStatePolicy.validatedEntryUrl(
                registry = BuiltInSiteProfiles.runtimeRegistry,
                profileId = selectedServiceId,
                entryUrl = entryUrl,
            ),
        ) { "Browser entry URL does not belong to the selected profile" }
    }
    val selectedProfile = selectedServiceId?.let(BuiltInSiteProfiles.runtimeRegistry::profile)
    val requiresClientAuthSessionPreparation = requiresFreshJuntaBrowserSession(selectedProfile)
    val trustController = remember(selectedServiceId, validatedEntryUrl) {
        BrowserTrustController(
            urlPolicy = BrowserUrlPolicy(
                registry = BuiltInSiteProfiles.runtimeRegistry,
                selectedProfileId = selectedServiceId,
            ),
            invalidator = SensitiveFlowInvalidator {},
        )
    }
    var effectiveTopLevelProfileId by remember(selectedServiceId, entryUrl) {
        mutableStateOf(
            trustController.navigate(validatedEntryUrl).activeProfileId,
        )
    }
    var desktopSite by remember(selectedServiceId, entryUrl, popupTransport) {
        mutableStateOf(popupTransport?.initialDesktopSite == true)
    }
    val webViewRef = remember { AtomicReference<WebView?>() }
    val bridgeAttachmentLease = remember {
        BrowserOwnedResourceLease<WebView, WebMessageBridgeAttachment>()
    }
    val relayBridgeAttachmentLease = remember {
        BrowserOwnedResourceLease<WebView, AutoCloseable>()
    }
    val normalClientRef = remember { AtomicReference<JuntaWebViewClient?>() }
    val dedicatedClientRef = remember { AtomicReference<ClientAuthWebViewClient?>() }
    val dedicatedWebViewRef = remember { AtomicReference<TrustedJuntaWebView?>() }
    val inPlaceClientAuthHandlerRef = remember { AtomicReference<ClientAuthRequestHandler?>() }
    val preconfirmedInPlaceClientAuthRef = remember {
        AtomicReference<AuthorizedClientAuthTarget?>()
    }
    val pendingNormalUrl = remember { AtomicReference<String?>() }
    val pendingClientAuthPostBody = remember { AtomicReference<ByteArray?>() }
    val navigationEpoch = remember { mutableLongStateOf(0L) }
    var activePopup by remember(selectedServiceId, entryUrl) { mutableStateOf<BrowserPopupState?>(null) }
    var popupClearingCertificatePreferences by remember { mutableStateOf<UUID?>(null) }
    val popupLease = remember(selectedServiceId, entryUrl) {
        PopupOwnerLease<WebView>({ owner, epoch -> webViewRef.get() === owner && navigationEpoch.longValue == epoch })
    }
    fun closePopup(token: UUID? = activePopup?.token, restoreOwner: Boolean = true) {
        val popup = activePopup?.takeIf { it.token == token } ?: return
        activePopup = null
        popupLease.release(popup.token)
        popup.transport.cancel()
        setBrowserPopupOwnerVisibility(webViewRef.get(), popupOpen = false)
        if (restoreOwner) {
            onWebViewChanged(webViewRef.get())
            onNavigationEpochChanged(navigationEpoch.longValue)
        }
    }
    LaunchedEffect(activePopup?.token, activePopup?.requiresConfirmation) {
        // A pending native dialog leaves its parent visible; only an approved child takes over.
        setBrowserPopupOwnerVisibility(webViewRef.get(), popupOpen = activePopup?.requiresConfirmation == false)
    }
    LaunchedEffect(activePopup?.token) {
        val token = activePopup?.token ?: return@LaunchedEffect
        delay(15_000)
        activePopup?.takeIf { it.token == token && !it.transport.attached }?.let { closePopup(it.token) }
    }
    DisposableEffect(popupLease) {
        onDispose { closePopup(restoreOwner = false); popupLease.invalidate() }
    }

    val ifefWarmupController = remember {
        IfefSessionWarmupController(
            scheduleTimeout = { action -> mainHandler.postDelayed(action, WARMUP_TIMEOUT_MS) },
            loadTarget = { target -> webViewRef.get()?.loadUrl(target) },
        )
    }
    val navigationPolicy = remember(selectedServiceId) {
        JuntaNavigationPolicy(selectedServiceId)
    }
    val clientAuthAuthorizer = remember(selectedServiceId) {
        ClientAuthNavigationAuthorizer(BuiltInSiteProfiles.runtimeRegistry)
    }
    val carneJovenPreTlsRetryController = remember(selectedServiceId) {
        CarneJovenPreTlsRetryController()
    }
    val clientAuthClearRequest = remember(selectedServiceId) {
        AtomicReference<ClientCertPreferenceClearRequest?>()
    }
    var clientAuthPreparing by remember(selectedServiceId) {
        mutableStateOf(requiresClientAuthSessionPreparation)
    }
    var preserveWebViewDuringClientAuthClear by remember { mutableStateOf(false) }
    var clientAuthGrant by remember { mutableStateOf<ClientAuthGrant?>(null) }
    var pendingClientAuthTarget by remember {
        mutableStateOf<AuthorizedClientAuthTarget?>(null)
    }
    var pendingClientAuthTargetEpoch by remember { mutableLongStateOf(-1L) }
    var pendingInPlaceClientAuth by remember {
        mutableStateOf<PendingInPlaceClientAuthChallenge?>(null)
    }
    var pendingRequest by remember { mutableStateOf<AfirmaRequest?>(null) }
    var pendingCertificateSelection by remember {
        mutableStateOf<PendingCertificateSelection?>(null)
    }
    var blockedReason by remember { mutableStateOf<NavigationBlockReason?>(null) }
    var browserError by remember { mutableStateOf<BrowserErrorCode?>(null) }
    var compatibilityError by remember { mutableStateOf(false) }
    var siteClearResult by remember { mutableStateOf<SiteClearResult?>(null) }
    var globalClearResult by remember { mutableStateOf<Boolean?>(null) }
    var currentUrl by remember(profileId, entryUrl) {
        mutableStateOf(validatedEntryUrl)
    }
    var pageLoading by remember { mutableStateOf(false) }
    var webViewRecreationEpoch by remember { mutableIntStateOf(0) }
    val nativeAfirmaScope = rememberCoroutineScope()
    // An admitted external afirma request owns signing until it ends; portal operations wait (ADR 0006).
    val signingAdmission = remember(context) {
        (context.applicationContext as? dev.junta.firmamobile.JuntaFirmaApplication)?.signingAdmission
    }
    val externalAfirmaActive = { signingAdmission?.externalActive == true }
    val nativeConsentSource = remember { AtomicReference<NativeAfirmaAdmission.Reservation<WebView>?>() }
    val nativeRetrievalSource = remember { AtomicReference<NativeAfirmaAdmission.Reservation<WebView>?>() }
    fun ownsNativeDocument(source: NativeAfirmaAdmission.Reservation<WebView>): Boolean {
        val sameOwner = webViewRef.get() === source.owner && normalClientRef.get() != null
        return sameOwner && navigationEpoch.longValue == source.epoch && source.owner.url == source.page
    }
    fun nativeBarrierClear(): Boolean =
        clientAuthGrant == null && !clientAuthPreparing &&
            clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE

    var nativeAfirmaPrompt by remember(selectedServiceId, validatedEntryUrl) { mutableStateOf<AfirmaConsentPrompt?>(null) }
    var nativeFallbackPrompt by remember(selectedServiceId, validatedEntryUrl) { mutableStateOf<AfirmaFallbackPrompt?>(null) }
    val nativeFallback = remember(selectedServiceId, validatedEntryUrl) {
        AfirmaFallbackController<WebView>(
            isCurrent = { owner, epoch -> webViewRef.get() === owner && navigationEpoch.longValue == epoch },
            canRespond = {
                activePopup == null && !externalAfirmaActive() && nativeBarrierClear() &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            },
            onPrompt = { nativeFallbackPrompt = it },
        )
    }
    LaunchedEffect(nativeFallback, nativeFallbackPrompt?.token) {
        while (nativeFallbackPrompt != null) { delay(1_000); nativeFallback.tick() }
    }
    val nativeAfirma = remember(selectedServiceId, validatedEntryUrl) {
        AfirmaConsentController<WebView>(
            scope = nativeAfirmaScope,
            isCurrent = { owner, epoch ->
                nativeConsentSource.get()?.let {
                    it.owner === owner && it.epoch == epoch && ownsNativeDocument(it)
                } == true
            },
            identityProvider = { currentIdentityProvider() },
            canRespond = {
                activePopup == null && !externalAfirmaActive() && nativeBarrierClear() &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            },
            onPrompt = { nativeAfirmaPrompt = it },
        )
    }
    LaunchedEffect(nativeAfirma, certificateState, certificatePanelVisible) { nativeAfirma.refreshIdentity() }
    DisposableEffect(nativeAfirma, nativeFallback) {
        onDispose { nativeAfirma.close(); nativeFallback.invalidate() }
    }
    LaunchedEffect(nativeAfirma, nativeAfirmaPrompt?.token, nativeAfirmaPrompt?.phase) {
        while (nativeAfirmaPrompt != null && nativeAfirmaPrompt?.phase != AfirmaConsentPhase.FINISHED) {
            delay(1_000)
            nativeAfirma.tick()
        }
    }
    var interactivePrompt by remember { mutableStateOf<InteractiveClientAuthPrompt?>(null) }
    var interactiveProblem by remember { mutableStateOf<InteractiveClientAuthProblem?>(null) }
    var preserveInteractiveWebViewDuringClear by remember { mutableStateOf(false) }
    val interactiveClientAuth = remember(selectedServiceId, validatedEntryUrl, clientCertPreferenceCoordinator) {
        InteractiveClientAuthController<WebView>(
            isCurrent = { owner, epoch -> webViewRef.get() === owner && navigationEpoch.longValue == epoch },
            identityProvider = { currentIdentityProvider() },
            canRespond = {
                activePopup == null && !externalAfirmaActive() &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
            },
            clearClientCertPreferences = {
                onRelatedClientCertPreferenceClear(true)
                preserveInteractiveWebViewDuringClear = true
                clientCertPreferenceCoordinator.requestClear { _, result ->
                    mainHandler.post {
                        preserveInteractiveWebViewDuringClear = false
                        onRelatedClientCertPreferenceClear(false)
                        if (result == ClientCertPreferenceClearResult.FAILED) {
                            browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                        }
                    }
                }
            },
            onPrompt = { interactivePrompt = it },
            onProblem = { interactiveProblem = it },
        ).also { controller ->
            val app = context.applicationContext as? dev.junta.firmamobile.JuntaFirmaApplication
            app?.let {
                controller.bindCertificateSession(it.certificateSession) { revoke ->
                    if (android.os.Looper.myLooper() == mainHandler.looper) revoke()
                    else mainHandler.post { revoke() }
                }
            }
        }
    }
    LaunchedEffect(certificateState, certificatePanelVisible) {
        interactiveClientAuth.refreshIdentity()
    }
    LaunchedEffect(clientCertPreferenceState) {
        if (clientCertPreferenceState != ClientCertPreferenceBarrierState.IDLE) {
            interactiveClientAuth.revokeDownloadLease()
        }
        // Another process-scoped clear may supersede this callback. Once the
        // platform settles, an old preservation flag cannot escape its barrier.
        if (clientCertPreferenceState != ClientCertPreferenceBarrierState.CLEARING) {
            popupClearingCertificatePreferences = null
            preserveInteractiveWebViewDuringClear = false
        }
    }
    val clientCertPreferenceBlocked =
        !preserveWebViewDuringClientAuthClear && !preserveInteractiveWebViewDuringClear &&
            activePopup == null && popupClearingCertificatePreferences == null &&
            (clientCertPreferenceState != ClientCertPreferenceBarrierState.IDLE || clientAuthPreparing)

    val nativeAdmission = remember { NativeAfirmaAdmission<WebView>() }
    val nativeDocumentGate = remember { NativeAfirmaDocumentGate<WebView>() }
    val nativePreparationJob = remember { AtomicReference<Job?>() }

    fun cancelNativePreparation() {
        nativePreparationJob.getAndSet(null)?.cancel()
        nativeAdmission.cancelPreparation()
    }

    fun operationState(
        retrievalPending: Boolean = false,
        preparing: Boolean = nativeAdmission.isPreparing,
    ): BrowserOperationState = BrowserOperationState(
        setOfNotNull(
            BrowserOperation.EXTERNAL_AFIRMA.takeIf { externalAfirmaActive() },
            BrowserOperation.POPUP.takeIf { activePopup != null },
            BrowserOperation.CERTIFICATE_PANEL.takeIf { certificatePanelVisible },
            BrowserOperation.IN_PLACE_CLIENT_AUTH.takeIf { pendingInPlaceClientAuth != null },
            BrowserOperation.CLIENT_AUTH_TARGET.takeIf { pendingClientAuthTarget != null },
            BrowserOperation.CERTIFICATE_SELECTION.takeIf { pendingCertificateSelection != null },
            BrowserOperation.LEGACY_AFIRMA.takeIf { pendingRequest != null },
            BrowserOperation.INTERACTIVE_CLIENT_AUTH.takeIf { interactivePrompt != null },
            BrowserOperation.NATIVE_PREPARING.takeIf { preparing },
            BrowserOperation.NATIVE_AFIRMA.takeIf { nativeAfirma.hasPending },
            BrowserOperation.NATIVE_FALLBACK.takeIf { nativeFallback.hasPending },
            BrowserOperation.RETRIEVAL.takeIf { retrievalPending },
            BrowserOperation.CLIENT_AUTH_PREPARATION.takeIf { clientAuthPreparing },
            BrowserOperation.CLIENT_AUTH_GRANT.takeIf { clientAuthGrant != null },
            BrowserOperation.SIGNING.takeIf { currentSigningState !is SigningUiState.Idle },
            BrowserOperation.CLIENT_CERT_PREFERENCES.takeIf {
                clientCertPreferenceCoordinator.state.value != ClientCertPreferenceBarrierState.IDLE
            },
        ),
    )

    var nativeRetrievalPrompt by remember(selectedServiceId, validatedEntryUrl) { mutableStateOf<AfirmaRetrievalPrompt?>(null) }
    val afirmaRelayStore = remember { AfirmaRelayStore() }
    val nativeRetrieval = remember(selectedServiceId, validatedEntryUrl, nativeAfirma) {
        AfirmaRetrievalController<WebView>(
            scope = nativeAfirmaScope,
            resolver = AfirmaRequestResolver { request ->
                val source = checkNotNull(nativeRetrievalSource.get())
                val scope = AfirmaRelayStore.Scope(source.epoch, source.origin)
                check(ownsNativeDocument(source))
                AfirmaDeferredResolver(
                    transport = RelayRequestTransport(afirmaRelayStore, scope, AfirmaServletTransport()),
                    operationFactory = { invocation ->
                        check(ownsNativeDocument(source) && nativeBarrierClear())
                        check(nativeAdmission.claimResponse(source, invocation.sessionId))
                        prepareRelayOperation(afirmaRelayStore, scope, invocation)
                    },
                ).resolve(request)
            },
            isCurrent = { owner, epoch ->
                nativeRetrievalSource.get()?.let {
                    it.owner === owner && it.epoch == epoch && ownsNativeDocument(it)
                } == true
            },
            canRespond = {
                activePopup == null && !externalAfirmaActive() && nativeBarrierClear() &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            },
            onPrompt = { nativeRetrievalPrompt = it },
            onPrepared = { owner, epoch, operation ->
                val busy = operationState().blocks(BrowserAdmission.PREPARED_NATIVE_REQUEST)
                val source = nativeRetrievalSource.get()
                if (busy || source == null || !ownsNativeDocument(source)) {
                    operation.close()
                    false
                } else {
                    nativeConsentSource.set(source)
                    val accepted = nativeAfirma.offer(owner, epoch, operation)
                    if (!accepted) nativeConsentSource.compareAndSet(source, null)
                    accepted
                }
            },
        )
    }
    DisposableEffect(nativeRetrieval) { onDispose { nativeRetrieval.close() } }
    DisposableEffect(afirmaRelayStore) {
        onDispose { afirmaRelayStore.close() }
    }
    LaunchedEffect(nativeRetrieval, nativeRetrievalPrompt?.token, nativeRetrievalPrompt?.loading) {
        while (nativeRetrievalPrompt?.loading == true) { delay(1_000); nativeRetrieval.tick() }
    }

    fun confirmScriptedPopup(token: UUID) {
        val popup = activePopup?.takeIf { it.token == token && it.requiresConfirmation } ?: return
        val owner = webViewRef.get()
        // The native dialog owns window focus while the underlying WebView remains visible.
        val foreground = owner?.isShown == true &&
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (!foreground || operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.POPUP_CONFIRMATION) ||
            !popupLease.confirm(token)
        ) {
            closePopup(token)
            return
        }
        activePopup = BrowserPopupState(popup.token, popup.entryOrigin, popup.transport)
    }

    fun nativeDocumentCurrent(owner: WebView, epoch: Long, page: String): Boolean =
        owner === webViewRef.get() && normalClientRef.get() != null &&
            navigationEpoch.longValue == epoch && owner.url == page

    fun nativeSourceCurrent(owner: WebView, epoch: Long, page: String): Boolean =
        nativeDocumentCurrent(owner, epoch, page) &&
            owner.hasWindowFocus() && owner.isShown && browserError == null &&
            nativeBarrierClear() && !certificatePanelVisible &&
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    fun prepareNativeAfirma(
        token: NativeAfirmaAdmission.Reservation<WebView>,
        page: String,
        invocation: dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocation,
    ): NativeAfirmaOutcome {
        val owner = token.owner
        val epoch = token.epoch
        var outcome = NativeAfirmaOutcome.Rejected
        // Relay registration and native operation creation do not suspend. The
        // undispatched job therefore returns the actual synchronous handoff ACK.
        nativeAfirmaScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val job = checkNotNull(coroutineContext[Job])
            nativePreparationJob.set(job)
            var operation: PreparedAfirmaOperation? = null
            var accepted = false
            try {
                coroutineContext.ensureActive()
                operation = try {
                    prepareRelayOperation(afirmaRelayStore, AfirmaRelayStore.Scope(epoch, token.origin), invocation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                coroutineContext.ensureActive()
                val current = nativeAdmission.owns(token) && nativeSourceCurrent(owner, epoch, page) &&
                    !operationState(nativeRetrieval.hasPending, preparing = false)
                        .blocks(BrowserAdmission.NATIVE_REQUEST)
                if (current) {
                    accepted = if (operation == null) {
                        nativeFallback.offer(owner, epoch, null, NATIVE_OPERATION_UNAVAILABLE)
                    } else {
                        nativeConsentSource.set(token)
                        coroutineContext.ensureActive()
                        nativeAfirma.offer(owner, epoch, checkNotNull(operation))
                    }
                    if (accepted) outcome = NativeAfirmaOutcome.Consumed
                }
            } finally {
                try {
                    if (!accepted) {
                        nativeConsentSource.compareAndSet(token, null)
                        withContext(NonCancellable) {
                            operation?.close() ?: invocation.close()
                        }
                    }
                } finally {
                    if (accepted || nativeAfirma.hasPending || nativeFallback.hasPending) {
                        nativeAdmission.release(token)
                    } else {
                        nativeAdmission.rollback(token)
                    }
                    nativePreparationJob.compareAndSet(job, null)
                }
            }
        }
        return outcome
    }

    fun admitParsedNative(
        token: NativeAfirmaAdmission.Reservation<WebView>,
        uri: String,
        page: String,
        parsed: AfirmaServletParseResult,
    ): NativeAfirmaOutcome {
        val officialFallback = parsed is AfirmaServletParseResult.Invalid &&
            navigationPolicy.decide(uri, page) is dev.junta.firmamobile.browser.NavigationDecision.OpenOfficialAutoFirma
        val transaction = when (parsed) {
            is AfirmaServletParseResult.Accepted -> parsed.invocation.sessionId
            is AfirmaServletParseResult.Deferred -> parsed.invocation.expectedResponseId
            else -> null
        }
        val result = nativeAdmission.reserve(
            token, uri, transaction,
            eligible = parsed !is AfirmaServletParseResult.Invalid || officialFallback,
            busy = operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.NATIVE_REQUEST),
        )
        return when {
            result != NativeAfirmaOutcome.Consumed -> {
                when (parsed) {
                    is AfirmaServletParseResult.Accepted -> parsed.invocation.close()
                    is AfirmaServletParseResult.Deferred -> parsed.invocation.close()
                    else -> Unit
                }
                result
            }
            parsed is AfirmaServletParseResult.Accepted -> prepareNativeAfirma(token, page, parsed.invocation)
            else -> try {
                val accepted = when (parsed) {
                    is AfirmaServletParseResult.Deferred -> {
                        nativeRetrievalSource.set(token)
                        nativeRetrieval.offer(token.owner, token.epoch, parsed.invocation)
                    }
                    is AfirmaServletParseResult.Unsupported ->
                        nativeFallback.offer(token.owner, token.epoch, uri, parsed.reason)
                    is AfirmaServletParseResult.Invalid ->
                        nativeFallback.offer(token.owner, token.epoch, uri, parsed.reason)
                    else -> false
                }
                if (!accepted) {
                    nativeRetrievalSource.compareAndSet(token, null)
                    nativeAdmission.rollback(token)
                    NativeAfirmaOutcome.Rejected
                } else NativeAfirmaOutcome.Consumed
            } finally {
                nativeAdmission.release(token)
            }
        }
    }

    fun offerNativeAfirma(owner: WebView, rawUri: String, page: String): NativeAfirmaOutcome {
        val uri = NativeAfirmaNavigation.extract(rawUri)
        val epoch = navigationEpoch.longValue
        val relayScope = relayScopeFor(epoch, page)
        if (!NativeAfirmaNavigation.recognizes(rawUri)) return NativeAfirmaOutcome.NotApplicable
        return if (uri == null || relayScope == null || !nativeDocumentCurrent(owner, epoch, page)) {
            NativeAfirmaOutcome.Rejected
        } else {
            val token = NativeAfirmaAdmission.Reservation(owner, epoch, relayScope.pageOrigin, page)
            when {
                nativeAdmission.isDuplicate(token, uri) -> NativeAfirmaOutcome.Duplicate
                !nativeSourceCurrent(owner, epoch, page) -> NativeAfirmaOutcome.Rejected
                else -> admitParsedNative(token, uri, page, AfirmaServletInvocationParser.parse(uri, page))
            }
        }
    }

    fun advanceNavigationEpoch(nextUrl: String? = null) {
        nativeDocumentGate.invalidate()
        closePopup()
        nativeRetrieval.invalidate()
        nativeAfirma.invalidate()
        nativeFallback.invalidate()
        check(navigationEpoch.longValue != Long.MAX_VALUE)
        interactiveClientAuth.onNavigation(
            webViewRef.get(), navigationEpoch.longValue, navigationEpoch.longValue + 1, nextUrl,
        )
        bridgeAttachmentLease.current()?.abandonMiniAppletRequests()
        cancelNativePreparation()
        nativeAdmission.clear()
        nativeConsentSource.set(null)
        nativeRetrievalSource.set(null)
        val retiredEpoch = navigationEpoch.longValue
        afirmaRelayStore.invalidate(retiredEpoch)
        navigationEpoch.longValue++
        onNavigationEpochChanged(navigationEpoch.longValue)
    }

    fun cancelPendingCertificateSelection(code: dev.junta.firmamobile.signing.SigningErrorCode) {
        pendingCertificateSelection?.reply?.failure(code)
        pendingCertificateSelection = null
    }

    fun prepareCertificateSelection(
        request: CertificateSelectionBridgeRequest,
        reply: CertificateSelectionReplyChannel,
    ) {
        if (pendingCertificateSelection != null ||
            request.context.profileId != selectedServiceId?.value ||
            request.context.navigationEpoch != navigationEpoch.longValue
        ) {
            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.PROTOCOL_FAILED)
            return
        }
        val identity = clientCertificateIdentityProvider()
        if (identity == null) {
            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED)
            return
        }
        if (!certificateEligibleForSelection(request.context.profileId, identity.certificate)) {
            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.PROTOCOL_FAILED)
            return
        }
        val fingerprint = certificateSelectionFingerprint(identity)
        if (fingerprint == null) {
            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.PROTOCOL_FAILED)
            return
        }
        pendingCertificateSelection = PendingCertificateSelection(
            request = request,
            reply = reply,
            certificateFingerprint = fingerprint,
            certificateOwner = identity.summary.ownerName,
        )
    }

    fun cancelClientAuthClearCallback() {
        clientAuthClearRequest.getAndSet(null)?.let(
            clientCertPreferenceCoordinator::cancelCallback,
        )
        clientAuthPreparing = false
    }

    fun requestProcessClientCertPreferenceClear() {
        // A generic-choice revocation already owns an in-flight process clear.
        if (!preserveInteractiveWebViewDuringClear) {
            // Closing an unprofiled child also revokes process-wide choices.
            // Notify the retained parent BEFORE the barrier enters CLEARING;
            // otherwise it interprets this as an unrelated reset and rebuilds
            // its original WebView, losing the form we deliberately retained.
            onRelatedClientCertPreferenceClear(true)
            clientCertPreferenceCoordinator.requestClear { _, _ ->
                mainHandler.post { onRelatedClientCertPreferenceClear(false) }
            }
        }
    }

    fun cancelPendingInPlaceClientAuth() {
        pendingInPlaceClientAuth?.request?.ignore()
        pendingInPlaceClientAuth = null
    }

    fun abandonClientAuth() {
        interactiveClientAuth.cancelPending()
        interactiveClientAuth.revokeCachedChoice()
        carneJovenPreTlsRetryController.reset()
        cancelClientAuthClearCallback()
        preserveWebViewDuringClientAuthClear = false
        preconfirmedInPlaceClientAuthRef.set(null)
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        pendingClientAuthTarget = null
        cancelPendingInPlaceClientAuth()
        clientAuthGrant = null
        inPlaceClientAuthHandlerRef.getAndSet(null)?.abandon()
        val dedicatedClient = dedicatedClientRef.getAndSet(null)
        dedicatedWebViewRef.set(null)
        clientAuthAuthorizer.invalidate()
        if (dedicatedClient != null) {
            dedicatedClient.abandon()
        } else {
            requestProcessClientCertPreferenceClear()
        }
    }

    fun recoverClientAuthPreparationFailure(requestAnotherClear: Boolean) {
        carneJovenPreTlsRetryController.reset()
        cancelClientAuthClearCallback()
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        pendingClientAuthTarget = null
        clientAuthGrant = null
        val dedicatedClient = dedicatedClientRef.getAndSet(null)
        dedicatedWebViewRef.set(null)
        clientAuthAuthorizer.invalidate()
        if (dedicatedClient != null) {
            dedicatedClient.abandon()
        } else if (requestAnotherClear) {
            requestProcessClientCertPreferenceClear()
        }
        pendingNormalUrl.set(validatedEntryUrl)
        bridgeAttachmentLease.close()
        relayBridgeAttachmentLease.close()
        advanceNavigationEpoch()
        onCancelSigning(SigningCancelReason.NAVIGATION, null)
        browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
        pageLoading = false
        webViewRecreationEpoch++
    }

    fun finishConfirmedInPlaceClientAuthAfterNavigation(handler: ClientAuthRequestHandler) {
        if (!inPlaceClientAuthHandlerRef.compareAndSet(handler, null)) return
        if (!handler.delegatePreferenceCleanup()) {
            handler.abandon()
            return
        }
        preserveWebViewDuringClientAuthClear = true
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.post {
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                preserveWebViewDuringClientAuthClear = false
                if (result == ClientCertPreferenceClearResult.FAILED) {
                    browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                    pageLoading = false
                }
            }
        }
        clientAuthClearRequest.set(request)
    }

    fun beginConfirmedInPlaceClientAuthPreparation(
        authorized: AuthorizedClientAuthTarget,
    ) {
        cancelClientAuthClearCallback()
        val webView = webViewRef.get()
        val client = normalClientRef.get()
        if (webView == null || client == null) {
            recoverClientAuthPreparationFailure(requestAnotherClear = true)
            return
        }
        browserError = null
        pageLoading = true
        clientAuthPreparing = true
        preserveWebViewDuringClientAuthClear = true
        webView.isEnabled = false
        val expectedEpoch = navigationEpoch.longValue
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.post {
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                clientAuthPreparing = false
                preserveWebViewDuringClientAuthClear = false
                if (webViewRef.get() === webView) webView.isEnabled = true
                when (result) {
                    ClientCertPreferenceClearResult.CLEARED -> {
                        val stillOwned = webViewRef.get() === webView && normalClientRef.get() === client
                        if (!stillOwned ||
                            authorized.profileId != effectiveTopLevelProfileId ||
                            expectedEpoch != navigationEpoch.longValue ||
                            authorized.isExpiredOrInvalid() ||
                            !client.armConfirmedInPlaceClientAuth(authorized, navigationEpoch.longValue)
                        ) {
                            recoverClientAuthPreparationFailure(requestAnotherClear = true)
                            return@post
                        }
                        preconfirmedInPlaceClientAuthRef.set(authorized)
                        webView.loadUrl(authorized.source.toASCIIString())
                    }

                    ClientCertPreferenceClearResult.FAILED,
                    ClientCertPreferenceClearResult.SUPERSEDED,
                    -> {
                        recoverClientAuthPreparationFailure(requestAnotherClear = false)
                    }
                }
            }
        }
        clientAuthClearRequest.set(request)
    }

    fun beginClientAuthPreparation(grant: ClientAuthGrant) {
        cancelClientAuthClearCallback()
        clientAuthGrant = null
        browserError = null
        pageLoading = true
        clientAuthPreparing = true
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.post {
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                clientAuthPreparing = false
                when (result) {
                    ClientCertPreferenceClearResult.CLEARED -> {
                        if (grant.authorized.profileId != effectiveTopLevelProfileId ||
                            grant.navigationEpoch != navigationEpoch.longValue ||
                            grant.authorized.isExpiredOrInvalid()
                        ) {
                            recoverClientAuthPreparationFailure(requestAnotherClear = true)
                            return@post
                        }
                        clientAuthGrant = grant
                    }

                    ClientCertPreferenceClearResult.FAILED,
                    ClientCertPreferenceClearResult.SUPERSEDED,
                    -> {
                        recoverClientAuthPreparationFailure(requestAnotherClear = false)
                    }
                }
            }
        }
        clientAuthClearRequest.set(request)
    }

    fun retryProcessClientCertClear() {
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.post {
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                clientAuthPreparing = false
                when (result) {
                    ClientCertPreferenceClearResult.CLEARED -> {
                        browserError = null
                        pageLoading =
                            clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
                        if (pageLoading) webViewRecreationEpoch++
                    }

                    ClientCertPreferenceClearResult.FAILED -> {
                        browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                        pageLoading = false
                    }

                    ClientCertPreferenceClearResult.SUPERSEDED -> {
                        // Only the replacement can settle the process barrier.
                        // Release our local lease; the barrier drives creation and Retry.
                        pageLoading = false
                    }
                }
            }
        }
        clientAuthClearRequest.set(request)
    }

    fun beginClientCertPreferenceRecovery() {
        carneJovenPreTlsRetryController.reset()
        cancelClientAuthClearCallback()
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        pendingClientAuthTarget = null
        cancelPendingInPlaceClientAuth()
        clientAuthGrant = null
        pendingNormalUrl.set(validatedEntryUrl)
        browserError = null
        pageLoading = true
        clientAuthPreparing = true
        sessionDataClearLease.invalidate()
        val profile = selectedProfile
        val prepareSession: (((Boolean) -> Unit) -> Unit)? = if (profile?.clientAuthPolicy == null) {
            null
        } else {
            { prepared ->
                val sessionClearRequest = sessionDataClearLease.begin(selectedServiceId)
                siteDataCleaner.clearProfileSession(profile, webViewCapabilities) { sessionCleared ->
                    mainHandler.post {
                        if (!sessionDataClearLease.consume(sessionClearRequest)) return@post
                        siteClearResult = sessionCleared
                        prepared(sessionCleared != SiteClearResult.FAILED)
                    }
                }
            }
        }
        recoverClientCertPreferences(
            prepareProfileSession = prepareSession,
            clearPreferences = ::retryProcessClientCertClear,
            onPreparationFailure = {
                clientAuthPreparing = false
                browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                pageLoading = false
            },
        )
    }

    LaunchedEffect(selectedServiceId, requiresClientAuthSessionPreparation) {
        if (requiresClientAuthSessionPreparation) beginClientCertPreferenceRecovery()
    }

    fun offerReviewedNative(rawUri: String, origin: String): NativeAfirmaOutcome {
        val owner = webViewRef.get()
        val page = owner?.url
        val profileActive = selectedServiceId != null && effectiveTopLevelProfileId == selectedServiceId
        val matchingOrigin = page?.let { relayScopeFor(navigationEpoch.longValue, it)?.pageOrigin } ==
            origin
        val reviewedSource = profileActive && matchingOrigin
        return if (reviewedSource && owner != null && page != null) offerNativeAfirma(owner, rawUri, page)
        else NativeAfirmaOutcome.Rejected
    }
    // The broadest local ownership check, shared so an external afirma delivery is refused while any of it holds.
    val portalBusyNow: () -> Boolean = {
        operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.EXTERNAL_AFIRMA)
    }
    val portalBusy = rememberUpdatedState(portalBusyNow)
    val nativeSlotBusy = {
        operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.NATIVE_SLOT)
    }
    DisposableEffect(signingAdmission) {
        val owner = Any()
        val provider = { portalBusy.value() }
        signingAdmission?.registerPortal(owner, provider)
        onDispose { signingAdmission?.unregisterPortal(owner, provider) }
    }
    val callbacks = remember(
        selectedServiceId,
        entryUrl,
        onOpenExternal,
        onCancelSigning,
        onWebViewChanged,
        clientCertPreferenceCoordinator,
    ) {
        object : BrowserNavigationCallbacks {
            override fun openExternal(uri: Uri) {
                pendingClientAuthTarget = null
                clientAuthGrant = null
                pendingRequest = null
                abandonClientAuth()
                advanceNavigationEpoch()
                onCancelSigning(SigningCancelReason.NAVIGATION, null)
                onOpenExternal(uri)
            }

            override fun openOfficialAutoFirma(uri: Uri) {
                pendingClientAuthTarget = null
                clientAuthGrant = null
                pendingRequest = null
                abandonClientAuth()
                advanceNavigationEpoch()
                onCancelSigning(SigningCancelReason.NAVIGATION, null)
                onOpenOfficialAutoFirma(uri)
            }

            override fun onAfirmaRequest(request: AfirmaRequest) {
                // Normal WebViews require unified modern admission; this legacy
                // callback carries no verified document identity.
                onNavigationBlocked(NavigationBlockReason.INVALID_AFIRMA_URI)
            }

            override fun onNavigationBlocked(reason: NavigationBlockReason) {
                blockedReason = reason
            }

            override fun onBrowserError(error: BrowserErrorCode) {
                nativeDocumentGate.invalidate()
                cancelNativePreparation()
                nativeRetrieval.invalidate()
                nativeAfirma.invalidate()
                nativeFallback.invalidate()
                interactiveClientAuth.cancelPending()
                if (error == BrowserErrorCode.SSL_ERROR || error == BrowserErrorCode.SAFE_BROWSING) {
                    interactiveClientAuth.revokeCachedChoice()
                }
                browserError = error
                pageLoading = false
            }

            override fun onRenderProcessGone(view: WebView) {
                if (!webViewRef.compareAndSet(view, null)) return
                onWebViewChanged(null)
                effectiveTopLevelProfileId = null
                pendingClientAuthTarget = null
                clientAuthGrant = null
                pendingRequest = null
                bridgeAttachmentLease.close()
                relayBridgeAttachmentLease.close()
                abandonClientAuth()
                advanceNavigationEpoch()
                onCancelSigning(SigningCancelReason.NAVIGATION, null)
                browserError = BrowserErrorCode.RENDER_PROCESS_GONE
                pageLoading = false
                webViewRecreationEpoch++
            }

            override fun onTopLevelNavigationStarted(url: String) {
                nativeDocumentGate.invalidate()
                ifefWarmupController.onNavigationStarted(url, navigationEpoch.longValue)
                val inPlaceHandler = inPlaceClientAuthHandlerRef.get()
                val continuingConfirmedClientAuth =
                    inPlaceHandler?.hasProceeded() == true && inPlaceHandler.isAuthFlowUrl(url)
                if (continuingConfirmedClientAuth) {
                    interactiveClientAuth.onNavigation(
                        webViewRef.get(), navigationEpoch.longValue, navigationEpoch.longValue, url,
                    )
                    pageLoading = true
                    browserError = null
                    blockedReason = null
                    return
                }
                inPlaceClientAuthHandlerRef.getAndSet(null)?.abandon()
                cancelPendingInPlaceClientAuth()
                pageLoading = true
                browserError = null
                blockedReason = null
                pendingClientAuthPostBody.getAndSet(null)?.fill(0)
                pendingClientAuthTarget = null
                val previousEffectiveProfileId = effectiveTopLevelProfileId
                effectiveTopLevelProfileId = trustController.navigate(url).activeProfileId
                if (previousEffectiveProfileId != effectiveTopLevelProfileId) {
                    clientAuthGrant = null
                    pendingRequest = null
                    abandonClientAuth()
                }
                advanceNavigationEpoch(url)
                onCancelSigning(SigningCancelReason.NAVIGATION, null)
            }

            override fun onTopLevelUrlChanged(url: String) {
                currentUrl = safeBrowserDisplayUrl(url)
            }

            override fun onTopLevelPageCommitted(view: WebView, url: String) {
                val epoch = navigationEpoch.longValue
                if (!nativeDocumentCurrent(view, epoch, url)) return
                val probe = nativeDocumentGate.probe()
                runCatching {
                    view.evaluateJavascript(NativeAfirmaDocumentGate.DOCUMENT_ID_PROBE) { result ->
                        if (nativeDocumentCurrent(view, epoch, url)) {
                            nativeDocumentGate.commit(probe, view, epoch, result)
                        }
                    }
                }
            }

            override fun onTopLevelPageFinished(url: String) {
                ifefWarmupController.onPageFinished(url, navigationEpoch.longValue)

                val handler = inPlaceClientAuthHandlerRef.get() ?: return
                if (handler.hasProceeded() && !handler.isAuthFlowUrl(url)) {
                    finishConfirmedInPlaceClientAuthAfterNavigation(handler)
                }
            }
        }
    }

    fun goBack() {
        if (clientAuthGrant != null) {
            pendingNormalUrl.set(validatedEntryUrl)
            clientAuthGrant = null
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.NAVIGATION, null)
            return
        }
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        advanceNavigationEpoch()
        onCancelSigning(SigningCancelReason.NAVIGATION, null)
        val webView = webViewRef.get()
        if (webView?.canGoBack() == true) {
            webView.goBack()
        } else {
            abandonClientAuth()
            pendingClientAuthTarget = null
            onExitBrowser()
        }
    }

    BackHandler(onBack = ::goBack)
    DisposableEffect(selectedServiceId, onCancelSigning, clientCertPreferenceCoordinator) {
        onDispose {
            nativeDocumentGate.invalidate()
            cancelNativePreparation()
            nativeRetrieval.invalidate()
            nativeAfirma.invalidate()
            nativeFallback.invalidate()
            interactiveClientAuth.close()
            sessionDataClearLease.invalidate()
            globalDataClearLease.invalidate()
            onCancelSigning(SigningCancelReason.BACKGROUND, null)
            bridgeAttachmentLease.close()
            relayBridgeAttachmentLease.close()
            // AndroidView.onRelease is the sole native-view owner. Disposing
            // Compose state must not also destroy an attached child WebView.
            webViewRef.getAndSet(null)?.let {
                onWebViewChanged(null)
            }
            abandonClientAuth()
        }
    }

    DisposableEffect(selectedServiceId, lifecycleOwner, clientCertPreferenceCoordinator, nativeRetrieval, nativeAfirma) {
        var wasBackgrounded = false
        var retainedLegacyState = false
        var retainedFingerprint: String? = null
        fun revokeLegacyBackgroundFlow() {
            pendingClientAuthTarget = null
            clientAuthGrant = null
            pendingNormalUrl.set(validatedEntryUrl)
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.BACKGROUND, null)
            webViewRecreationEpoch++
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && activePopup?.requiresConfirmation == true) closePopup()
            if (event == Lifecycle.Event.ON_STOP) {
                wasBackgrounded = true
                val expectedReturn = currentMayRetainExternalReturn()
                if (!expectedReturn) closePopup()
                cancelNativePreparation()
                nativeRetrieval.onBackground()
                nativeAfirma.onBackground(expectedReturn)
                interactiveClientAuth.onBackground(expectedReturn)
                val hadClientAuthState = pendingClientAuthTarget != null ||
                    pendingInPlaceClientAuth != null ||
                    inPlaceClientAuthHandlerRef.get() != null ||
                    clientAuthGrant != null ||
                    clientAuthPreparing ||
                    currentClientCertPreferenceState != ClientCertPreferenceBarrierState.IDLE
                retainedLegacyState = hadClientAuthState && expectedReturn
                retainedFingerprint = if (retainedLegacyState) {
                    currentIdentityProvider()?.let(::certificateSelectionFingerprint)
                } else null
                if (hadClientAuthState && !expectedReturn && !preserveInteractiveWebViewDuringClear) {
                    revokeLegacyBackgroundFlow()
                }
            } else if (event == Lifecycle.Event.ON_START && wasBackgrounded) {
                wasBackgrounded = false
                // Only the visible child consumes the single-use return. The
                // retained parent merely observes validity; consuming here
                // would make the same return appear expired to its child.
                val returnStillValid = if (activePopup != null) currentMayRetainExternalReturn()
                    else currentConsumeExternalReturn()
                nativeRetrieval.onForeground()
                nativeAfirma.onForeground(returnStillValid)
                interactiveClientAuth.onForeground(returnStillValid)
                val sameIdentity = retainedFingerprint == currentIdentityProvider()?.let(::certificateSelectionFingerprint)
                val grantLive = clientAuthGrant?.authorized?.isExpiredOrInvalid() != true &&
                    pendingInPlaceClientAuth?.authorized?.isExpiredOrInvalid() != true &&
                    pendingClientAuthTarget?.isExpiredOrInvalid() != true
                if (retainedLegacyState && (!returnStillValid || !sameIdentity || !grantLive)) {
                    revokeLegacyBackgroundFlow()
                }
                retainedLegacyState = false
                retainedFingerprint = null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val effectiveProfile = effectiveTopLevelProfileId?.let(
        BuiltInSiteProfiles.runtimeRegistry::profile,
    )
    val currentResolution = effectiveTopLevelProfileId?.let { activeProfileId ->
        runCatching {
            BuiltInSiteProfiles.runtimeRegistry.resolveForProfile(
                activeProfileId,
                java.net.URI(currentUrl),
            )
        }.getOrNull()
    }
    val resolvedProfileId = currentResolution?.profile?.profileId
    val isEffectiveProfileOrigin =
        resolvedProfileId != null &&
            effectiveTopLevelProfileId != null &&
            resolvedProfileId == effectiveTopLevelProfileId
    fun reloadBrowser() {
        val leavingClientAuth = clientAuthGrant != null
        if (leavingClientAuth) {
            pendingNormalUrl.set(validatedEntryUrl)
            clientAuthGrant = null
            abandonClientAuth()
        }
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        pendingClientAuthTarget = null
        advanceNavigationEpoch()
        onCancelSigning(SigningCancelReason.RELOAD, null)
        browserError = null
        if (!leavingClientAuth) {
            val view = webViewRef.get()
            (view as? TrustedJuntaWebView)?.setDesktopSite(desktopSite)
            view?.reload()
        }
    }
    Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().then(
        if (activePopup?.requiresConfirmation == false) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier,
    )) {
    BrowserLayout(
        clearCurrentOriginOnly = selectedServiceId == null,
        currentUrl = currentUrl,
        profileName = currentResolution?.takeIf {
            isEffectiveProfileOrigin && it.origin in it.profile.initiatorOrigins
        }?.profile?.displayName,
        certificateOwner = certificateState?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
        certificateAvailable = certificateState != null,
        onOpenInBrowser = { webViewRef.get()?.url?.let { onOpenExternal(Uri.parse(it)) } },
        onBack = ::goBack,
        onHome = {
            clientAuthGrant = null
            pendingClientAuthTarget = null
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.NAVIGATION, null)
            onExitBrowser()
        },
        onReload = ::reloadBrowser,
        desktopSite = desktopSite,
        onToggleDesktopSite = {
            desktopSite = !desktopSite
            reloadBrowser()
        },
        onChangeCertificate = {
            interactiveClientAuth.cancelPending()
            interactiveClientAuth.revokeCachedChoice()
            cancelPendingCertificateSelection(
                dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED,
            )
            if (clientAuthGrant != null || inPlaceClientAuthHandlerRef.get() != null ||
                pendingClientAuthTarget != null || pendingInPlaceClientAuth != null
            ) {
                clientAuthGrant = null
                abandonClientAuth()
            }
            onCancelSigning(SigningCancelReason.CERTIFICATE_LOCKED, null)
            onChangeCertificate()
        },
        onLockCertificate = {
            cancelPendingCertificateSelection(
                dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED,
            )
            clientAuthGrant = null
            abandonClientAuth()
            onCancelSigning(SigningCancelReason.CERTIFICATE_LOCKED, null)
            onLockCertificate()
        },
        onClearCurrentSite = {
            clientAuthGrant = null
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.NAVIGATION, null)
            pendingRequest = null
            globalClearResult = null
            val webView = webViewRef.get()
            webView?.apply {
                stopLoading()
                clearHistory()
                clearFormData()
            }
            val exactUrl = webView?.url ?: currentUrl
            siteClearResult = runCatching {
                siteDataCleaner.clearOrigin(URI(exactUrl), webViewCapabilities)
            }.getOrDefault(SiteClearResult.FAILED)
            webView?.loadUrl(validatedEntryUrl)
        },
        onClearSession = {
            // Lock first, even if every subsequent browser cleanup fails.
            onClearSession()
            cancelPendingCertificateSelection(
                dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED,
            )
            clientAuthGrant = null
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.CERTIFICATE_LOCKED, null)
            pendingRequest = null
            val webView = webViewRef.get()
            webView?.apply {
                stopLoading()
                clearHistory()
                clearFormData()
            }
            val profile = selectedProfile
            if (profile == null) {
                // No fabricated profile: clear only the displayed public site's
                // data and report any platform cookie limitation accurately.
                globalClearResult = null
                val originCleared = runCatching {
                    siteDataCleaner.clearOrigin(URI(webView?.url ?: currentUrl), webViewCapabilities)
                }.getOrDefault(SiteClearResult.FAILED)
                siteClearResult = originCleared
                val clearRequest = sessionDataClearLease.begin(null)
                clientCertPreferenceCoordinator.requestClear { _, result ->
                    mainHandler.post {
                        if (!sessionDataClearLease.consume(clearRequest)) return@post
                        pageLoading = false
                        completeUnboundSessionClear(
                            originCleared,
                            result,
                            notify = { message ->
                                android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                            },
                            onPreferenceFailure = { browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES },
                            onExitBrowser = onExitBrowser,
                        )
                    }
                }
            } else {
                clientAuthPreparing = true
                val sessionClearRequest = sessionDataClearLease.begin(selectedServiceId)
                siteDataCleaner.clearProfileSession(profile, webViewCapabilities, clearAllSessionCookies = true) { sessionCleared ->
                    mainHandler.post {
                        if (!sessionDataClearLease.consume(sessionClearRequest)) return@post
                        siteClearResult = sessionCleared
                        if (sessionCleared == SiteClearResult.FAILED) {
                            clientAuthPreparing = false
                            browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                            pageLoading = false
                            return@post
                        }
                        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
                            mainHandler.post {
                                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                                clientAuthPreparing = false
                                if (result == ClientCertPreferenceClearResult.CLEARED) {
                                    if (sessionCleared == SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE) {
                                        android.widget.Toast.makeText(context,
                                            R.string.browser_clear_session_limited,
                                            android.widget.Toast.LENGTH_LONG).show()
                                    }
                                    onExitBrowser()
                                } else {
                                    browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                                    pageLoading = false
                                }
                            }
                        }
                        clientAuthClearRequest.set(request)
                    }
                }
            }
        },
        onDeleteAllBrowserData = {
            clientAuthGrant = null
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.NAVIGATION, null)
            pendingRequest = null
            siteClearResult = null
            globalClearResult = null
            val webView = webViewRef.get()
            if (webView == null) {
                globalDataClearLease.invalidate()
                globalClearResult = false
            } else {
                val clearRequest = globalDataClearLease.begin(webView)
                webView.apply {
                    stopLoading()
                    clearCache(true)
                    clearHistory()
                    clearFormData()
                }
                siteDataCleaner.clearAllConfirmed { cleared ->
                    mainHandler.post {
                        if (!globalDataClearLease.consume(clearRequest)) return@post
                        globalClearResult = cleared
                        if (cleared && webViewRef.get() === clearRequest.owner) {
                            clearRequest.owner.loadUrl(validatedEntryUrl)
                        }
                    }
                }
            }
        },
    ) { modifier ->
        Column(modifier = modifier) {
            BrowserPageStatus(
                state = BrowserPageStatusState(
                    compatibilityError = compatibilityError,
                    blockedReason = blockedReason,
                    browserError = browserError,
                    clientCertPreferenceState = clientCertPreferenceState,
                    siteClearResult = siteClearResult,
                    globalClearResult = globalClearResult,
                    clientAuthPreparing = clientAuthPreparing,
                    pageLoading = pageLoading,
                ),
                onRecoverClientCertPreferences = { beginClientCertPreferenceRecovery() },
                onRetryBrowserError = {
                    onCancelSigning(SigningCancelReason.RELOAD, null)
                    browserError = null
                    pageLoading = true
                    if (clientAuthGrant != null) {
                        val activeStartUrl = selectedServiceId?.let(BuiltInSiteProfiles.runtimeRegistry::profile)
                            ?.startUrl
                            ?.toASCIIString()
                            ?: validatedEntryUrl
                        pendingNormalUrl.set(activeStartUrl)
                        clientAuthGrant = null
                        abandonClientAuth()
                        advanceNavigationEpoch()
                    } else {
                        webViewRef.get()?.reload()
                    }
                },
            )
            if (!clientCertPreferenceBlocked) key(
                clientAuthGrant != null,
                webViewRecreationEpoch,
            ) {
                AndroidView(
                    factory = {
                    TrustedJuntaWebView(context).also { webView ->
                        webView.setDesktopSite(desktopSite)
                        webView.layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        webViewRef.set(webView)
                        onShowFileChooser?.let(webView::setFileChooserListener)
                        webView.setDocumentDownloadLauncher(
                            canRespond = {
                                activePopup == null && !externalAfirmaActive() && webViewRef.get() === webView &&
                                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                    !certificatePanelVisible && currentSigningState is SigningUiState.Idle &&
                                    !nativeAdmission.isPreparing && !nativeAfirma.hasPending &&
                                    !nativeFallback.hasPending && !nativeRetrieval.hasPending &&
                                    interactivePrompt == null && pendingRequest == null && pendingCertificateSelection == null &&
                                    pendingInPlaceClientAuth == null && pendingClientAuthTarget == null &&
                                    !clientAuthPreparing &&
                                    currentClientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE
                            },
                            launch = onDocumentDownload,
                        )
                        webView.setDocumentDownloadClientIdentity { target, method ->
                            interactiveClientAuth.downloadIdentity(webView, navigationEpoch.longValue, target, method) {
                                clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
                            }
                        }
                        webView.setPopupListeners(
                            create = popupRequest@{ owner, _, userGesture, message ->
                                val isForegroundOwner = owner === webViewRef.get() &&
                                    owner.hasWindowFocus() && owner.isShown &&
                                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                                if (popupTransport != null || !isForegroundOwner ||
                                    operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.POPUP_REQUEST)
                                ) return@popupRequest false
                                val page = dev.junta.firmamobile.browser.PublicBrowserAddress.parseNavigation(owner.url ?: "")
                                    ?: return@popupRequest false
                                val token = popupLease.reserve(
                                    owner, navigationEpoch.longValue, requiresConfirmation = !userGesture,
                                ) ?: return@popupRequest false
                                val transfer = BrowserPopupTransport.create(
                                    owner,
                                    message,
                                    initialDesktopSite = desktopSite,
                                ) {
                                    activePopup?.token == token && activePopup?.requiresConfirmation == false &&
                                        popupLease.canAttach(token) &&
                                        !operationState(nativeRetrieval.hasPending)
                                            .blocks(BrowserAdmission.POPUP_CONFIRMATION) &&
                                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                                }
                                if (transfer == null) { popupLease.release(token); return@popupRequest false }
                                activePopup = BrowserPopupState(
                                    token, URI("https", null, page.host, page.port, null, null, null), transfer,
                                    requiresConfirmation = !userGesture,
                                )
                                true
                            },
                            close = { window -> if (popupTransport != null && webViewRef.get() === window) onPopupWindowClose() },
                            allowScriptedWindows = true,
                        )
                        webView.setPageProgressListener { progress ->
                            webView.post {
                                if (webViewRef.get() === webView) pageLoading = browserPageLoading(progress)
                            }
                        }
                        val tlsGrant = clientAuthGrant
                        if (tlsGrant == null) {
                            onWebViewChanged(browserWebViewForSigning(webView, dedicated = false))
                            val client = JuntaWebViewClient(
                                callbacks = callbacks,
                                logger = logger,
                                navigationPolicy = navigationPolicy,
                                clientAuthAuthorizer = clientAuthAuthorizer,
                                activeProfileId = { effectiveTopLevelProfileId },
                                currentNavigationEpoch = { navigationEpoch.longValue },
                                isActiveWebView = { candidate -> webViewRef.get() === candidate },
                                onExternalAppRequest = { owner, target ->
                                    val busy = operationState(nativeRetrieval.hasPending)
                                        .blocks(BrowserAdmission.EXTERNAL_APP)
                                    !busy && owner === webViewRef.get() &&
                                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                        currentExternalAppRequest?.invoke(owner, target) == true
                                },
                                onNativeAfirmaInvocation = { owner, rawUri, page ->
                                    offerNativeAfirma(owner, rawUri, page) != NativeAfirmaOutcome.Rejected
                                },
                                onInteractiveClientAuthSslError = { owner, failedUrl ->
                                    interactiveClientAuth.onServerTlsError(owner, navigationEpoch.longValue, failedUrl)
                                },
                                onInteractiveClientAuthChallenge = { owner, request ->
                                    val busy = operationState(nativeRetrieval.hasPending)
                                        .blocks(BrowserAdmission.INTERACTIVE_CLIENT_AUTH)
                                    if (busy) request.ignore() else {
                                        interactiveClientAuth.offer(
                                            owner, navigationEpoch.longValue,
                                            owner.url ?: validatedEntryUrl, request,
                                        )
                                    }
                                },
                                onClientAuthTarget = { authorized ->
                                    val profileMatches = authorized.profileId == effectiveTopLevelProfileId
                                    if (profileMatches && !nativeAdmission.isPreparing) {
                                        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
                                        pendingClientAuthTargetEpoch = navigationEpoch.longValue
                                        pendingClientAuthTarget = authorized
                                    } else {
                                        logger.recordPortalCallback(
                                            "client-auth-target-dropped-profile",
                                            authorized.target.host.orEmpty(),
                                        )
                                        carneJovenPreTlsRetryController.reset()
                                        clientAuthAuthorizer.invalidate()
                                    }
                                },
                                onPreconfirmedClientAuthNetworkTimeout = retry@{ authorized ->
                                    if (nativeAdmission.isPreparing) return@retry false
                                    val retrySource = carneJovenPreTlsRetryController.nextSource(authorized)
                                        ?: return@retry false
                                    val liveWebView = webViewRef.get()
                                    val liveClient = normalClientRef.get()
                                    if (liveWebView !== webView || liveClient == null ||
                                        authorized.profileId != effectiveTopLevelProfileId
                                    ) {
                                        carneJovenPreTlsRetryController.reset()
                                        return@retry false
                                    }
                                    val refreshed = authorized.refreshedAfterUserConfirmation()
                                    if (!liveClient.armConfirmedInPlaceClientAuth(
                                            refreshed,
                                            navigationEpoch.longValue,
                                        )
                                    ) {
                                        carneJovenPreTlsRetryController.reset()
                                        return@retry false
                                    }
                                    preconfirmedInPlaceClientAuthRef.set(refreshed)
                                    browserError = null
                                    pageLoading = true
                                    liveWebView.stopLoading()
                                    liveWebView.loadUrl(retrySource.toASCIIString())
                                    true
                                },
                                isConfirmedClientAuthReturnUrl = { rawUrl ->
                                    inPlaceClientAuthHandlerRef.get()?.isAuthFlowUrl(rawUrl) == true
                                },
                                resolveConfirmedClientAuthContinuationUrl = { rawUrl ->
                                    inPlaceClientAuthHandlerRef.get()?.resolveRequestContinuation(rawUrl)
                                },
                                onInPlaceClientAuthChallenge = onInPlaceChallenge@{ authorized, request ->
                                    if (nativeSlotBusy()) {
                                        request.ignore()
                                        return@onInPlaceChallenge
                                    }
                                    if (carneJovenPreTlsRetryController.matchesRetryContract(authorized)) {
                                        carneJovenPreTlsRetryController.reset()
                                    }
                                    val currentHandler = inPlaceClientAuthHandlerRef.get()
                                    val continuation = currentHandler?.resolveRequestContinuation(
                                        authorized.target.toASCIIString(),
                                    )
                                    if (currentHandler != null && continuation == authorized &&
                                        currentHandler.hasProceeded()
                                    ) {
                                        val nextHandler = ClientAuthRequestHandler(
                                            grant = ClientAuthGrant(
                                                authorized = authorized,
                                                navigationEpoch = navigationEpoch.longValue,
                                            ),
                                            identityProvider = clientCertificateIdentityProvider,
                                            currentNavigationEpoch = { navigationEpoch.longValue },
                                            clearClientCertPreferences = {
                                                mainHandler.post {
                                                    clientCertPreferenceCoordinator.requestClear()
                                                }
                                            },
                                            onDiagnostic = { event ->
                                                logger.recordPortalCallback(
                                                    stage = event.stage,
                                                    host = authorized.target.host,
                                                )
                                            },
                                        )
                                        if (inPlaceClientAuthHandlerRef.compareAndSet(currentHandler, nextHandler) &&
                                            currentHandler.delegatePreferenceCleanup()
                                        ) {
                                            currentHandler.abandon()
                                            nextHandler.handle(request)
                                            return@onInPlaceChallenge
                                        }
                                        inPlaceClientAuthHandlerRef.compareAndSet(nextHandler, null)
                                        nextHandler.abandon()
                                        request.ignore()
                                        return@onInPlaceChallenge
                                    }
                                    val preconfirmed = preconfirmedInPlaceClientAuthRef.getAndSet(null)
                                    if (preconfirmed != null &&
                                        preconfirmed.profileId == authorized.profileId &&
                                        preconfirmed.source == authorized.source &&
                                        authorized.profileId == effectiveTopLevelProfileId &&
                                        !preconfirmed.isExpiredOrInvalid()
                                    ) {
                                        val handler = ClientAuthRequestHandler(
                                            grant = ClientAuthGrant(
                                                authorized = authorized,
                                                navigationEpoch = navigationEpoch.longValue,
                                            ),
                                            identityProvider = clientCertificateIdentityProvider,
                                            currentNavigationEpoch = { navigationEpoch.longValue },
                                            clearClientCertPreferences = {
                                                mainHandler.post {
                                                    clientCertPreferenceCoordinator.requestClear()
                                                }
                                            },
                                            onDiagnostic = { event ->
                                                logger.recordPortalCallback(
                                                    stage = event.stage,
                                                    host = authorized.target.host,
                                                )
                                            },
                                        )
                                        inPlaceClientAuthHandlerRef.getAndSet(handler)?.abandon()
                                        handler.handle(request)
                                    } else if (authorized.profileId == effectiveTopLevelProfileId &&
                                        !authorized.isExpiredOrInvalid() &&
                                        pendingInPlaceClientAuth == null
                                    ) {
                                        pendingInPlaceClientAuth = PendingInPlaceClientAuthChallenge(
                                            authorized = authorized,
                                            request = request,
                                            navigationEpoch = navigationEpoch.longValue,
                                        )
                                    } else {
                                        request.ignore()
                                        clientAuthAuthorizer.invalidate()
                                    }
                                },
                            )
                            client.requireUnifiedNativeAdmission = true
                            normalClientRef.set(client)
                            webView.webViewClient = client
                            relayBridgeAttachmentLease.close()
                            val nativeTransport = attachNormalNativeTransport(
                                attachRelay = {
                                    UniversalAfirmaRelayBridge(
                                        scope = nativeAfirmaScope,
                                        store = afirmaRelayStore,
                                        currentEpoch = { navigationEpoch.longValue },
                                        documentGate = nativeDocumentGate,
                                        isCurrent = { owner ->
                                            webViewRef.get() === owner && normalClientRef.get() === client
                                        },
                                    ).attach(webView)
                                },
                                attachFrame = {
                                    dev.junta.firmamobile.browser.VerifiedAfirmaFrameBridge(
                                        currentEpoch = { navigationEpoch.longValue },
                                        isCurrent = { owner ->
                                            webViewRef.get() === owner &&
                                                nativeDocumentGate.isReady(owner, navigationEpoch.longValue)
                                        },
                                        onInvocation = { owner, raw, page ->
                                            offerNativeAfirma(owner, raw, page) != NativeAfirmaOutcome.Rejected
                                        },
                                        onRejected = {
                                            callbacks.onNavigationBlocked(
                                                NavigationBlockReason.UNSUPPORTED_AFIRMA_FRAME,
                                            )
                                        },
                                    ).attach(webView)
                                },
                            )
                            if (nativeTransport != null) {
                                relayBridgeAttachmentLease.bind(webView, nativeTransport)
                            } else {
                                logger.recordBrowserEvent(
                                    dev.junta.firmamobile.security.DiagnosticEventCode.WEB_MESSAGE_FEATURE_UNAVAILABLE,
                                )
                            }
                            if (selectedServiceId != null && profileRequiresWebMessageBridge(selectedProfile)) {
                                val attachment = WebMessageBridge(
                                    profileId = selectedServiceId,
                                    logger = logger,
                                    onAfirmaRequest = {},
                                    onMiniAppletRequest = { request, reply ->
                                        if (nativeSlotBusy()) {
                                            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE)
                                        } else onMiniAppletRequest(request, reply)
                                    },
                                    onMiniAppletCancel = onMiniAppletCancel,
                                    onCertificateSelectionRequest = { request, reply ->
                                        if (nativeSlotBusy()) {
                                            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE)
                                        } else prepareCertificateSelection(request, reply)
                                    },
                                    onCertificateSelectionCancel = { requestId ->
                                        if (pendingCertificateSelection?.request?.requestId == requestId) {
                                            pendingCertificateSelection = null
                                        }
                                    },
                                    onEuskadiClientAuthPostRequest = { request ->
                                        val canOwnRequest =
                                            request.authorized.profileId == effectiveTopLevelProfileId &&
                                                pendingClientAuthTarget == null &&
                                                clientAuthGrant == null &&
                                                !clientAuthPreparing && !nativeAdmission.isPreparing &&
                                                !nativeAfirma.hasPending &&
                                                !externalAfirmaActive() &&
                                                !nativeFallback.hasPending && !nativeRetrieval.hasPending
                                        if (!canOwnRequest) {
                                            request.postBody.fill(0)
                                        } else {
                                            pendingClientAuthPostBody.getAndSet(request.postBody)?.fill(0)
                                            pendingClientAuthTargetEpoch = navigationEpoch.longValue
                                            pendingClientAuthTarget = request.authorized
                                        }
                                    },
                                    onMelillaBatchRequest = {
                                        request: MelillaBatchBridgeRequest,
                                        reply: MelillaBatchReplyChannel,
                                        ->
                                        if (nativeSlotBusy()) {
                                            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.SIGNING_SERVICE_UNAVAILABLE)
                                        } else if (onMelillaBatchRequest != null) {
                                            onMelillaBatchRequest(request, reply)
                                        }
                                        Unit // The reply result must not change this nullable callback's Unit contract.
                                    }.takeIf { onMelillaBatchRequest != null },
                                    onMelillaBatchCancel = onMelillaBatchCancel,
                                    activeProfileId = { effectiveTopLevelProfileId },
                                    miniAppletMode = MiniAppletBridgeMode.FUNCTIONAL,
                                    currentNavigationEpoch = { navigationEpoch.longValue },
                                    currentOrigin = {
                                        webView.url?.let { url ->
                                            runCatching {
                                                JuntaOriginPolicy.signingOriginFor(
                                                    Uri.parse(url),
                                                    selectedServiceId,
                                                )
                                            }.getOrNull()
                                        }
                                    },
                                    currentPageUrl = { webView.url },
                                ).also { bridge ->
                                    bridge.onNativeAfirmaRequest = { request ->
                                        if (webViewRef.get() === webView &&
                                            nativeDocumentGate.matches(
                                                webView, navigationEpoch.longValue, request.documentId,
                                            )
                                        ) {
                                            offerReviewedNative(request.uri, request.sourceOrigin.serialized)
                                        } else NativeAfirmaOutcome.Rejected
                                    }
                                }.attach(webView)
                                bridgeAttachmentLease.bind(webView, attachment)
                                if (!attachment.listenerAttached ||
                                    !attachment.documentStartScriptAttached
                                ) {
                                    webView.post {
                                        if (webViewRef.get() === webView) compatibilityError = true
                                    }
                                }
                            } else {
                                bridgeAttachmentLease.close()
                            }
                        } else {
                            bridgeAttachmentLease.close()
                            relayBridgeAttachmentLease.close()
                            normalClientRef.set(null)
                            onWebViewChanged(browserWebViewForSigning(webView, dedicated = true))
                            val handler = ClientAuthRequestHandler(
                                grant = tlsGrant,
                                identityProvider = clientCertificateIdentityProvider,
                                currentNavigationEpoch = { navigationEpoch.longValue },
                                clearClientCertPreferences = {
                                    mainHandler.post {
                                        clientCertPreferenceCoordinator.requestClear()
                                    }
                                },
                                onDiagnostic = { event ->
                                    logger.recordPortalCallback(
                                        stage = event.stage,
                                        host = tlsGrant.authorized.target.host,
                                    )
                                },
                            )
                            val client = ClientAuthWebViewClient(
                                grant = tlsGrant,
                                requestHandler = handler,
                                callbacks = callbacks,
                                isActiveWebView = { candidate -> webViewRef.get() === candidate },
                                isTerminalReturnUrl = { rawUrl ->
                                    val uri = runCatching { URI(rawUrl) }.getOrNull()
                                    val origin = uri?.host?.let { host ->
                                        runCatching { ExactOrigin.parse("https://$host") }.getOrNull()
                                    }
                                    uri != null && origin != null &&
                                        tlsGrant.authorized.policy.matchesReturnUrl(
                                            uri,
                                            tlsGrant.authorized.target,
                                        ) &&
                                        origin in selectedProfile?.initiatorOrigins.orEmpty()
                                },
                                onTerminalReturnUrl = { rawUrl ->
                                    mainHandler.post {
                                        if (webViewRef.get() !== webView || clientAuthGrant != tlsGrant) {
                                            return@post
                                        }
                                        pendingNormalUrl.set(rawUrl)
                                        clientAuthGrant = null
                                        pageLoading = true
                                        advanceNavigationEpoch()
                                        onCancelSigning(SigningCancelReason.NAVIGATION, null)
                                    }
                                },
                            )
                            dedicatedClientRef.set(client)
                            dedicatedWebViewRef.set(webView)
                            webView.webViewClient = client
                            // A download inside the certificate session presents the same
                            // certificate, only to the exact host and port that was authorized
                            // and only after the WebView itself has validated and presented it.
                            val certificateHost = tlsGrant.authorized.target.host
                            val certificatePort = tlsGrant.authorized.target.port
                            webView.setDocumentDownloadClientIdentity { target, _ ->
                                val host = target.host ?: return@setDocumentDownloadClientIdentity null
                                val standardPort = target.port == -1 || target.port == 443
                                val confirmedPort = certificatePort == -1 || certificatePort == 443
                                if (host.equals(certificateHost, ignoreCase = true) && standardPort && confirmedPort
                                ) {
                                    dev.junta.firmamobile.browser.download.ClientTlsIdentity(host) {
                                        clientCertificateIdentityProvider()
                                            .takeIf { webViewRef.get() === webView && handler.hasProceeded() }
                                    }
                                } else null
                            }
                            val targetUrl = tlsGrant.authorized.target.toASCIIString()
                            val postBody = pendingClientAuthPostBody.getAndSet(null)
                            val isEuskadiPostTarget =
                                tlsGrant.authorized.profileId.value ==
                                    EuskadiClientAuthPostBridgeAdapter.PROFILE_ID &&
                                    targetUrl == EuskadiClientAuthPostBridgeAdapter.TARGET_URL
                            if (postBody == null) {
                                if (isEuskadiPostTarget) {
                                    webView.post {
                                        if (webViewRef.get() === webView) compatibilityError = true
                                    }
                                } else {
                                    webView.loadUrl(targetUrl)
                                }
                            } else {
                                try {
                                    if (isEuskadiPostTarget) {
                                        webView.postUrl(targetUrl, postBody)
                                    } else {
                                        webView.post {
                                            if (webViewRef.get() === webView) compatibilityError = true
                                        }
                                    }
                                } finally {
                                    postBody.fill(0)
                                }
                            }
                        }
                        if (popupTransport != null) {
                            // This fresh view receives Chromium's pending native
                            // contents, preserving POST/opener state. Never load
                            // an inferred URL in place of the real popup.
                            webView.doOnAttach {
                                if (webViewRef.get() !== webView || !popupTransport.attach(webView)) {
                                    popupTransport.cancel()
                                    mainHandler.post { onPopupWindowClose() }
                                }
                            }
                        } else if (tlsGrant == null) {
                            val requestedUrl = pendingNormalUrl.getAndSet(null)
                            val entryTarget = requestedUrl ?: validatedEntryUrl
                            val warmedByIfef = ifefWarmupController
                                .startIfEligible(entryTarget, navigationEpoch.longValue)
                            if (!warmedByIfef) {
                                webView.loadUrl(entryTarget)
                            }
                        }
                    }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    onRelease = { webView ->
                        bridgeAttachmentLease.release(webView)
                        relayBridgeAttachmentLease.release(webView)
                        inPlaceClientAuthHandlerRef.getAndSet(null)?.abandon()
                        cancelPendingInPlaceClientAuth()
                        if (dedicatedWebViewRef.compareAndSet(webView, null)) {
                            dedicatedClientRef.getAndSet(null)?.abandon()
                        }
                        if (webViewRef.compareAndSet(webView, null)) {
                            nativeDocumentGate.invalidate()
                            cancelNativePreparation()
                            nativeAdmission.clear()
                            nativeConsentSource.set(null)
                            nativeRetrievalSource.set(null)
                            nativeRetrieval.invalidate()
                            nativeAfirma.invalidate()
                            nativeFallback.invalidate()
                            interactiveClientAuth.cancelPending()
                            val retiredEpoch = navigationEpoch.longValue
                            afirmaRelayStore.invalidate(retiredEpoch)
                            interactiveClientAuth.revokeDownloadLease()
                            normalClientRef.set(null)
                            onWebViewChanged(null)
                        }
                        // Detach before native destruction, and let the current
                        // Chromium onCloseWindow callback unwind first. The
                        // parent frame has already regained visibility above.
                        (webView.parent as? ViewGroup)?.removeView(webView)
                        mainHandler.post {
                            webView.stopLoading()
                            webView.destroy()
                        }
                    },
                )
            }
        }
    }

    pendingRequest?.let { request ->
        AfirmaObservationDialog(
            request = request,
            certificateOwner = certificateState?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
            onDismiss = { pendingRequest = null },
            onOpenOfficial = { pendingRequest = null; onOpenOfficialAutoFirma(Uri.parse(request.rawUri)) },
        )
    }

    pendingCertificateSelection?.let { pending ->
        CertificateSelectionConfirmationDialog(
            host = pending.request.context.origin.host,
            certificateOwner = pending.certificateOwner,
            safeDescription = pending.request.safeDescription,
            onContinue = {
                val current = pendingCertificateSelection
                if (current?.request?.requestId != pending.request.requestId) return@CertificateSelectionConfirmationDialog
                val identity = clientCertificateIdentityProvider()
                val currentFingerprint = identity?.let(::certificateSelectionFingerprint)
                if (identity == null || currentFingerprint != pending.certificateFingerprint) {
                    pending.reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED)
                } else if (!certificateEligibleForSelection(
                        pending.request.context.profileId,
                        identity.certificate,
                    )
                ) {
                    pending.reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.PROTOCOL_FAILED)
                } else {
                    val certificateDer = runCatching { identity.certificate.encoded }.getOrNull()
                    if (certificateDer == null) {
                        pending.reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.PROTOCOL_FAILED)
                    } else {
                        pending.reply.success(certificateDer)
                    }
                }
                pendingCertificateSelection = null
            },
            onCancel = {
                if (pendingCertificateSelection?.request?.requestId == pending.request.requestId) {
                    pending.reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.USER_CANCELLED)
                    pendingCertificateSelection = null
                }
            },
        )
    }

    if (!certificatePanelVisible) {
        nativeRetrievalPrompt?.let { prompt ->
            AfirmaRetrievalDialog(prompt,
                onCancel = { nativeRetrieval.cancel(prompt.token) },
                onClose = { nativeRetrieval.dismiss(prompt.token) },
            )
        }
        nativeAfirmaPrompt?.let { prompt ->
            NativeAfirmaConsentDialog(
                prompt = prompt,
                onConfirm = { nativeAfirma.confirm(prompt.token) },
                onUnlock = onChangeCertificate,
                onCancel = {
                    if (prompt.phase == AfirmaConsentPhase.REVIEW) {
                        nativeAfirma.requestCancellation(prompt.token)
                    } else {
                        nativeAfirma.cancel(prompt.token)
                    }
                },
                onDismiss = { nativeAfirma.dismiss(prompt.token) },
            )
        }
        nativeFallbackPrompt?.let { fallback ->
            NativeAfirmaFallbackDialog(
                prompt = fallback,
                onClose = { nativeFallback.dismiss(fallback.token) },
                onOpenOfficial = {
                    nativeFallback.consume(fallback.token)?.let { onOpenOfficialAutoFirma(Uri.parse(it)) }
                },
            )
        }
        interactivePrompt?.let { prompt ->
            InteractiveClientAuthDialog(
                prompt = prompt,
                onConfirm = { interactiveClientAuth.confirm(prompt.token) },
                onUnlock = onChangeCertificate,
                onCancel = { interactiveClientAuth.cancel(prompt.token) },
            )
        }
        if (interactiveProblem != null && interactivePrompt == null) {
            AlertDialog(
                onDismissRequest = { interactiveProblem = null },
                title = { Text(stringResource(R.string.interactive_tls_title)) },
                text = { Text(stringResource(R.string.interactive_tls_ended)) },
                confirmButton = {
                    TextButton(onClick = { interactiveProblem = null }) { Text(stringResource(R.string.interactive_tls_close)) }
                },
            )
        }
    }

    pendingInPlaceClientAuth?.let { pending ->
        ClientAuthConfirmationDialog(
            organization = effectiveProfile?.displayName
                ?: selectedProfile?.displayName
                ?: stringResource(R.string.app_name),
            host = pending.authorized.target.host,
            certificateOwner = certificateState?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
            onContinue = {
                // The grant window covers reaching this dialog; the user's decision time must not expire it.
                if (pending.authorized.profileId != effectiveTopLevelProfileId ||
                    pending.navigationEpoch != navigationEpoch.longValue
                ) {
                    pending.request.ignore()
                    pendingInPlaceClientAuth = null
                    clientAuthAuthorizer.invalidate()
                } else {
                    pendingInPlaceClientAuth = null
                    val handler = ClientAuthRequestHandler(
                        grant = ClientAuthGrant(
                            authorized = pending.authorized.refreshedAfterUserConfirmation(),
                            navigationEpoch = pending.navigationEpoch,
                        ),
                        identityProvider = clientCertificateIdentityProvider,
                        currentNavigationEpoch = { navigationEpoch.longValue },
                        clearClientCertPreferences = {
                            mainHandler.post { clientCertPreferenceCoordinator.requestClear() }
                        },
                        onDiagnostic = { event ->
                            logger.recordPortalCallback(
                                stage = event.stage,
                                host = pending.authorized.target.host,
                            )
                        },
                    )
                    inPlaceClientAuthHandlerRef.getAndSet(handler)?.abandon()
                    handler.handle(pending.request)
                }
            },
            onCancel = {
                if (pendingInPlaceClientAuth === pending) {
                    pending.request.ignore()
                    pendingInPlaceClientAuth = null
                }
                clientAuthAuthorizer.invalidate()
                onCancelSigning(SigningCancelReason.USER, null)
            },
        )
    }

    pendingClientAuthTarget?.let { authorized ->
        ClientAuthConfirmationDialog(
            organization = effectiveProfile?.displayName
                ?: selectedProfile?.displayName
                ?: stringResource(R.string.app_name),
            host = authorized.target.host,
            certificateOwner = certificateState?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
            onContinue = {
                if (authorized.profileId != effectiveTopLevelProfileId ||
                    pendingClientAuthTargetEpoch != navigationEpoch.longValue
                ) {
                    pendingClientAuthTarget = null
                    abandonClientAuth()
                } else {
                    carneJovenPreTlsRetryController.reset()
                    val confirmedTarget = authorized.refreshedAfterUserConfirmation()
                    pendingClientAuthTarget = null
                    onCancelSigning(SigningCancelReason.NAVIGATION, null)
                    dispatchConfirmedClientAuthPreparation(
                        policy = confirmedTarget.policy,
                        beginInPlace = {
                            beginConfirmedInPlaceClientAuthPreparation(confirmedTarget)
                        },
                        beginDedicated = {
                            advanceNavigationEpoch()
                            bridgeAttachmentLease.close()
                            relayBridgeAttachmentLease.close()
                            webViewRef.get()?.stopLoading()
                            beginClientAuthPreparation(
                                ClientAuthGrant(
                                    authorized = confirmedTarget,
                                    navigationEpoch = navigationEpoch.longValue,
                                ),
                            )
                        },
                    )
                }
            },
            onCancel = {
                pendingClientAuthTarget = null
                clientAuthGrant = null
                abandonClientAuth()
                advanceNavigationEpoch()
                onCancelSigning(SigningCancelReason.USER, null)
            },
        )
    }

    (signingState as? SigningUiState.AwaitingConfirmation)?.let { state ->
        SigningConfirmationDialog(
            state = state,
            onConfirm = { onConfirmSigning(state.requestId) },
            onCancel = {
                onCancelSigning(SigningCancelReason.USER, state.requestId)
            },
        )
    }

    browserSigningStatus(
        signingState = signingState,
        onDismiss = onDismissSigningState,
    )
    } // Retained parent content; no profile or native key authority is copied.
    activePopup?.takeIf { it.requiresConfirmation }?.let { popup ->
        BrowserPopupConfirmationDialog(
            onConfirm = { confirmScriptedPopup(popup.token) },
            onCancel = { closePopup(popup.token) },
        )
    }
    activePopup?.takeIf { !it.requiresConfirmation }?.let { popup ->
        key(popup.token) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize().testTag("browser-popup-window")) {
                Column(Modifier.fillMaxSize().browserPopupSafeInsets(BrowserWindowInsetsPolicy.current())) {
                    BrowserPopupHeader { closePopup(popup.token) }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        BrowserScreen(
                            profileId = null,
                            entryUrl = popup.entryOrigin,
                            certificateState = certificateState,
                            logger = logger,
                            signingState = signingState,
                            onMiniAppletRequest = onMiniAppletRequest,
                            onMiniAppletCancel = onMiniAppletCancel,
                            onConfirmSigning = onConfirmSigning,
                            onCancelSigning = onCancelSigning,
                            onDismissSigningState = onDismissSigningState,
                            onExitBrowser = { closePopup(popup.token) },
                            onOpenExternal = onOpenExternal,
                            onOpenOfficialAutoFirma = onOpenOfficialAutoFirma,
                            onChangeCertificate = onChangeCertificate,
                            onLockCertificate = onLockCertificate,
                            onClearSession = onClearSession,
                            clientCertificateIdentityProvider = clientCertificateIdentityProvider,
                            clientCertPreferenceCoordinator = clientCertPreferenceCoordinator,
                            onWebViewChanged = { child ->
                                popup.child = child
                                if (activePopup === popup) {
                                    if (child != null && popup.transport.attached) popupLease.markAttached(popup.token)
                                    onWebViewChanged(child)
                                }
                            },
                            onNavigationEpochChanged = onNavigationEpochChanged,
                            onShowFileChooser = onShowFileChooser,
                            onDocumentDownload = onDocumentDownload,
                            onExternalAppRequest = onExternalAppRequest,
                            certificatePanelVisible = certificatePanelVisible,
                            mayRetainExternalReturn = mayRetainExternalReturn,
                            consumeExternalReturn = consumeExternalReturn,
                            popupTransport = popup.transport,
                            onPopupWindowClose = { closePopup(popup.token) },
                            onRelatedClientCertPreferenceClear = { clearing ->
                                if (clearing) popupClearingCertificatePreferences = popup.token
                                else if (popupClearingCertificatePreferences == popup.token) popupClearingCertificatePreferences = null
                            },
                        )
                    }
                }
            }
            LaunchedEffect(popup.token) {
                // Attachment is asynchronous to Compose's factory callback.
                while (activePopup === popup && !popup.transport.attached) delay(16)
                if (activePopup === popup && popup.transport.attached) popupLease.markAttached(popup.token)
            }
        }
    }
    }
}


private const val WARMUP_TIMEOUT_MS = 8_000L

/** Closed fallback code shown when an accepted request cannot become a native operation. */
private const val NATIVE_OPERATION_UNAVAILABLE = "native_operation_unavailable"
