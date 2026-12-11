package dev.junta.firmamobile.ui

import android.net.Uri
import android.view.ViewGroup
import android.webkit.ClientCertRequest
import android.webkit.WebView
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.view.doOnAttach
import dev.junta.firmamobile.browser.BrowserPopupTransport
import dev.junta.firmamobile.browser.BrowserPopupStack
import dev.junta.firmamobile.browser.PopupBackAction
import dev.junta.firmamobile.browser.PopupBlockReason
import dev.junta.firmamobile.browser.PopupWindowDecision
import dev.junta.firmamobile.browser.PopupWindowRequest
import dev.junta.firmamobile.browser.UploadChooserFeedback
import dev.junta.firmamobile.browser.PopupOwnerLease
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentController
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackController
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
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
import dev.junta.firmamobile.browser.DesktopSitePreferences
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.BrowserSessionStatePolicy
import dev.junta.firmamobile.browser.BrowserNavigationCallbacks
import dev.junta.firmamobile.browser.ExplicitTopLevelNavigationCallbacks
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
import dev.junta.firmamobile.browser.DedicatedOwnerEpoch
import dev.junta.firmamobile.browser.EuskadiClientAuthPostBridgeAdapter
import dev.junta.firmamobile.browser.EuskadiClientAuthPostSettlementSlot
import dev.junta.firmamobile.browser.EuskadiClientAuthPostSettlementStatus
import dev.junta.firmamobile.browser.JuntaNavigationPolicy
import dev.junta.firmamobile.browser.JuntaWebViewClient
import dev.junta.firmamobile.browser.IfefSessionWarmupController
import dev.junta.firmamobile.browser.MiniAppletBridgeMode
import dev.junta.firmamobile.browser.MiniAppletBridgeRequest
import dev.junta.firmamobile.browser.MelillaBatchBridgeRequest
import dev.junta.firmamobile.browser.MelillaBatchReplyChannel
import dev.junta.firmamobile.browser.NavigationBlockReason
import dev.junta.firmamobile.browser.SensitiveFlowInvalidator
import dev.junta.firmamobile.browser.CookieRootHandoff
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.beginRootHandoff
import dev.junta.firmamobile.browser.retireForHandoff
import dev.junta.firmamobile.browser.onBackground
import dev.junta.firmamobile.browser.revokeSession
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
import dev.junta.firmamobile.browser.prepareRelayResultTransport
import dev.junta.firmamobile.browser.ValenciaCertificateSelectionBridgeAdapter
import dev.junta.firmamobile.browser.XuntaCertificateSelectionBridgeAdapter
import dev.junta.firmamobile.browser.WebMessageBridgeAttachment
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.certificate.certificateSelectionFingerprint
import dev.junta.firmamobile.certificate.matchesCertificateFingerprint
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ClientAuthPolicy
import dev.junta.firmamobile.profile.ClientAuthTransitionMode
import dev.junta.firmamobile.profile.HttpMethod
import dev.junta.firmamobile.profile.ExactOrigin
import dev.junta.firmamobile.profile.matchesReturnUrl
import dev.junta.firmamobile.profile.strictClientAuthHttpsUri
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
    val resources by rememberUpdatedState(LocalResources.current)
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
    val selectedProfile = selectedServiceId?.let(BuiltInSiteProfiles.runtimeRegistry::profile)
    val requiresClientAuthSessionPreparation = requiresFreshJuntaBrowserSession(selectedProfile)
    val clearState = remember(selectedServiceId, clientCertPreferenceCoordinator) {
        BrowserClearState(requiresClientAuthSessionPreparation)
    }
    val sessionDataClearLease = clearState.sessionDataClearLease
    val clientAuthSessionPrepareLease = clearState.clientAuthSessionPrepareLease
    val globalDataClearLease = clearState.globalDataClearLease
    val siteDataClearLease = clearState.siteDataClearLease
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
    val desktopPreferences = remember(context.applicationContext) {
        DesktopSitePreferences(context.applicationContext)
    }
    val desktopStartup = remember(context, lifecycleOwner, selectedServiceId, entryUrl, popupTransport) {
        desktopPreferences.startup(selectedServiceId, popupTransport?.initialDesktopSite)
    }
    LaunchedEffect(desktopStartup) {
        desktopStartup.prepare { desktopPreferences.initialMode(selectedServiceId) }
    }
    var desktopReloadOwner by remember(selectedServiceId, entryUrl, popupTransport) {
        mutableStateOf<Pair<WebView, Long>?>(null)
    }
    val webViewRef = remember { AtomicReference<WebView?>() }
    val crashedViewRef = remember { AtomicReference<WebView?>() }
    var cookieView by remember { mutableStateOf<TrustedJuntaWebView?>(null) }
    val pendingCookieHandoff = remember(selectedServiceId, validatedEntryUrl) {
        AtomicReference<CookieRootHandoff?>()
    }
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
    val pendingNormalUrl = remember { AtomicReference<String?>() }
    val pendingClientAuthPostBody = remember { AtomicReference<ByteArray?>() }
    val pendingEuskadiClientAuthSlot = remember { EuskadiClientAuthPostSettlementSlot() }
    fun settlePendingEuskadiClientAuth(status: EuskadiClientAuthPostSettlementStatus) {
        pendingEuskadiClientAuthSlot.settleCurrent(status)
    }
    val navigationEpoch = remember { mutableLongStateOf(0L) }
    // Chromium IO callbacks must not read Compose navigation state.
    val dedicatedOwnerEpoch = remember { DedicatedOwnerEpoch() }
    var activePopup by remember(selectedServiceId, entryUrl) { mutableStateOf<BrowserPopupState?>(null) }
    val popupLease = remember(selectedServiceId, entryUrl) {
        PopupOwnerLease<WebView>({ owner, epoch -> webViewRef.get() === owner && navigationEpoch.longValue == epoch })
    }
    val popupFrame = LocalBrowserPopupFrame.current
    val popupParentCookies = remember(popupTransport) { popupTransport?.parentCookies }
    val popupStack = remember(popupFrame, selectedServiceId, entryUrl) {
        popupFrame?.stack ?: BrowserPopupStack()
    }
    val popupClearLease = remember(popupFrame, popupStack) {
        popupFrame?.clearLease ?: PopupTreeClearLease()
    }
    fun isTopOwner(owner: WebView?): Boolean =
        owner != null && webViewRef.get() === owner && popupStack.isTop(popupFrame?.token)
    fun cleanupPopupStages(vararg stages: () -> Unit) {
        runCatching { dev.junta.firmamobile.browser.runPopupCleanup(*stages) }.onFailure {
            logger.recordBrowserEvent(dev.junta.firmamobile.security.DiagnosticEventCode.POPUP_CLEANUP_FAILED)
        }
    }
    fun requestPopupAwarePreferenceClear() {
        val generation = if (popupFrame != null || activePopup != null || popupClearLease.preserving) {
            popupClearLease.begin()
        } else null
        onRelatedClientCertPreferenceClear(true)
        clientCertPreferenceCoordinator.requestClear { _, result ->
            mainHandler.post {
                onRelatedClientCertPreferenceClear(false)
                if (generation != null && result == ClientCertPreferenceClearResult.CLEARED) {
                    popupClearLease.complete(generation)
                }
            }
        }
    }
    fun publishWebView(view: WebView?) {
        if (popupStack.isTop(popupFrame?.token)) onWebViewChanged(view)
    }
    fun publishNavigationEpoch(epoch: Long) {
        if (popupStack.isTop(popupFrame?.token)) onNavigationEpochChanged(epoch)
    }
    fun retirePopup(token: UUID, restoreOwner: Boolean) {
        val popup = activePopup?.takeIf { it.token == token } ?: return
        // Preserve the surviving tree before detaching the child or revoking TLS choices.
        val needsClear = restoreOwner && popup.frame.hasBoundView
        if (needsClear) popupClearLease.begin()
        activePopup = null
        popupFrame?.hasVisibleChild = false
        popupLease.release(token)
        cleanupPopupStages(
            { popup.transport.cancel() },
            { popup.frame.release() },
            { if (needsClear) requestPopupAwarePreferenceClear() },
            { onCancelSigning(SigningCancelReason.NAVIGATION, null) },
            { setBrowserPopupOwnerVisibility(webViewRef.get(), popupOpen = false) },
            {
                if (restoreOwner) {
                    publishWebView(webViewRef.get())
                    publishNavigationEpoch(navigationEpoch.longValue)
                }
            },
        )
    }
    fun closePopup(token: UUID? = activePopup?.token, restoreOwner: Boolean = true) {
        token?.let { popupStack.remove(it, restoreOwner) }
    }
    LaunchedEffect(activePopup?.token, activePopup?.requiresConfirmation) {
        // A pending native dialog leaves its parent visible; only an approved child takes over.
        val childVisible = activePopup?.requiresConfirmation == false
        popupFrame?.hasVisibleChild = childVisible
        setBrowserPopupOwnerVisibility(webViewRef.get(), popupOpen = childVisible)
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
            loadTarget = { target ->
                webViewRef.get()?.let { view ->
                    normalClientRef.get()?.admitExplicitNavigation(view, target)
                    view.loadUrl(target)
                }
            },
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
    var suppressEntryAfterFailedSiteClear by remember { mutableStateOf(false) }
    var globalClearResult by remember { mutableStateOf<Boolean?>(null) }
    var clearReloadState by remember { mutableStateOf(ClearReloadRetentionState.IDLE) }
    var loadFeedback by remember { mutableStateOf(BrowserLoadFeedbackState()) }
    var interactionNotice by remember { mutableStateOf<String?>(null) }
    val displayedNotice = interactionNotice
    LaunchedEffect(displayedNotice) {
        if (displayedNotice != null) {
            delay(SLOW_LOAD_HINT_DELAY_MS)
            interactionNotice = null
        }
    }
    val feedbackToken = loadFeedback.token
    val feedbackPending = loadFeedback.pending
    LaunchedEffect(feedbackToken, feedbackPending) {
        if (feedbackPending) {
            delay(SLOW_LOAD_HINT_DELAY_MS)
            loadFeedback = loadFeedback.timeout(feedbackToken)
        }
    }
    fun settleLoadFeedback() {
        loadFeedback = loadFeedback.retire()
    }

    // External handoffs can intentionally retain the certificate epoch for their return.
    // The presentation retry ticket is not part of that authority.
    fun retireExternalLoadFeedback() {
        settleLoadFeedback()
        synchronized(dedicatedOwnerEpoch) {
            normalClientRef.get()?.retireLoadFeedback()
        }
    }

    fun reserveKnownNavigation(view: WebView?, target: String?, retryAsGet: Boolean = true) {
        if (view != null && target != null) {
            val client = normalClientRef.get()
            if (client != null) client.admitExplicitNavigation(view, target, retryAsGet)
            else loadFeedback = loadFeedback.begin()
        }
    }

    fun reserveBackNavigation(view: WebView?) {
        val history = view?.copyBackForwardList() ?: return
        if (history.currentIndex > 0) {
            reserveKnownNavigation(view, history.getItemAtIndex(history.currentIndex - 1)?.url, retryAsGet = false)
        }
    }

    fun dismissClearNoticesForExplicitNavigation() {
        val notices = ClearReloadNotices(clearReloadState, siteClearResult, globalClearResult)
            .onExplicitNavigation(suppressEntryAfterFailedSiteClear)
        clearReloadState = notices.phase
        siteClearResult = notices.site
        globalClearResult = notices.global
    }

    var currentUrl by remember(profileId, entryUrl) {
        mutableStateOf(validatedEntryUrl)
    }
    var pageLoading by remember { mutableStateOf(false) }
    var hasCommittedMainFrame by remember { mutableStateOf(false) }
    var webViewRecreationEpoch by remember { mutableIntStateOf(0) }
    val darkTheme = MaterialTheme.colorScheme.background.isDarkSurface
    val antiFlashSurfaceArgb = MaterialTheme.colorScheme.background.toArgb()
    val antiFlashController = remember { BrowserAntiFlashController(darkTheme) }
    val antiFlashNavigationId = remember { mutableLongStateOf(0L) }
    LaunchedEffect(darkTheme) {
        antiFlashController.dispatch { setDarkMode(darkTheme) }
        webViewRef.get()?.let { view ->
            Wave1BrowserWiring.applyWebViewAntiFlashBackground(view, darkTheme, antiFlashSurfaceArgb)
        }
    }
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
        return sameOwner && popupStack.isTop(popupFrame?.token) &&
            navigationEpoch.longValue == source.epoch && source.owner.url == source.page
    }
    fun nativeBarrierClear(): Boolean =
        clientAuthGrant == null && !clearState.clientAuthPreparing &&
            clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE

    var nativeAfirmaPrompt by remember(selectedServiceId, validatedEntryUrl) { mutableStateOf<AfirmaConsentPrompt?>(null) }
    var nativeFallbackPrompt by remember(selectedServiceId, validatedEntryUrl) { mutableStateOf<AfirmaFallbackPrompt?>(null) }
    val nativeFallback = remember(selectedServiceId, validatedEntryUrl) {
        AfirmaFallbackController<WebView>(
            isCurrent = { owner, epoch -> webViewRef.get() === owner && navigationEpoch.longValue == epoch },
            canRespond = {
                popupStack.isTop(popupFrame?.token) && activePopup == null &&
                    !externalAfirmaActive() && nativeBarrierClear() &&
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
                popupStack.isTop(popupFrame?.token) && activePopup == null &&
                    !externalAfirmaActive() && nativeBarrierClear() &&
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
                popupStack.isTop(popupFrame?.token) && activePopup == null && !externalAfirmaActive() &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
            },
            clearClientCertPreferences = {
                val generation = if (popupFrame != null || activePopup != null || popupClearLease.preserving) {
                    popupClearLease.begin()
                } else null
                preserveInteractiveWebViewDuringClear = true
                clientCertPreferenceCoordinator.requestClear { _, result ->
                    mainHandler.post {
                        preserveInteractiveWebViewDuringClear = false
                        if (generation != null && result == ClientCertPreferenceClearResult.CLEARED) {
                            popupClearLease.complete(generation)
                        }
                        if (result == ClientCertPreferenceClearResult.FAILED) {
                            browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                            settleLoadFeedback()
                            pageLoading = false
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
            preserveInteractiveWebViewDuringClear = false
            if (clientAuthClearRequest.get() == null) {
                preserveWebViewDuringClientAuthClear = false
            }
        }
        if (clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE) {
            popupClearLease.completeCurrent()
        }
    }
    val clientCertPreferenceBlocked =
        !preserveWebViewDuringClientAuthClear && !preserveInteractiveWebViewDuringClear &&
            activePopup == null && !popupClearLease.preserving &&
            (clientCertPreferenceState != ClientCertPreferenceBarrierState.IDLE || clearState.clientAuthPreparing)

    val browserViewBlocked =
        clientCertPreferenceBlocked || clearState.sessionExitInProgress || !desktopStartup.ready

    val activitySaveHost = LocalAfirmaSavePickerHost.current
    val nativeSaveHost = activitySaveHost ?: rememberLocalAfirmaSavePickerHost()
    val nativeSave = remember(context, lifecycleOwner, nativeSaveHost) {
        NativeAfirmaSaveFlow(
            nativeAfirmaScope, ContentResolverSaveDestination(context.contentResolver), nativeSaveHost.ledger,
            awaitForeground = {
                lifecycleOwner.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            }) {
            popupStack.isTop(popupFrame?.token) && activePopup == null &&
                !externalAfirmaActive() &&
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
    }
    DisposableEffect(nativeSave, selectedServiceId, validatedEntryUrl) {
        onDispose { nativeSave.invalidate() }
    }
    LaunchedEffect(nativeSave, nativeSave.pending) {
        while (nativeSave.pending != null) { delay(1_000); nativeSave.tick() }
    }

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
            BrowserOperation.POPUP.takeIf { activePopup != null || !popupStack.isTop(popupFrame?.token) },
            BrowserOperation.CERTIFICATE_PANEL.takeIf { certificatePanelVisible },
            BrowserOperation.IN_PLACE_CLIENT_AUTH.takeIf { pendingInPlaceClientAuth != null },
            BrowserOperation.CLIENT_AUTH_TARGET.takeIf { pendingClientAuthTarget != null },
            BrowserOperation.CERTIFICATE_SELECTION.takeIf { pendingCertificateSelection != null },
            BrowserOperation.LEGACY_AFIRMA.takeIf { pendingRequest != null },
            BrowserOperation.INTERACTIVE_CLIENT_AUTH.takeIf { interactivePrompt != null },
            BrowserOperation.NATIVE_PREPARING.takeIf { preparing },
            BrowserOperation.NATIVE_AFIRMA.takeIf { nativeAfirma.hasPending || nativeSave.hasPending },
            BrowserOperation.NATIVE_FALLBACK.takeIf { nativeFallback.hasPending },
            BrowserOperation.RETRIEVAL.takeIf { retrievalPending },
            BrowserOperation.CLIENT_AUTH_PREPARATION.takeIf { clearState.clientAuthPreparing },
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
                popupStack.isTop(popupFrame?.token) && activePopup == null &&
                    !externalAfirmaActive() && nativeBarrierClear() &&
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
        activePopup = BrowserPopupState(popup.token, popup.entryOrigin, popup.transport, popup.frame)
        popupFrame?.hasVisibleChild = true
    }

    fun nativeDocumentCurrent(owner: WebView, epoch: Long, page: String): Boolean =
        isTopOwner(owner) && normalClientRef.get() != null &&
            navigationEpoch.longValue == epoch && owner.url == page

    fun nativeSourceCurrent(owner: WebView, epoch: Long, page: String): Boolean =
        nativeDocumentCurrent(owner, epoch, page) && popupStack.isTop(popupFrame?.token) &&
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

    fun offerNativeSave(
        token: NativeAfirmaAdmission.Reservation<WebView>,
        page: String,
        request: AfirmaSaveInvocation,
    ): Boolean {
        val scope = relayScopeFor(token.epoch, page)
        var lease: AfirmaRelayStore.ReservationLease? = null
        var resultTransport = try {
            prepareRelayResultTransport(afirmaRelayStore, scope, request.replyEndpoint, request.replySession) {
                lease = it
            }
        } catch (_: Exception) {
            request.close()
            return false
        }
        fun releaseExpectation() {
            lease?.let(afirmaRelayStore::withdraw)
            lease = null
        }
        val offered = nativeSave.offer(request, current = {
            nativeDocumentCurrent(token.owner, token.epoch, page)
        }, onRelease = ::releaseExpectation, transport = {
            if (lease == null) {
                resultTransport = prepareRelayResultTransport(
                    afirmaRelayStore, scope, request.replyEndpoint, request.replySession,
                ) { lease = it }
            }
            resultTransport
        })
        if (!offered) releaseExpectation()
        return offered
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
            is AfirmaServletParseResult.Save -> parsed.invocation.replySession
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
                    is AfirmaServletParseResult.Save -> parsed.invocation.close()
                    else -> Unit
                }
                result
            }
            parsed is AfirmaServletParseResult.Accepted -> prepareNativeAfirma(token, page, parsed.invocation)
            else -> try {
                val accepted = when (parsed) {
                    is AfirmaServletParseResult.Save -> offerNativeSave(token, page, parsed.invocation)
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

    fun clearHiddenClientAuth() {
        synchronized(dedicatedOwnerEpoch) {
            val client = normalClientRef.get()
            if (client != null) client.clearPendingClientAuth() else clientAuthAuthorizer.invalidate()
        }
    }

    val lastClientAuthCertificate = remember { AtomicReference(certificateState?.reference) }
    LaunchedEffect(certificateState?.reference) {
        if (lastClientAuthCertificate.getAndSet(certificateState?.reference) != certificateState?.reference) {
            clearHiddenClientAuth()
        }
    }

    // Mirror state under the shared IO monitor; publish only after leaving it.
    fun incrementNavigationEpoch(publish: Boolean = true) {
        dedicatedOwnerEpoch.advance { navigationEpoch.longValue = it }
        if (publish) publishNavigationEpoch(navigationEpoch.longValue)
    }

    fun advanceNavigationEpoch(nextUrl: String? = null) {
        interactionNotice = null
        if (nextUrl == null) settleLoadFeedback()
        pendingCookieHandoff.getAndSet(null)?.cancel()
        nativeDocumentGate.invalidate()
        cookieView?.thirdPartyCookies?.invalidatePending()
        closePopup()
        nativeRetrieval.invalidate()
        nativeAfirma.invalidate()
        nativeSave.invalidate()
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
        synchronized(dedicatedOwnerEpoch) {
            incrementNavigationEpoch(publish = false)
            if (nextUrl == null) clearHiddenClientAuth()
            if (nextUrl == null) normalClientRef.get()?.retireLoadFeedback()
        }
        if (nextUrl != null && loadFeedback.pending) {
            loadFeedback = loadFeedback.copy(ownerEpoch = navigationEpoch.longValue)
        }
        publishNavigationEpoch(navigationEpoch.longValue)
    }

    fun cancelPendingCertificateSelection(code: dev.junta.firmamobile.signing.SigningErrorCode) {
        pendingCertificateSelection?.reply?.failure(code)
        pendingCertificateSelection = null
    }

    fun rejectIneligibleCertificateSelection(profileId: String, certificate: X509Certificate): Boolean {
        val problem = certificateSelectionProblem(profileId, certificate, Instant.now()) ?: return false
        interactionNotice = resources.getString(problem.hintRes())
        return true
    }

    fun prepareCertificateSelection(
        request: CertificateSelectionBridgeRequest,
        reply: CertificateSelectionReplyChannel,
    ) {
        if (pendingCertificateSelection != null ||
            request.context.profileId != effectiveTopLevelProfileId?.value ||
            request.context.navigationEpoch != navigationEpoch.longValue
        ) {
            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.PROTOCOL_FAILED)
            return
        }
        val identity = currentIdentityProvider()
        if (identity == null) {
            reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED)
            return
        }
        if (rejectIneligibleCertificateSelection(request.context.profileId, identity.certificate)) {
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
        clearState.invalidateClientAuthPreparation()
        clientAuthClearRequest.getAndSet(null)?.let(
            clientCertPreferenceCoordinator::cancelCallback,
        )
    }

    fun requestProcessClientCertPreferenceClear() {
        if (!preserveInteractiveWebViewDuringClear) requestPopupAwarePreferenceClear()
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
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.CANCELLED)
        pendingClientAuthTarget = null
        cancelPendingInPlaceClientAuth()
        clientAuthGrant = null
        inPlaceClientAuthHandlerRef.getAndSet(null)?.abandon()
        val dedicatedClient = dedicatedClientRef.getAndSet(null)
        dedicatedWebViewRef.set(null)
        clearHiddenClientAuth()
        if (dedicatedClient != null) {
            dedicatedClient.abandon()
        } else {
            requestProcessClientCertPreferenceClear()
        }
    }

    fun recoverClientAuthPreparationFailure(requestAnotherClear: Boolean) {
        clearHiddenClientAuth()
        carneJovenPreTlsRetryController.reset()
        cancelClientAuthClearCallback()
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.FAILED)
        pendingClientAuthTarget = null
        clientAuthGrant = null
        val dedicatedClient = dedicatedClientRef.getAndSet(null)
        dedicatedWebViewRef.set(null)
        clearHiddenClientAuth()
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
        settleLoadFeedback()
        pageLoading = false
        webViewRecreationEpoch++
    }

    fun finishConfirmedInPlaceClientAuthAfterNavigation(handler: ClientAuthRequestHandler) {
        if (!inPlaceClientAuthHandlerRef.compareAndSet(handler, null)) return
        if (!handler.delegatePreferenceCleanup()) {
            handler.abandon()
            return
        }
        // Revoke download/handshake authority immediately; cleanup is delegated below while preserving the WebView.
        handler.abandon()
        val generation = if (popupFrame != null || activePopup != null || popupClearLease.preserving) {
            popupClearLease.begin()
        } else null
        preserveWebViewDuringClientAuthClear = true
        val owner = webViewRef.get()
        val epoch = navigationEpoch.longValue
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.post {
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                if (shouldReleasePreservedWebViewAfterClear(
                        result, clientCertPreferenceCoordinator.state.value,
                    )
                ) {
                    preserveWebViewDuringClientAuthClear = false
                }
                if (generation != null && result == ClientCertPreferenceClearResult.CLEARED) {
                    popupClearLease.complete(generation)
                }
                if (!isTopOwner(owner) || epoch != navigationEpoch.longValue) return@post
                if (result == ClientCertPreferenceClearResult.FAILED) {
                    browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                    settleLoadFeedback()
                    pageLoading = false
                }
            }
        }
        clientAuthClearRequest.set(request)
    }

    fun retireClientAuthPreservingWebView() {
        interactiveClientAuth.cancelPending()
        interactiveClientAuth.revokeCachedChoice()
        carneJovenPreTlsRetryController.reset()
        cancelClientAuthClearCallback()
        webViewRef.get()?.isEnabled = true
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.CANCELLED)
        pendingClientAuthTarget = null
        cancelPendingInPlaceClientAuth()
        clientAuthGrant = null
        val retiredInPlace = inPlaceClientAuthHandlerRef.getAndSet(null)
        if (retiredInPlace?.hasProceeded() == true && retiredInPlace.delegatePreferenceCleanup()) {
            retiredInPlace.abandon()
        } else {
            retiredInPlace?.abandon()
        }
        val dedicatedClient = dedicatedClientRef.getAndSet(null)
        dedicatedWebViewRef.set(null)
        clearHiddenClientAuth()
        if (dedicatedClient != null) {
            dedicatedClient.abandon()
        } else if (!preserveInteractiveWebViewDuringClear) {
            val generation = if (popupFrame != null || activePopup != null || popupClearLease.preserving) {
                popupClearLease.begin()
            } else null
            preserveWebViewDuringClientAuthClear = true
            val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
                mainHandler.post {
                    if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                    if (shouldReleasePreservedWebViewAfterClear(
                            result, clientCertPreferenceCoordinator.state.value,
                        )
                    ) {
                        preserveWebViewDuringClientAuthClear = false
                    }
                    if (generation != null && result == ClientCertPreferenceClearResult.CLEARED) {
                        popupClearLease.complete(generation)
                    }
                    if (result == ClientCertPreferenceClearResult.FAILED) {
                        browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                        settleLoadFeedback()
                        pageLoading = false
                    }
                }
            }
            clientAuthClearRequest.set(request)
        }
    }

    fun beginConfirmedInPlaceClientAuthPreparation(
        authorized: AuthorizedClientAuthTarget,
        expectedFingerprint: String,
    ) {
        if (cookieView?.thirdPartyCookies?.admitCertificateOrPopup() != true) return
        cancelClientAuthClearCallback()
        val webView = webViewRef.get()
        val client = normalClientRef.get()
        if (webView == null || client == null) {
            recoverClientAuthPreparationFailure(requestAnotherClear = true)
            return
        }
        browserError = null
        pageLoading = true
        clearState.clientAuthPreparing = true
        preserveWebViewDuringClientAuthClear = true
        webView.isEnabled = false
        val expectedEpoch = navigationEpoch.longValue
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.postAfterCookieCleanup { cleared ->
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@postAfterCookieCleanup
                clearState.clientAuthPreparing = false
                preserveWebViewDuringClientAuthClear = false
                if (!isTopOwner(webView) || expectedEpoch != navigationEpoch.longValue) return@postAfterCookieCleanup
                webView.isEnabled = true
                if (!cleared) {
                    recoverClientAuthPreparationFailure(requestAnotherClear = false)
                    return@postAfterCookieCleanup
                }
                when (result) {
                    ClientCertPreferenceClearResult.CLEARED -> {
                        val stillOwned = isTopOwner(webView) && normalClientRef.get() === client
                        val stillCurrent = authorized.profileId == effectiveTopLevelProfileId &&
                            expectedEpoch == navigationEpoch.longValue && !authorized.isExpiredOrInvalid()
                        val sameIdentity = matchesCertificateFingerprint(currentIdentityProvider(), expectedFingerprint)
                        val validPreparation = stillOwned && stillCurrent && sameIdentity
                        if (!validPreparation || !client.armConfirmedInPlaceClientAuth(
                                authorized, navigationEpoch.longValue, expectedFingerprint,
                            )
                        ) {
                            recoverClientAuthPreparationFailure(requestAnotherClear = true)
                            return@postAfterCookieCleanup
                        }
                        client.admitExplicitNavigation(webView, authorized.source.toASCIIString())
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

    fun armRootCookieHandoff(owner: WebView?, target: ClientAuthGrant?) {
        if (popupFrame != null || activePopup != null || !isTopOwner(owner)) return
        val source = (owner as? TrustedJuntaWebView)?.thirdPartyCookies ?: return
        val epoch = navigationEpoch.longValue
        val recreation = webViewRecreationEpoch
        val normalUrl = pendingNormalUrl.get()
        pendingCookieHandoff.getAndSet(null)?.cancel()
        pendingCookieHandoff.set(source.beginRootHandoff(target?.authorized?.target?.toASCIIString() ?: normalUrl) {
            val sameDestination = clientAuthGrant === target && pendingNormalUrl.get() == normalUrl
            val sameGeneration = navigationEpoch.longValue == epoch && webViewRecreationEpoch == recreation
            sameDestination && sameGeneration && target?.authorized?.isExpiredOrInvalid() != true &&
                popupStack.isTop(null)
        })
    }

    fun beginClientAuthPreparation(grant: ClientAuthGrant) {
        if (cookieView?.thirdPartyCookies?.admitCertificateOrPopup() != true) return
        cancelClientAuthClearCallback()
        clientAuthGrant = null
        browserError = null
        pageLoading = true
        clearState.clientAuthPreparing = true
        preserveWebViewDuringClientAuthClear = true
        interactiveClientAuth.revokeCachedChoice()
        val owner = webViewRef.get()
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.postAfterCookieCleanup { cleared ->
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@postAfterCookieCleanup
                clearState.clientAuthPreparing = false
                preserveWebViewDuringClientAuthClear = false
                if (!isTopOwner(owner) || grant.navigationEpoch != navigationEpoch.longValue) {
                    return@postAfterCookieCleanup
                }
                if (!cleared) {
                    recoverClientAuthPreparationFailure(requestAnotherClear = false)
                    return@postAfterCookieCleanup
                }
                when (result) {
                    ClientCertPreferenceClearResult.CLEARED -> {
                        val stillCurrent = grant.authorized.profileId == effectiveTopLevelProfileId &&
                            grant.navigationEpoch == navigationEpoch.longValue
                        val sameIdentity = matchesCertificateFingerprint(
                            currentIdentityProvider(), grant.expectedCertificateFingerprint,
                        )
                        if (!stillCurrent || !sameIdentity || grant.authorized.isExpiredOrInvalid()) {
                            recoverClientAuthPreparationFailure(requestAnotherClear = true)
                            return@postAfterCookieCleanup
                        }
                        if (popupFrame == null || (owner != null && popupFrame.allowReplacement(owner))) {
                            clientAuthGrant = grant
                            armRootCookieHandoff(owner, grant)
                        }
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
        val preserveTree = popupFrame != null || activePopup != null || popupClearLease.preserving
        val generation = if (preserveTree) popupClearLease.begin() else null
        val request = clientCertPreferenceCoordinator.requestClear { completedRequest, result ->
            mainHandler.post {
                if (!clientAuthClearRequest.compareAndSet(completedRequest, null)) return@post
                clearState.clientAuthPreparing = false
                when (result) {
                    ClientCertPreferenceClearResult.CLEARED -> {
                        browserError = null
                        pageLoading =
                            clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
                        if (pageLoading && !preserveTree) webViewRecreationEpoch++
                        if (preserveTree) {
                            pageLoading = false
                            if (generation != null &&
                                clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
                            ) popupClearLease.complete(generation)
                        }
                    }

                    ClientCertPreferenceClearResult.FAILED -> {
                        browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                        settleLoadFeedback()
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

    @Suppress("LongMethod")
    fun beginClientCertPreferenceRecovery() {
        if (clearState.sessionExitInProgress) return
        clearHiddenClientAuth()
        carneJovenPreTlsRetryController.reset()
        cancelClientAuthClearCallback()
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.CANCELLED)
        pendingClientAuthTarget = null
        cancelPendingInPlaceClientAuth()
        clientAuthGrant = null
        val preserveTree = popupFrame != null || activePopup != null || popupClearLease.preserving
        val preparationGeneration = if (preserveTree) popupClearLease.begin() else null
        if (!preserveTree) pendingNormalUrl.set(validatedEntryUrl)
        browserError = null
        pageLoading = true
        clearState.clientAuthPreparing = true
        val profile = selectedProfile
        val prepareSession: (((Boolean) -> Unit) -> Unit)? = if (profile?.clientAuthPolicy == null) {
            null
        } else {
            { prepared ->
                val sessionClearRequest = clientAuthSessionPrepareLease.begin(selectedServiceId)
                var sessionResult = SiteClearResult.FAILED
                if (preserveTree) {
                    siteDataCleaner.clearProfileSession(profile, webViewCapabilities) { sessionCleared ->
                        mainHandler.post {
                            if (!clientAuthSessionPrepareLease.consume(sessionClearRequest)) return@post
                            siteClearResult = mergeAutomaticSessionClearNotice(siteClearResult, sessionCleared)
                            prepared(sessionCleared != SiteClearResult.FAILED)
                        }
                    }
                } else SessionThirdPartyCookies.transaction(context, { cleared ->
                    mainHandler.post {
                        if (!clientAuthSessionPrepareLease.consume(sessionClearRequest)) return@post
                        val result = if (cleared) sessionResult else SiteClearResult.FAILED
                        siteClearResult = mergeAutomaticSessionClearNotice(siteClearResult, result)
                        prepared(cleared)
                    }
                }) { complete ->
                    siteDataCleaner.clearProfileSession(profile, webViewCapabilities) { sessionCleared ->
                        sessionResult = sessionCleared
                        complete(sessionCleared != SiteClearResult.FAILED)
                    }
                }
            }
        }
        recoverClientCertPreferences(
            prepareProfileSession = prepareSession,
            clearPreferences = ::retryProcessClientCertClear,
            onPreparationFailure = {
                if (preparationGeneration != null &&
                    clientCertPreferenceCoordinator.state.value == ClientCertPreferenceBarrierState.IDLE
                ) popupClearLease.complete(preparationGeneration)
                clearState.clientAuthPreparing = false
                browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
                settleLoadFeedback()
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
        val profileActive = effectiveTopLevelProfileId != null &&
            (popupFrame != null || effectiveTopLevelProfileId == selectedServiceId)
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
        object : BrowserNavigationCallbacks, ExplicitTopLevelNavigationCallbacks {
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
                settleLoadFeedback()
                pageLoading = false
            }

            override fun onBrowserError(error: BrowserErrorCode) = onBrowserError(error, null)

            override fun onBrowserError(error: BrowserErrorCode, retryGetUrl: String?) =
                onBrowserError(error, retryGetUrl, null, null)

            override fun onBrowserError(
                error: BrowserErrorCode,
                retryGetUrl: String?,
                statusCode: Int?,
                requestMethod: String?,
                timedOut: Boolean,
            ) {
                val observed = loadFeedback
                nativeDocumentGate.invalidate()
                cancelNativePreparation()
                nativeRetrieval.invalidate()
                nativeAfirma.invalidate()
                nativeSave.invalidate()
                nativeFallback.invalidate()
                interactiveClientAuth.cancelPending()
                if (error == BrowserErrorCode.SSL_ERROR || error == BrowserErrorCode.SAFE_BROWSING) {
                    cookieView?.thirdPartyCookies?.revokeSession()
                    interactiveClientAuth.revokeCachedChoice()
                }
                if (loadFeedback.observationRevision != observed.observationRevision) return
                hasCommittedMainFrame = false
                browserError = error
                val epoch = navigationEpoch.longValue
                val failed = loadFeedback.copy(ownerEpoch = epoch).fail(
                    expected = observed.token, failedRetryUrl = retryGetUrl,
                    expectedRevision = observed.observationRevision,
                )
                val network = when {
                    error != BrowserErrorCode.NETWORK_ERROR -> PortalNetworkCondition.NONE
                    timedOut -> PortalNetworkCondition.TIMEOUT
                    else -> PortalNetworkCondition.FAILED
                }
                loadFeedback = failed.copy(recovery = failed.recoveryFor(
                    observed.observationRevision, epoch, requestMethod, statusCode, network,
                ))
                pageLoading = false
            }

            override fun onRenderProcessGone(view: WebView) {
                if (webViewRef.get() !== view) return
                crashedViewRef.set(view)
                (view as? TrustedJuntaWebView)?.markRendererGone()
                (view as? TrustedJuntaWebView)?.thirdPartyCookies?.revokeSession()
                if (popupFrame != null) {
                    onPopupWindowClose()
                    return
                }
                // AndroidView release owns synchronous retirement of this view.
                publishWebView(null)
                effectiveTopLevelProfileId = null
                pendingClientAuthTarget = null
                clientAuthGrant = null
                pendingRequest = null
                bridgeAttachmentLease.close()
                relayBridgeAttachmentLease.close()
                abandonClientAuth()
                advanceNavigationEpoch()
                onCancelSigning(SigningCancelReason.NAVIGATION, null)
                hasCommittedMainFrame = false
                browserError = BrowserErrorCode.RENDER_PROCESS_GONE
                settleLoadFeedback()
                pageLoading = false
                webViewRecreationEpoch++
            }

            private fun updateClearNoticesOnNavigation(url: String) {
                val notices = ClearReloadNotices(clearReloadState, siteClearResult, globalClearResult)
                    .onNavigationStarted(url, validatedEntryUrl, suppressEntryAfterFailedSiteClear)
                clearReloadState = notices.phase
                siteClearResult = notices.site
                globalClearResult = notices.global
            }

            override fun onExplicitTopLevelNavigation() {
                dismissClearNoticesForExplicitNavigation()
            }

            override fun onAdmittedRedirectFromDisplayedDocument(url: String) {
                clearReloadState = clearReloadState.onAdmittedRedirect(url, validatedEntryUrl)
            }

            override fun onTopLevelLoadAdmitted(retryUrl: String?, redirect: Boolean) {
                interactionNotice = null
                loadFeedback = (if (redirect) loadFeedback.redirect(retryUrl) else loadFeedback.begin(retryUrl))
                    .copy(ownerEpoch = navigationEpoch.longValue)
                pageLoading = false
                browserError = null
                blockedReason = null
            }

            override fun onTopLevelLoadStarted() = onTopLevelLoadStarted(null)

            override fun onTopLevelLoadStarted(retryGetUrl: String?) {
                interactionNotice = null
                loadFeedback = loadFeedback.started(retryGetUrl).copy(ownerEpoch = navigationEpoch.longValue)
                pageLoading = false
            }

            override fun onTopLevelLoadFailed(error: BrowserErrorCode) {
                hasCommittedMainFrame = false
                browserError = error
                settleLoadFeedback()
                pageLoading = false
                val navId = antiFlashNavigationId.longValue
                antiFlashController.dispatch { onPageFinished(currentUrl, navId) }
            }

            override fun onTopLevelLoadSettled() {
                settleLoadFeedback()
                pageLoading = false
            }

            override fun onTopLevelNavigationStarted(url: String) {
                hasCommittedMainFrame = false
                antiFlashNavigationId.longValue = antiFlashController.dispatch { now ->
                    onPageStarted(url, now)
                }.navigationId
                nativeDocumentGate.invalidate()
                activePopup?.transport?.invalidateDownloads()
                cookieView?.thirdPartyCookies?.invalidatePending()
                ifefWarmupController.onNavigationStarted(url, navigationEpoch.longValue)
                val inPlaceHandler = inPlaceClientAuthHandlerRef.get()
                val inPlaceAction = inPlaceClientAuthNavigationAction(
                    hasHandler = inPlaceHandler != null,
                    hasProceeded = inPlaceHandler?.hasProceeded() == true,
                    isAuthFlowUrl = inPlaceHandler?.isAuthFlowUrl(url) == true,
                )
                if (inPlaceAction == InPlaceClientAuthNavigationAction.CONTINUE_AUTH_FLOW) {
                    closePopup()
                    interactiveClientAuth.onNavigation(
                        webViewRef.get(), navigationEpoch.longValue, navigationEpoch.longValue, url,
                    )
                    pageLoading = false
                    browserError = null
                    blockedReason = null
                    updateClearNoticesOnNavigation(url)
                    return
                }
                if (inPlaceAction == InPlaceClientAuthNavigationAction.RETIRE_PRESERVING_WEBVIEW) {
                    finishConfirmedInPlaceClientAuthAfterNavigation(checkNotNull(inPlaceHandler))
                } else if (inPlaceAction == InPlaceClientAuthNavigationAction.ABANDON) {
                    inPlaceClientAuthHandlerRef.getAndSet(null)?.abandon()
                }
                cancelPendingInPlaceClientAuth()
                pageLoading = false
                browserError = null
                blockedReason = null
                updateClearNoticesOnNavigation(url)
                pendingClientAuthPostBody.getAndSet(null)?.fill(0)
                settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.CANCELLED)
                pendingClientAuthTarget = null
                val previousEffectiveProfileId = effectiveTopLevelProfileId
                effectiveTopLevelProfileId = if (popupFrame == null) {
                    trustController.navigate(url).activeProfileId
                } else verifiedPopupProfile(url)
                if (previousEffectiveProfileId != effectiveTopLevelProfileId) {
                    clientAuthGrant = null
                    pendingRequest = null
                    retireClientAuthPreservingWebView()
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
                hasCommittedMainFrame = true
                val navId = antiFlashNavigationId.longValue
                antiFlashController.dispatch { onPageCommitVisible(url, navId) }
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
                val navId = antiFlashNavigationId.longValue
                antiFlashController.dispatch { onPageFinished(url, navId) }
                val finishedState = clearReloadState.onPageFinished(url, validatedEntryUrl)
                if (clearReloadState != ClearReloadRetentionState.IDLE &&
                    finishedState == ClearReloadRetentionState.IDLE
                ) {
                    updateClearNoticesOnNavigation(url)
                }
                clearReloadState = finishedState
                ifefWarmupController.onPageFinished(url, navigationEpoch.longValue)

                val handler = inPlaceClientAuthHandlerRef.get() ?: return
                if (handler.hasProceeded() && !handler.isAuthFlowUrl(url)) {
                    finishConfirmedInPlaceClientAuthAfterNavigation(handler)
                }
            }
        }
    }

    fun finishSessionClear(
        cleared: Boolean,
        clearResult: SiteClearResult,
        preferenceResult: ClientCertPreferenceClearResult?,
        unbound: Boolean,
    ) {
        settleLoadFeedback()
        siteClearResult = if (cleared) clearResult else SiteClearResult.FAILED
        if (unbound && preferenceResult != null) {
            pageLoading = false
            completeUnboundSessionClear(
                if (cleared) clearResult else SiteClearResult.FAILED,
                checkNotNull(preferenceResult),
                notify = { message ->
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                },
                onPreferenceFailure = { browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES },
                onExitBrowser = onExitBrowser,
            )
            if (!cleared) clearState.sessionExitInProgress = false
        } else if (cleared) {
            if (clearResult == SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE) {
                android.widget.Toast.makeText(
                    context, R.string.browser_clear_session_limited, android.widget.Toast.LENGTH_LONG,
                ).show()
            }
            onExitBrowser()
        } else {
            clearState.sessionExitInProgress = false
            browserError = BrowserErrorCode.CLIENT_CERT_PREFERENCES
            pageLoading = false
        }
    }

    fun clearSession() {
        val clearRequest = clearState.tryBeginSessionClear(selectedServiceId) ?: return
        // Lock immediately; keep network admission closed through both clears.
        onClearSession()
        popupStack.clear()
        val exactUrl = webViewRef.get()?.url ?: currentUrl
        cancelPendingCertificateSelection(
            dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED,
        )
        clientAuthGrant = null
        abandonClientAuth()
        pendingCookieHandoff.set(null)
        advanceNavigationEpoch()
        onCancelSigning(SigningCancelReason.CERTIFICATE_LOCKED, null)
        pendingRequest = null
        val profile = selectedProfile
        globalClearResult = null
        var clearResult = SiteClearResult.FAILED
        var preferenceResult: ClientCertPreferenceClearResult? = null
        SessionThirdPartyCookies.transaction(context, { cleared ->
            if (sessionDataClearLease.consume(clearRequest)) {
                finishSessionClear(cleared, clearResult, preferenceResult, profile == null)
            }
        }) { complete ->
            val afterSite: (SiteClearResult) -> Unit = { result ->
                clearResult = result
                clientCertPreferenceCoordinator.requestClear { _, certResult ->
                    mainHandler.post {
                        preferenceResult = certResult
                        complete(result != SiteClearResult.FAILED &&
                            certResult == ClientCertPreferenceClearResult.CLEARED)
                    }
                }
            }
            if (profile == null) {
                afterSite(runCatching {
                    siteDataCleaner.clearOrigin(URI(exactUrl), webViewCapabilities)
                }.getOrDefault(SiteClearResult.FAILED))
            } else {
                siteDataCleaner.compatibility.clearProfileSessionInTransaction(
                    profile, webViewCapabilities, callback = afterSite,
                )
            }
        }
    }

    fun deleteAllBrowserData() {
        if (clearState.siteClearInProgress || clearState.globalClearInProgress) return
        suppressEntryAfterFailedSiteClear = false
        clientAuthGrant = null
        abandonClientAuth()
        val cookieHandoff = pendingCookieHandoff.getAndSet(null)
        advanceNavigationEpoch()
        onCancelSigning(SigningCancelReason.NAVIGATION, null)
        pendingRequest = null
        siteClearResult = null
        globalClearResult = null
        val webView = webViewRef.get()
        if (webView == null) {
            cookieHandoff?.cancel()
            globalDataClearLease.invalidate()
            globalClearResult = false
        } else {
            webView.stopLoading()
            val cacheCleared = runCatching { webView.clearCache(true) }.isSuccess
            val clearRequest = globalDataClearLease.begin(webView)
            val historyAndFormCleared = runCatching {
                webView.clearHistory()
                webView.clearFormData()
            }.isSuccess
            clearState.globalClearInProgress = true
            // The old owner is retired by the purge; a failed outcome must not
            // reload its portal through a fresh factory instead.
            suppressEntryAfterFailedSiteClear = true
            SessionThirdPartyCookies.transaction(context, { cleared ->
                if (globalDataClearLease.consume(clearRequest)) {
                    clearState.globalClearInProgress = false
                    if (webViewRef.get() == null || webViewRef.get() === clearRequest.owner) {
                        globalClearResult = cleared
                        clearReloadState = if (cleared) ClearReloadRetentionState.AWAITING_RELOAD_FINISH
                        else ClearReloadRetentionState.IDLE
                        if (!cleared) settleLoadFeedback()
                        suppressEntryAfterFailedSiteClear = !cleared
                        if (!cleared) pageLoading = false
                        webViewRecreationEpoch++
                    }
                }
            }, forceCookiePurge = true) { complete ->
                siteDataCleaner.compatibility.clearAfterCompatibilityPurge {
                    complete(it && cacheCleared && historyAndFormCleared)
                }
            }
        }
    }

    @Suppress("LongMethod")
    fun retireOwnedWebView(webView: TrustedJuntaWebView, replacing: Boolean, final: Boolean) {
        val retiringFrame = final || (popupFrame != null && !replacing)
        val handoff = !retiringFrame && (clientAuthGrant != null || pendingNormalUrl.get() != null)
        val retiredEpoch = synchronized(dedicatedOwnerEpoch) {
            if (!webViewRef.compareAndSet(webView, null)) return
            dedicatedOwnerEpoch.bind(null)
            val epoch = dedicatedOwnerEpoch()
            if (!handoff) incrementNavigationEpoch(publish = false)
            val retiredNormalClient = normalClientRef.getAndSet(null)
            if (retiredNormalClient != null) {
                retiredNormalClient.retireLoadFeedback()
                retiredNormalClient.clearPendingClientAuth()
            }
            else clientAuthAuthorizer.invalidate()
            epoch
        }
        settleLoadFeedback()
        pageLoading = false
        val inPlaceHandler = inPlaceClientAuthHandlerRef.getAndSet(null)
        val dedicatedClient = if (dedicatedWebViewRef.compareAndSet(webView, null)) {
            dedicatedClientRef.getAndSet(null)
        } else null
        val pendingChallenge = pendingInPlaceClientAuth
        val pendingSelection = pendingCertificateSelection
        pendingInPlaceClientAuth = null
        pendingCertificateSelection = null
        pendingClientAuthTarget = null
        pendingClientAuthTargetEpoch = -1L
        if (!handoff) clientAuthGrant = null
        if (retiringFrame || clientAuthGrant == null) {
            pendingClientAuthPostBody.getAndSet(null)?.fill(0)
            settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.CANCELLED)
        }
        if (retiringFrame) pendingNormalUrl.set(null)
        pendingRequest = null
        preserveWebViewDuringClientAuthClear = false
        cleanupPopupStages(
            { if (retiringFrame) cancelClientAuthClearCallback() },
            { if (retiringFrame) clearState.invalidateSessionClear() },
            { if (retiringFrame) clearState.invalidateGlobalClear() },
            { carneJovenPreTlsRetryController.reset() },
            { pendingChallenge?.request?.ignore() },
            { pendingSelection?.reply?.failure(dev.junta.firmamobile.signing.SigningErrorCode.PROTOCOL_FAILED) },
            { interactiveClientAuth.cancelPending() },
            { interactiveClientAuth.revokeDownloadLease() },
            { interactiveClientAuth.revokeCachedChoice() },
            { inPlaceHandler?.abandon() },
            { dedicatedClient?.abandon() },
            { nativeDocumentGate.invalidate() },
            { cancelNativePreparation() },
            { nativeAdmission.clear() },
            { nativeConsentSource.set(null) },
            { nativeRetrievalSource.set(null) },
            { nativeSave.invalidate() },
            { nativeRetrieval.invalidate() },
            { nativeAfirma.invalidate() },
            { nativeFallback.invalidate() },
            { afirmaRelayStore.invalidate(retiredEpoch) },
            { publishWebView(null) },
        )
    }

    fun releaseWebView(webView: TrustedJuntaWebView, final: Boolean = false) {
        if (!webView.beginNativeRelease()) return
        if (cookieView === webView) cookieView = null
        val replacing = !final && popupFrame?.consumeReplacement(webView) == true
        try {
            cleanupPopupStages(
                { retireOwnedWebView(webView, replacing, final) },
                {
                    val token = pendingCookieHandoff.get()
                    if (final || !webView.thirdPartyCookies.retireForHandoff(token)) {
                        webView.thirdPartyCookies.reset(close = true)
                    }
                },
                { if (!replacing && popupFrame?.owns(webView) == true) popupStack.remove(popupFrame.token) },
                { if (webViewRef.get() == null) closePopup(restoreOwner = false) },
                { popupFrame?.forget(webView) },
                { bridgeAttachmentLease.release(webView) },
                { relayBridgeAttachmentLease.release(webView) },
            )
        } finally {
            // Logical ownership and all secrets are revoked before native destruction.
            mainHandler.post {
                cleanupPopupStages(
                    { (webView.parent as? ViewGroup)?.removeView(webView) },
                    {
                        val rendererCrashed = crashedViewRef.compareAndSet(webView, null)
                        if (!rendererCrashed && !webView.rendererGone && !webView.isNativeReleased) {
                            webView.stopLoading()
                        }
                    },
                    { webView.destroy() },
                )
            }
        }
    }

    fun goBack() {
        val webView = webViewRef.get()
        val canReuse = (webView as? TrustedJuntaWebView)?.thirdPartyCookies?.requiresReplacement != true
        val hasHistory = canReuse && popupStack.isTop(popupFrame?.token) && webView?.canGoBack() == true
        val action = popupStack.backAction(popupFrame?.token, hasHistory)
        if (action == PopupBackAction.IGNORE) return
        dismissClearNoticesForExplicitNavigation()
        if (clientAuthGrant != null) {
            pendingNormalUrl.set(validatedEntryUrl)
            clientAuthGrant = null
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.NAVIGATION, null)
            // A consumed Chromium handoff cannot recreate a dedicated TLS view.
            if (popupFrame != null) onExitBrowser()
            return
        }
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.CANCELLED)
        advanceNavigationEpoch()
        onCancelSigning(SigningCancelReason.NAVIGATION, null)
        if (action == PopupBackAction.HISTORY) {
            val epoch = navigationEpoch.longValue
            SessionThirdPartyCookies.afterCleanup { cleared ->
                if (cleared && isTopOwner(webView) && navigationEpoch.longValue == epoch) {
                    reserveBackNavigation(webView)
                    webView?.goBack()
                }
            }
        } else {
            abandonClientAuth()
            pendingClientAuthTarget = null
            cookieView?.thirdPartyCookies?.reset(close = true)
            onExitBrowser()
        }
    }

    BackHandler(enabled = activePopup == null, onBack = ::goBack)
    DisposableEffect(selectedServiceId, clientCertPreferenceCoordinator) {
        onDispose {
            cleanupPopupStages(
                { pendingCookieHandoff.getAndSet(null)?.cancel() },
                { (webViewRef.get() as? TrustedJuntaWebView)?.let { releaseWebView(it, final = true) } },
                { nativeDocumentGate.invalidate() },
                { cancelNativePreparation() },
                { nativeRetrieval.invalidate() },
                { nativeAfirma.invalidate() },
                { nativeSave.invalidate() },
                { nativeFallback.invalidate() },
                { interactiveClientAuth.close() },
                { if (popupFrame == null) abandonClientAuth() },
                { cancelClientAuthClearCallback() },
                { clearState.invalidateSessionClear() },
                { clearState.invalidateGlobalClear() },
                { clearState.invalidateSiteClear() },
                { if (popupStack.isTop(popupFrame?.token)) onCancelSigning(SigningCancelReason.BACKGROUND, null) },
                { bridgeAttachmentLease.close() },
                { relayBridgeAttachmentLease.close() },
            )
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
            if (event == Lifecycle.Event.ON_PAUSE) {
                cookieView?.thirdPartyCookies?.invalidatePending()
                if (activePopup?.requiresConfirmation == true) closePopup()
            }
            if (event == Lifecycle.Event.ON_STOP) {
                wasBackgrounded = true
                val expectedReturn = popupStack.externalReturn.onStop(currentMayRetainExternalReturn)
                pendingCookieHandoff.getAndSet(null)?.cancel()
                cookieView?.thirdPartyCookies?.onBackground(expectedReturn)
                if (!expectedReturn) {
                    popupTransport?.invalidateDownloads()
                    closePopup()
                }
                cancelNativePreparation()
                nativeSave.onBackground(expectedReturn)
                nativeRetrieval.onBackground()
                nativeAfirma.onBackground(expectedReturn)
                interactiveClientAuth.onBackground(expectedReturn)
                val hadClientAuthState = pendingClientAuthTarget != null ||
                    normalClientRef.get()?.hasPendingClientAuth() == true ||
                    pendingInPlaceClientAuth != null ||
                    inPlaceClientAuthHandlerRef.get() != null ||
                    clientAuthGrant != null ||
                    clearState.clientAuthPreparing ||
                    currentClientCertPreferenceState != ClientCertPreferenceBarrierState.IDLE
                retainedLegacyState = hadClientAuthState && expectedReturn
                retainedFingerprint = if (retainedLegacyState) {
                    currentIdentityProvider()?.let(::certificateSelectionFingerprint)
                } else null
                val preservingClear = preserveInteractiveWebViewDuringClear || popupClearLease.preserving
                val revokeLegacy = hadClientAuthState && !expectedReturn
                if (!expectedReturn) clearHiddenClientAuth()
                if (revokeLegacy && !preservingClear && popupStack.isTop(popupFrame?.token)) {
                    revokeLegacyBackgroundFlow()
                }
            } else if (event == Lifecycle.Event.ON_START && wasBackgrounded) {
                wasBackgrounded = false
                // The tree return boundary consumes once; every observer sees
                // the same decision regardless of lifecycle callback order.
                val returnStillValid = popupStack.externalReturn.onStart(currentConsumeExternalReturn)
                if (!returnStillValid) nativeSave.invalidate()
                cookieView?.thirdPartyCookies?.onBackground(returnStillValid)
                if (!returnStillValid) {
                    popupTransport?.invalidateDownloads()
                    closePopup()
                }
                nativeRetrieval.onForeground()
                nativeAfirma.onForeground(returnStillValid)
                interactiveClientAuth.onForeground(returnStillValid)
                val sameIdentity = !retainedLegacyState ||
                    retainedFingerprint == currentIdentityProvider()?.let(::certificateSelectionFingerprint)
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
    // Synchronous one-shot argument, set only by an explicit Retry click.
    var explicitRetryUrl: String? = null
    fun reloadBrowser() {
        if (clearState.siteClearInProgress || clearState.globalClearInProgress) return
        val pendingGet = explicitRetryUrl
        explicitRetryUrl = null
        dismissClearNoticesForExplicitNavigation()
        val retryFailedClear = suppressEntryAfterFailedSiteClear
        loadFeedback = loadFeedback.retire()
        suppressEntryAfterFailedSiteClear = false
        val leavingClientAuth = clientAuthGrant != null
        if (leavingClientAuth) {
            pendingNormalUrl.set(validatedEntryUrl)
            clientAuthGrant = null
            abandonClientAuth()
        }
        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
        settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.CANCELLED)
        pendingClientAuthTarget = null
        advanceNavigationEpoch()
        onCancelSigning(SigningCancelReason.RELOAD, null)
        browserError = null
        if (!leavingClientAuth) {
            val view = webViewRef.get()
            val epoch = navigationEpoch.longValue
            SessionThirdPartyCookies.afterCleanup { cleared ->
                if (cleared && isTopOwner(view) && navigationEpoch.longValue == epoch) {
                    val trusted = view as? TrustedJuntaWebView
                    if (trusted?.thirdPartyCookies?.requiresReplacement == true) {
                        if (popupFrame != null) {
                            onPopupWindowClose()
                        } else {
                            // A closed cookie owner cannot reload or replay history.
                            // Only an explicit GET retry or the validated portal start may be loaded.
                            pendingCookieHandoff.getAndSet(null)?.cancel()
                            pendingNormalUrl.set(pendingGet ?: validatedEntryUrl)
                            webViewRecreationEpoch++
                        }
                        return@afterCleanup
                    }
                    trusted?.setDesktopSite(desktopStartup.mode == true)
                    val target = view?.url
                    // Reloading a still-displayed previous page is not a retry of a stalled GET.
                    val retryTarget = when {
                        retryFailedClear -> validatedEntryUrl
                        pendingGet != null -> pendingGet
                        (target.isNullOrBlank() || (view as? TrustedJuntaWebView)?.hasStartedNetwork == false) &&
                            popupTransport == null -> validatedEntryUrl
                        else -> null
                    }
                    reserveKnownNavigation(view, retryTarget ?: target, retryAsGet = retryTarget != null)
                    if (retryTarget != null) view?.loadUrl(retryTarget) else view?.reload()
                }
            }
        }
    }
    fun applyDesktopToggle() {
        val enabled = desktopStartup.toggle()
        desktopPreferences.rememberMode(selectedServiceId, enabled, isPopup = popupTransport != null)
        if (webViewRef.get() != null) reloadBrowser()
    }
    fun activeRecovery(): PortalRecoveryFeedback? {
        val epoch = navigationEpoch.longValue
        return loadFeedback.recovery.takeIf { loadFeedback.ownerEpoch == epoch }
            ?: loadFeedback.recoveryFor(
                loadFeedback.observationRevision, epoch,
                "GET".takeIf { loadFeedback.retryTarget(epoch) != null },
            )
    }
    fun retryBrowser(portalStartFallback: String? = null) {
        explicitRetryUrl = activeRecovery()?.retryGetUrl ?: portalStartFallback ?: return
        reloadBrowser()
    }
    Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().then(
        if (activePopup?.requiresConfirmation == false) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier,
    )) {
    val consentOwner = cookieView
    val wave1MenuActions = rememberWave1BrowserMenuActions(
        page = Wave1BrowserPageContext(
            currentUrl = currentUrl,
            certificateAvailable = certificateState != null,
            hasBrowserError = browserError != null,
            webViewProvider = { webViewRef.get() },
            isMainFrameCommitted = hasCommittedMainFrame,
            isLoading = pageLoading,
            hasTlsError = browserError == BrowserErrorCode.SSL_ERROR,
            navigationGeneration = navigationEpoch.longValue,
            isPopup = popupTransport != null,
            pageIdentity = "${if (popupTransport != null) "popup" else "main"}:$webViewRecreationEpoch:" +
                "${effectiveTopLevelProfileId?.value.orEmpty()}:${antiFlashNavigationId.longValue}",
        ),
        callbacks = Wave1BrowserMenuCallbacks(
            siteDataCleaner = siteDataCleaner,
            capabilitiesProvider = { webViewCapabilities },
            onReloadAfterHotSwitch = ::reloadBrowser,
            onNotice = { interactionNotice = it },
        ),
    )
    Wave1BrowserConsentDialogs(wave1MenuActions)
    CompositionLocalProvider(LocalWave1BrowserMenuActions provides wave1MenuActions) {
    BrowserLayout(
        clearCurrentOriginOnly = selectedServiceId == null,
        cookieCompatibility = cookieView?.thirdPartyCookies,
        cookieNavigationEpoch = { navigationEpoch.longValue },
        cookieConsentAllowed = {
            isTopOwner(consentOwner) &&
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                !certificatePanelVisible && nativeBarrierClear() &&
                !operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.EXTERNAL_APP)
        },
        currentUrl = currentUrl,
        profileName = currentResolution?.takeIf {
            isEffectiveProfileOrigin && it.origin in it.profile.initiatorOrigins
        }?.profile?.displayName,
        certificateOwner = certificateState?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
        certificateAvailable = certificateState != null,
        onOpenInBrowser = {
            cookieView?.thirdPartyCookies?.invalidatePending()
            webViewRef.get()?.url?.let { callbacks.openExternal(Uri.parse(it)) }
        },
        onBack = ::goBack,
        onHome = {
            dismissClearNoticesForExplicitNavigation()
            clientAuthGrant = null
            pendingClientAuthTarget = null
            abandonClientAuth()
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.NAVIGATION, null)
            cookieView?.thirdPartyCookies?.reset(close = true)
            onExitBrowser()
        },
        onReload = ::reloadBrowser,
        desktopSite = desktopStartup.mode == true,
        onToggleDesktopSite = {
            val owner = webViewRef.get()
            if (owner == null) applyDesktopToggle()
            else desktopReloadOwner = owner to navigationEpoch.longValue
        },
        onChangeCertificate = {
            val hiddenOrPreparing =
                normalClientRef.get()?.hasPendingClientAuth() == true || clearState.clientAuthPreparing
            clearHiddenClientAuth()
            interactiveClientAuth.cancelPending()
            interactiveClientAuth.revokeCachedChoice()
            cancelPendingCertificateSelection(
                dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED,
            )
            val hasVisibleGrant = clientAuthGrant != null || inPlaceClientAuthHandlerRef.get() != null ||
                pendingClientAuthTarget != null || pendingInPlaceClientAuth != null
            if (hasVisibleGrant || hiddenOrPreparing) {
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
            if (clearState.siteClearInProgress || clearState.globalClearInProgress) return@BrowserLayout
            val exactUrl = webViewRef.get()?.url ?: currentUrl
            clearState.siteClearInProgress = true
            suppressEntryAfterFailedSiteClear = true
            clientAuthGrant = null
            abandonClientAuth()
            pendingCookieHandoff.set(null)
            advanceNavigationEpoch()
            onCancelSigning(SigningCancelReason.NAVIGATION, null)
            pendingRequest = null
            globalClearResult = null
            val clearRequest = siteDataClearLease.begin(Unit)
            var result = SiteClearResult.FAILED
            SessionThirdPartyCookies.transaction(context, { cleared ->
                if (siteDataClearLease.consume(clearRequest)) {
                    clearState.siteClearInProgress = false
                    completeCurrentSiteClear(
                        clear = { if (cleared) result else SiteClearResult.FAILED },
                        publish = {
                            siteClearResult = it
                            suppressEntryAfterFailedSiteClear = it == SiteClearResult.FAILED
                            clearReloadState = if (it != SiteClearResult.FAILED) {
                                ClearReloadRetentionState.AWAITING_RELOAD_FINISH
                            } else ClearReloadRetentionState.IDLE
                        },
                        reload = { webViewRecreationEpoch++ },
                        onFailure = {
                            settleLoadFeedback()
                            pageLoading = false
                            if (webViewRef.get() == null) webViewRecreationEpoch++
                        },
                    )
                }
            }) { complete ->
                result = runCatching {
                    siteDataCleaner.clearOrigin(URI(exactUrl), webViewCapabilities)
                }.getOrDefault(SiteClearResult.FAILED)
                complete(result != SiteClearResult.FAILED)
            }
        },
        onClearSession = popupFrame?.resetSession ?: ::clearSession,
        onDeleteAllBrowserData = popupFrame?.deleteAllBrowserData ?: ::deleteAllBrowserData,
    ) { modifier ->
        Column(modifier = modifier) {
            val recovery = activeRecovery()
            val displayedRevision = loadFeedback.observationRevision
            val displayedError = browserError
            BrowserPageStatus(
                state = BrowserPageStatusState(
                    compatibilityError = compatibilityError,
                    blockedReason = blockedReason,
                    browserError = browserError,
                    clientCertPreferenceState = clientCertPreferenceState,
                    siteClearResult = siteClearResult,
                    globalClearResult = globalClearResult,
                    clientAuthPreparing = clearState.clientAuthPreparing,
                    pageLoading = pageLoading || loadFeedback.pending || !desktopStartup.ready,
                    slowLoad = loadFeedback.slow,
                    recovery = recovery,
                    retryAllowed = recovery?.retryGetUrl != null,
                    interactionNotice = displayedNotice,
                    dedicatedClientAuth = clientAuthGrant != null,
                ),
                onRecoverClientCertPreferences = { beginClientCertPreferenceRecovery() },
                onRetrySlowLoad = {
                    if (loadFeedback.observationRevision == displayedRevision) retryBrowser()
                },
                diagnosticUrl = loadFeedback.retryTarget(navigationEpoch.longValue) ?: currentUrl,
                onRetryBrowserError = retry@{
                    val returnToStart = canReturnToPortalStart(browserError, clientAuthGrant != null)
                    val retryAvailable = activeRecovery()?.retryGetUrl != null || returnToStart
                    if (loadFeedback.observationRevision != displayedRevision || browserError != displayedError ||
                        !retryAvailable
                    ) return@retry
                    dismissClearNoticesForExplicitNavigation()
                    onCancelSigning(SigningCancelReason.RELOAD, null)
                    browserError = null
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
                        retryBrowser(validatedEntryUrl.takeIf { returnToStart })
                    }
                },
            )
            BrowserGuidedScenarioOverlay(currentUrl = currentUrl)
            if (!browserViewBlocked) key(
                selectedServiceId,
                validatedEntryUrl,
                clientAuthGrant != null,
                webViewRecreationEpoch,
            ) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    factory = {
                    pendingCookieHandoff.get()?.let {
                        (webViewRef.get() as? TrustedJuntaWebView)?.let { old -> releaseWebView(old) }
                    }
                    val cookieHandoff = pendingCookieHandoff.getAndSet(null)
                    TrustedJuntaWebView(context, popupParentCookies, cookieHandoff).also { webView ->
                        Wave1BrowserWiring.applyWebViewAntiFlashBackground(webView, darkTheme, antiFlashSurfaceArgb)
                        hasCommittedMainFrame = false
                        antiFlashNavigationId.longValue = antiFlashController.dispatch { now ->
                            onPageStarted(currentUrl, now)
                        }.navigationId
                        webView.setDesktopSite(checkNotNull(desktopStartup.mode))
                        webView.layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        (webViewRef.get() as? TrustedJuntaWebView)?.let { releaseWebView(it) }
                        webViewRef.set(webView)
                        if (popupFrame?.bind(webView) { releaseWebView(webView) } == false) return@also
                        dedicatedOwnerEpoch.bind(webView)
                        cookieView = webView
                        webView.thirdPartyCookies.profileHint = selectedServiceId
                        if (popupTransport?.attached == true && popupParentCookies != null &&
                            !webView.thirdPartyCookies.admitPopupAttachment(popupParentCookies)
                        ) {
                            mainHandler.post { if (isTopOwner(webView)) onPopupWindowClose() }
                            return@also
                        }
                        webView.onCookieCleanupRetired = {
                            if (webViewRef.get() === webView) {
                                // A purge is not an authorized TLS replacement. The old
                                // physical owner is kept until this retirement callback.
                                clientAuthGrant = null
                                pendingNormalUrl.set(null)
                                releaseWebView(webView)
                                if (popupFrame == null) {
                                    pendingNormalUrl.set(webView.thirdPartyCookies.restartUrl ?: validatedEntryUrl)
                                    if (!clearState.globalClearInProgress && !clearState.siteClearInProgress) {
                                        webViewRecreationEpoch++
                                    }
                                }
                            }
                        }
                        webView.uploadChooserOutcomeListener = { outcome ->
                            if (isTopOwner(webView)) {
                                UploadChooserFeedback.from(outcome)?.let { feedback ->
                                    interactionNotice = feedback.maxFiles?.let { max ->
                                        resources.getString(feedback.messageRes, max)
                                    } ?: resources.getString(feedback.messageRes)
                                }
                            }
                        }
                        webView.popupBlockListener = { owner, reason ->
                            if (isTopOwner(owner)) {
                                interactionNotice = resources.getString(R.string.wave13_popup_title) + "\n" +
                                    resources.getString(popupBlockNextStep(reason))
                            }
                        }
                        onShowFileChooser?.let { chooser ->
                            webView.setFileChooserListener { owner, callback, params ->
                                if (isTopOwner(owner)) {
                                    interactionNotice = null
                                    chooser(owner, callback, params)
                                } else false
                            }
                        }
                        webView.setDocumentDownloadLauncher(
                            canRespond = {
                                popupStack.isTop(popupFrame?.token) && activePopup == null &&
                                    !externalAfirmaActive() && webViewRef.get() === webView &&
                                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                    !certificatePanelVisible && currentSigningState is SigningUiState.Idle &&
                                    !nativeAdmission.isPreparing && !nativeAfirma.hasPending &&
                                    !nativeSave.hasPending &&
                                    !nativeFallback.hasPending && !nativeRetrieval.hasPending &&
                                    interactivePrompt == null && pendingRequest == null && pendingCertificateSelection == null &&
                                    pendingInPlaceClientAuth == null && pendingClientAuthTarget == null &&
                                    !clearState.clientAuthPreparing &&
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
                            create = PopupWindowRequest popupRequest@{ owner, _, userGesture, message ->
                                val isForegroundOwner = owner === webViewRef.get() &&
                                    owner.hasWindowFocus() && owner.isShown &&
                                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                                val block = popupStack.blockReason(
                                    popupFrame?.token, isForegroundOwner,
                                    operationState(nativeRetrieval.hasPending).blocks(BrowserAdmission.POPUP_REQUEST),
                                )
                                if (block != null) return@popupRequest PopupWindowDecision.Blocked(block)
                                if (!webView.thirdPartyCookies.admitCertificateOrPopup()) {
                                    return@popupRequest PopupWindowDecision.Blocked(
                                        PopupBlockReason.OPERATION_IN_PROGRESS,
                                    )
                                }
                                val page = dev.junta.firmamobile.browser.PublicBrowserAddress.parseNavigation(owner.url ?: "")
                                    ?: return@popupRequest PopupWindowDecision.Blocked(
                                        PopupBlockReason.MISSING_VALID_OWNER_URL,
                                    )
                                val token = popupLease.reserve(
                                    owner, navigationEpoch.longValue, requiresConfirmation = !userGesture,
                                ) ?: return@popupRequest PopupWindowDecision.Blocked(PopupBlockReason.LEASE_UNAVAILABLE)
                                val transfer = BrowserPopupTransport.create(
                                    owner,
                                    message,
                                    initialDesktopSite = desktopStartup.mode == true,
                                ) {
                                    activePopup?.token == token && activePopup?.requiresConfirmation == false &&
                                        popupLease.canAttach(token) &&
                                        !operationState(nativeRetrieval.hasPending)
                                            .blocks(BrowserAdmission.POPUP_CONFIRMATION) &&
                                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                                }
                                if (transfer == null) {
                                    popupLease.release(token)
                                    return@popupRequest PopupWindowDecision.Blocked(PopupBlockReason.LEASE_UNAVAILABLE)
                                }
                                val frame = BrowserPopupFrame(
                                    popupStack, token, popupClearLease,
                                    popupFrame?.resetSession ?: ::clearSession,
                                    popupFrame?.deleteAllBrowserData ?: ::deleteAllBrowserData,
                                )
                                if (!popupStack.push(popupFrame?.token, token) { restore ->
                                        retirePopup(token, restore)
                                    }
                                ) {
                                    popupLease.release(token)
                                    transfer.cancel()
                                    // The null handoff has already completed Chromium's message.
                                    return@popupRequest PopupWindowDecision.Handled
                                }
                                transfer.prepareDownloads(navigationEpoch.longValue) {
                                    navigationEpoch.longValue.takeIf {
                                        popupLease.isCurrent(token) && popupStack.isTop(token)
                                    }
                                }
                                activePopup = BrowserPopupState(
                                    token, URI("https", null, page.host, page.port, null, null, null), transfer, frame,
                                    requiresConfirmation = !userGesture,
                                )
                                popupFrame?.hasVisibleChild = userGesture
                                PopupWindowDecision.Handled
                            },
                            close = { window -> if (popupTransport != null && webViewRef.get() === window) onPopupWindowClose() },
                            allowScriptedWindows = true,
                        )
                        // WebChromeClient progress carries no navigation identity.
                        // Only admitted navigation and accepted main-frame callbacks own feedback.
                        val tlsGrant = clientAuthGrant
                        if (tlsGrant == null) {
                            publishWebView(browserWebViewForSigning(webView, dedicated = false))
                            val client = JuntaWebViewClient(
                                callbacks = callbacks,
                                logger = logger,
                                navigationPolicy = navigationPolicy,
                                clientAuthAuthorizer = clientAuthAuthorizer,
                                activeProfileId = { effectiveTopLevelProfileId.takeIf { isTopOwner(webView) } },
                                currentNavigationEpoch = dedicatedOwnerEpoch,
                                isActiveWebView = { candidate -> webViewRef.get() === candidate },
                                onExternalAppRequest = { owner, target ->
                                    val busy = operationState(nativeRetrieval.hasPending)
                                        .blocks(BrowserAdmission.EXTERNAL_APP)
                                    cookieView?.thirdPartyCookies?.invalidatePending()
                                    val handled = !busy && isTopOwner(owner) &&
                                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                        currentExternalAppRequest?.invoke(owner, target) == true
                                    if (handled) retireExternalLoadFeedback()
                                    handled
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
                                    if (busy || !webView.thirdPartyCookies.admitCertificateOrPopup()) request.ignore() else {
                                        interactiveClientAuth.offer(
                                            owner, navigationEpoch.longValue,
                                            owner.url ?: validatedEntryUrl, request,
                                        )
                                    }
                                },
                                onClientAuthTarget = { authorized, expectedEpoch ->
                                    val profileMatches = authorized.profileId == effectiveTopLevelProfileId
                                    val nativeReady = nativeBarrierClear() && !nativeAdmission.isPreparing
                                    val ownerMatches = isTopOwner(webView) &&
                                        dedicatedOwnerEpoch() == expectedEpoch
                                    val canPrepare = profileMatches && ownerMatches && nativeReady
                                    if (canPrepare && webView.thirdPartyCookies.admitCertificateOrPopup()) {
                                        pendingClientAuthPostBody.getAndSet(null)?.fill(0)
                                        settlePendingEuskadiClientAuth(
                                            EuskadiClientAuthPostSettlementStatus.CANCELLED,
                                        )
                                        pendingClientAuthTargetEpoch = expectedEpoch
                                        pendingClientAuthTarget = authorized
                                    } else if (ownerMatches) {
                                        logger.recordPortalCallback(
                                            "client-auth-target-dropped-profile",
                                            authorized.target.host.orEmpty(),
                                        )
                                        carneJovenPreTlsRetryController.reset()
                                        clearHiddenClientAuth()
                                    }
                                },
                                onPreconfirmedClientAuthNetworkTimeout = retry@{
                                        authorized, expectedEpoch, fingerprint ->
                                    if (nativeAdmission.isPreparing || dedicatedOwnerEpoch() != expectedEpoch) {
                                        return@retry false
                                    }
                                    val retrySource = carneJovenPreTlsRetryController.nextSource(authorized)
                                        ?: return@retry false
                                    val liveWebView = webViewRef.get()
                                    val liveClient = normalClientRef.get()
                                    val ownerMatches = isTopOwner(liveWebView) && liveWebView === webView
                                    if (!ownerMatches || liveClient == null ||
                                        authorized.profileId != effectiveTopLevelProfileId
                                    ) {
                                        carneJovenPreTlsRetryController.reset()
                                        return@retry false
                                    }
                                    val refreshed = authorized.refreshedAfterUserConfirmation()
                                    val sameIdentity =
                                        matchesCertificateFingerprint(currentIdentityProvider(), fingerprint)
                                    if (!sameIdentity || !liveClient.armConfirmedInPlaceClientAuth(
                                            refreshed,
                                            expectedEpoch,
                                            fingerprint,
                                        )
                                    ) {
                                        carneJovenPreTlsRetryController.reset()
                                        return@retry false
                                    }
                                    browserError = null
                                    pageLoading = true
                                    webView.stopLoading()
                                    if (dedicatedOwnerEpoch() != expectedEpoch || !isTopOwner(webView)) {
                                        return@retry false
                                    }
                                    liveClient.admitExplicitNavigation(webView, retrySource.toASCIIString())
                                    webView.loadUrl(retrySource.toASCIIString())
                                    true
                                },
                                isConfirmedClientAuthReturnUrl = { rawUrl ->
                                    inPlaceClientAuthHandlerRef.get()?.isAuthFlowUrl(rawUrl) == true
                                },
                                resolveConfirmedClientAuthContinuationUrl = { rawUrl ->
                                    inPlaceClientAuthHandlerRef.get()?.let { handler ->
                                        handler.resolveRequestContinuation(rawUrl)?.let { target ->
                                            target to handler.expectedCertificateFingerprint
                                        }
                                    }
                                },
                                onInPlaceClientAuthChallenge = onInPlaceChallenge@{
                                        authorized, request, expectedEpoch, fingerprint ->
                                    val ownerMatches = isTopOwner(webView) && dedicatedOwnerEpoch() == expectedEpoch
                                    if (!ownerMatches || nativeSlotBusy() ||
                                        !webView.thirdPartyCookies.admitCertificateOrPopup()
                                    ) {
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
                                    val ownsContinuation = currentHandler != null && continuation == authorized
                                    if (currentHandler != null && ownsContinuation) {
                                        if (fingerprint != currentHandler.expectedCertificateFingerprint) {
                                            request.ignore()
                                            return@onInPlaceChallenge
                                        }
                                        val nextHandler = ClientAuthRequestHandler(
                                            grant = ClientAuthGrant(
                                                authorized = authorized,
                                                navigationEpoch = expectedEpoch,
                                                expectedCertificateFingerprint = checkNotNull(fingerprint),
                                            ),
                                            identityProvider = { currentIdentityProvider() },
                                            currentNavigationEpoch = dedicatedOwnerEpoch,
                                            clearClientCertPreferences = {
                                                mainHandler.post {
                                                    requestPopupAwarePreferenceClear()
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
                                            if (isTopOwner(webView) && dedicatedOwnerEpoch() == expectedEpoch) {
                                                nextHandler.handle(request)
                                            } else {
                                                inPlaceClientAuthHandlerRef.compareAndSet(nextHandler, null)
                                                nextHandler.abandon()
                                                request.ignore()
                                            }
                                            return@onInPlaceChallenge
                                        }
                                        inPlaceClientAuthHandlerRef.compareAndSet(nextHandler, null)
                                        nextHandler.abandon()
                                        request.ignore()
                                        return@onInPlaceChallenge
                                    }
                                    if (fingerprint != null &&
                                        authorized.profileId == effectiveTopLevelProfileId &&
                                        !authorized.isExpiredOrInvalid()
                                    ) {
                                        val handler = ClientAuthRequestHandler(
                                            grant = ClientAuthGrant(
                                                authorized = authorized,
                                                navigationEpoch = expectedEpoch,
                                                expectedCertificateFingerprint = fingerprint,
                                            ),
                                            identityProvider = { currentIdentityProvider() },
                                            currentNavigationEpoch = dedicatedOwnerEpoch,
                                            clearClientCertPreferences = {
                                                mainHandler.post {
                                                    requestPopupAwarePreferenceClear()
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
                                        if (isTopOwner(webView) && dedicatedOwnerEpoch() == expectedEpoch) {
                                            handler.handle(request)
                                        } else {
                                            inPlaceClientAuthHandlerRef.compareAndSet(handler, null)
                                            handler.abandon()
                                            request.ignore()
                                        }
                                    } else if (authorized.profileId == effectiveTopLevelProfileId &&
                                        !authorized.isExpiredOrInvalid() &&
                                        pendingInPlaceClientAuth == null
                                    ) {
                                        pendingInPlaceClientAuth = PendingInPlaceClientAuthChallenge(
                                            authorized = authorized,
                                            request = request,
                                            navigationEpoch = expectedEpoch,
                                        )
                                    } else {
                                        request.ignore()
                                        clearHiddenClientAuth()
                                    }
                                },
                            )
                            client.requireUnifiedNativeAdmission = true
                            synchronized(dedicatedOwnerEpoch) {
                                normalClientRef.getAndSet(client)?.clearPendingClientAuth()
                            }
                            webView.webViewClient = client
                            relayBridgeAttachmentLease.close()
                            val nativeTransport = attachNormalNativeTransport(
                                attachRelay = {
                                    UniversalAfirmaRelayBridge(
                                        scope = nativeAfirmaScope,
                                        store = afirmaRelayStore,
                                        currentEpoch = dedicatedOwnerEpoch,
                                        documentGate = nativeDocumentGate,
                                        isCurrent = { owner ->
                                            isTopOwner(owner) && normalClientRef.get() === client
                                        },
                                    ).attach(webView)
                                },
                                attachFrame = {
                                    dev.junta.firmamobile.browser.VerifiedAfirmaFrameBridge(
                                        currentEpoch = dedicatedOwnerEpoch,
                                        isCurrent = { owner ->
                                            isTopOwner(owner) &&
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
                            val adapterProfiles = if (popupFrame == null) {
                                listOfNotNull(
                                    selectedServiceId?.takeIf { profileRequiresWebMessageBridge(selectedProfile) },
                                )
                                    .map { it to null }
                            } else popupAdapterBindings()
                            val attachments = adapterProfiles.mapNotNull { (adapterProfileId, binding) ->
                                runCatching { WebMessageBridge(
                                    profileId = adapterProfileId,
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
                                    onEuskadiClientAuthPostRequest = { request, reply ->
                                        val canOwnRequest =
                                            request.authorized.profileId == effectiveTopLevelProfileId &&
                                                pendingClientAuthTarget == null &&
                                                clientAuthGrant == null &&
                                                nativeBarrierClear() && !nativeAdmission.isPreparing &&
                                                !nativeAfirma.hasPending && !nativeSave.hasPending &&
                                                !externalAfirmaActive() &&
                                                !nativeFallback.hasPending && !nativeRetrieval.hasPending
                                        if (!canOwnRequest || !webView.thirdPartyCookies.admitCertificateOrPopup()) {
                                            request.postBody.fill(0)
                                            reply.settle(EuskadiClientAuthPostSettlementStatus.REJECTED)
                                        } else {
                                            pendingEuskadiClientAuthSlot.adopt(reply)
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
                                    activeProfileId = {
                                        effectiveTopLevelProfileId.takeIf { isTopOwner(webView) }
                                    },
                                    miniAppletMode = MiniAppletBridgeMode.FUNCTIONAL,
                                    currentNavigationEpoch = dedicatedOwnerEpoch,
                                    currentOrigin = {
                                        webView.url?.takeIf { isTopOwner(webView) }?.let { url ->
                                            runCatching {
                                                JuntaOriginPolicy.signingOriginFor(
                                                    Uri.parse(url),
                                                    adapterProfileId,
                                                )
                                            }.getOrNull()
                                        }
                                    },
                                    currentPageUrl = { webView.url.takeIf { isTopOwner(webView) } },
                                ).also { bridge ->
                                    bridge.onNativeAfirmaRequest = { request ->
                                        if (isTopOwner(webView) &&
                                            nativeDocumentGate.matches(
                                                webView, navigationEpoch.longValue, request.documentId,
                                            )
                                        ) {
                                            offerReviewedNative(request.uri, request.sourceOrigin.serialized)
                                        } else NativeAfirmaOutcome.Rejected
                                    }
                                }.attach(
                                    webView,
                                    binding = binding,
                                    isCurrent = {
                                        isTopOwner(webView) && (popupFrame == null ||
                                            (effectiveTopLevelProfileId == adapterProfileId &&
                                                verifiedPopupProfile(webView.url.orEmpty()) == adapterProfileId))
                                    },
                                ) }.getOrElse {
                                    compatibilityError = true
                                    null
                                }
                            }
                            if (attachments.isNotEmpty()) {
                                bridgeAttachmentLease.bind(
                                    webView, WebMessageBridgeAttachment.combine(webView, attachments),
                                )
                                if (attachments.any { !it.listenerAttached || !it.documentStartScriptAttached }) {
                                    webView.post {
                                        if (isTopOwner(webView)) compatibilityError = true
                                    }
                                }
                            } else bridgeAttachmentLease.close()
                        } else {
                            bridgeAttachmentLease.close()
                            relayBridgeAttachmentLease.close()
                            synchronized(dedicatedOwnerEpoch) {
                                normalClientRef.getAndSet(null)?.clearPendingClientAuth()
                            }
                            publishWebView(browserWebViewForSigning(webView, dedicated = true))
                            val handler = ClientAuthRequestHandler(
                                grant = tlsGrant,
                                identityProvider = { currentIdentityProvider() },
                                currentNavigationEpoch = {
                                    dedicatedOwnerEpoch.current(webView) { popupStack.isTop(popupFrame?.token) }
                                        ?.epoch ?: -1L
                                },
                                clearClientCertPreferences = {
                                    mainHandler.post {
                                        requestPopupAwarePreferenceClear()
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
                                ownerBinding = { candidate ->
                                    if (candidate === webView) {
                                        dedicatedOwnerEpoch.current(candidate) { popupStack.isTop(popupFrame?.token) }
                                    } else null
                                },
                                isTerminalReturnUrl = { rawUrl ->
                                    val uri = strictClientAuthHttpsUri(rawUrl)
                                    val origin = uri?.host?.let { host ->
                                        runCatching { ExactOrigin.parse("https://$host") }.getOrNull()
                                    }
                                    uri != null && origin != null &&
                                        tlsGrant.authorized.policy.matchesReturnUrl(
                                            uri,
                                            tlsGrant.authorized.originalRequestUri,
                                        ) &&
                                        origin in BuiltInSiteProfiles.runtimeRegistry
                                            .profile(tlsGrant.authorized.profileId)?.initiatorOrigins.orEmpty()
                                },
                                onTerminalReturnUrl = terminalReturn@{ rawUrl ->
                                    // The client dispatches this on main only while its TLS binding is live.
                                    if (!isTopOwner(webView) || clientAuthGrant != tlsGrant ||
                                        tlsGrant.navigationEpoch != navigationEpoch.longValue) {
                                        return@terminalReturn
                                    }
                                    if (popupFrame != null && !popupFrame.allowReplacement(webView)) {
                                        return@terminalReturn
                                    }
                                    pendingNormalUrl.set(rawUrl)
                                    settlePendingEuskadiClientAuth(
                                        EuskadiClientAuthPostSettlementStatus.COMPLETED,
                                    )
                                    clientAuthGrant = null
                                    pageLoading = true
                                    advanceNavigationEpoch()
                                    armRootCookieHandoff(webView, null)
                                    onCancelSigning(SigningCancelReason.NAVIGATION, null)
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
                                        client.identityForDownload(webView).takeIf {
                                            isTopOwner(webView) && dedicatedClientRef.get() === client
                                        }
                                    }
                                } else null
                            }
                            val targetUrl = tlsGrant.authorized.target.toASCIIString()
                            val postBody = pendingClientAuthPostBody.getAndSet(null)
                            val isEuskadiPostTarget =
                                tlsGrant.authorized.profileId.value ==
                                    EuskadiClientAuthPostBridgeAdapter.PROFILE_ID &&
                                    targetUrl == EuskadiClientAuthPostBridgeAdapter.TARGET_URL
                            val dedicatedEpoch = navigationEpoch.longValue
                            val capturedEuskadiReply = pendingEuskadiClientAuthSlot.currentReply()
                            SessionThirdPartyCookies.afterCleanup { cleared ->
                                val current = cleared && isTopOwner(webView) &&
                                    navigationEpoch.longValue == dedicatedEpoch && clientAuthGrant == tlsGrant
                                if (!current) {
                                    postBody?.fill(0)
                                    pendingEuskadiClientAuthSlot.settleExpected(
                                        capturedEuskadiReply,
                                        EuskadiClientAuthPostSettlementStatus.FAILED,
                                    )
                                    if (webViewRef.get() === webView) compatibilityError = true
                                } else if (postBody == null) {
                                    if (isEuskadiPostTarget) {
                                        pendingEuskadiClientAuthSlot.settleExpected(
                                            capturedEuskadiReply,
                                            EuskadiClientAuthPostSettlementStatus.FAILED,
                                        )
                                        webView.post {
                                            if (isTopOwner(webView)) compatibilityError = true
                                        }
                                    } else {
                                        client.admitLoad(webView, targetUrl)
                                        webView.loadUrl(targetUrl)
                                    }
                                } else {
                                    var handedOff = false
                                    try {
                                        if (isEuskadiPostTarget) {
                                            client.admitLoad(webView, targetUrl)
                                            webView.postUrl(targetUrl, postBody)
                                            handedOff = true
                                        } else {
                                            webView.post {
                                                if (isTopOwner(webView)) compatibilityError = true
                                            }
                                        }
                                    } finally {
                                        if (!handedOff) {
                                            pendingEuskadiClientAuthSlot.settleExpected(
                                                capturedEuskadiReply,
                                                EuskadiClientAuthPostSettlementStatus.FAILED,
                                            )
                                        }
                                        postBody.fill(0)
                                    }
                                }
                            }
                        }
                        if (popupTransport != null && !popupTransport.attached) {
                            // This fresh view receives Chromium's pending native
                            // contents, preserving POST/opener state. Never load
                            // an inferred URL in place of the real popup.
                            webView.doOnAttach {
                                SessionThirdPartyCookies.afterCleanup { cleared ->
                                    val mayAttach = cleared && isTopOwner(webView) && webView.admitNetwork()
                                    if (mayAttach) loadFeedback = loadFeedback.begin()
                                    if (!mayAttach || !popupTransport.attach(webView)) {
                                        popupTransport.cancel()
                                        mainHandler.post { if (isTopOwner(webView)) onPopupWindowClose() }
                                    }
                                }
                            }
                        } else if (tlsGrant == null && !suppressEntryAfterFailedSiteClear) {
                            if (clearState.siteClearInProgress) return@also
                            val requestedUrl = pendingNormalUrl.getAndSet(null)
                            if (popupTransport != null && requestedUrl == null) {
                                mainHandler.post { if (isTopOwner(webView)) onPopupWindowClose() }
                                return@also
                            }
                            val entryTarget = requestedUrl ?: validatedEntryUrl
                            val entryEpoch = navigationEpoch.longValue
                            SessionThirdPartyCookies.afterCleanup { cleared ->
                                if (!clearState.sessionExitInProgress && isTopOwner(webView) &&
                                    navigationEpoch.longValue == entryEpoch
                                ) {
                                    if (cleared) {
                                        reserveKnownNavigation(webView, entryTarget)
                                        val warmedByIfef = ifefWarmupController
                                            .startIfEligible(entryTarget, navigationEpoch.longValue)
                                        if (!warmedByIfef) webView.loadUrl(entryTarget)
                                    } else {
                                        compatibilityError = true
                                    }
                                }
                            }
                        }
                    }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = {
                        hasCommittedMainFrame = false
                        antiFlashNavigationId.longValue = antiFlashController.dispatch { reset() }.navigationId
                        releaseWebView(it)
                    },
                )
                DarkWebViewAntiFlashOverlay(
                    controller = antiFlashController,
                    modifier = Modifier.fillMaxSize(),
                )
                }
            }
        }
    }
    }

    desktopReloadOwner?.let { (owner, epoch) ->
        DesktopSiteReloadDialog(
            onCancel = { desktopReloadOwner = null },
            onConfirm = {
                desktopReloadOwner = null
                if (isTopOwner(owner) && navigationEpoch.longValue == epoch) applyDesktopToggle()
            },
        )
    }

    pendingRequest?.let { request ->
        AfirmaObservationDialog(
            request = request,
            certificateOwner = certificateState?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
            onDismiss = { pendingRequest = null },
            onOpenOfficial = {
                pendingRequest = null
                retireExternalLoadFeedback()
                onOpenOfficialAutoFirma(Uri.parse(request.rawUri))
            },
        )
    }

    pendingCertificateSelection?.let { pending ->
        CertificateSelectionConfirmationDialog(
            host = pending.request.context.origin.host,
            certificateOwner = pending.certificateOwner,
            safeDescription = pending.request.safeDescription,
            requestKey = pending.request.requestId,
            onContinue = {
                val current = pendingCertificateSelection
                if (current?.request?.requestId != pending.request.requestId) return@CertificateSelectionConfirmationDialog
                val identity = currentIdentityProvider()
                val currentFingerprint = identity?.let(::certificateSelectionFingerprint)
                if (identity == null || currentFingerprint != pending.certificateFingerprint) {
                    pending.reply.failure(dev.junta.firmamobile.signing.SigningErrorCode.CERTIFICATE_LOCKED)
                } else if (rejectIneligibleCertificateSelection(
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
        if (activitySaveHost == null) AfirmaSavePickerNotice(nativeSaveHost.ledger)
        NativeAfirmaSaveDialog(nativeSave) { input ->
            try { nativeSaveHost.launch(input) }
            catch (_: Exception) { nativeSave.pickerResult(null, failed = true) }
        }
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
                    nativeFallback.consume(fallback.token)?.let {
                        retireExternalLoadFeedback()
                        onOpenOfficialAutoFirma(Uri.parse(it))
                    }
                },
            )
        }
        interactivePrompt?.let { prompt ->
            InteractiveClientAuthDialog(
                prompt = prompt,
                onConfirm = {
                    if (cookieView?.thirdPartyCookies?.admitCertificateOrPopup() == true) {
                        interactiveClientAuth.confirm(prompt.token)
                    } else interactiveClientAuth.cancel(prompt.token)
                },
                onUnlock = onChangeCertificate,
                onCancel = { interactiveClientAuth.cancel(prompt.token) },
            )
        }
        if (interactiveProblem != null && interactivePrompt == null) {
            InteractiveTlsProblemDialog(onDismiss = { interactiveProblem = null })
        }
    }

    pendingInPlaceClientAuth?.takeUnless { certificatePanelVisible }?.let { pending ->
        val displayedIdentity = currentIdentityProvider()
            ?.takeIf { it.summary == certificateState?.summary }
        val expectedFingerprint = displayedIdentity?.let(::certificateSelectionFingerprint)
        ClientAuthConfirmationDialog(
            organization = effectiveProfile?.displayName
                ?: selectedProfile?.displayName
                ?: stringResource(R.string.app_name),
            host = pending.authorized.target.host,
            certificate = ClientAuthConsentIdentity(
                displayedIdentity?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
                expectedFingerprint,
            ),
            actions = ClientAuthDialogActions(
                onContinue = {
                    // The grant window covers reaching this dialog; the user's decision time must not expire it.
                    val stillOwned = popupStack.isTop(popupFrame?.token) && pendingInPlaceClientAuth === pending &&
                        pending.authorized.profileId == effectiveTopLevelProfileId &&
                        pending.navigationEpoch == dedicatedOwnerEpoch()
                    val currentFingerprint = currentIdentityProvider()?.let(::certificateSelectionFingerprint)
                    val ownerAndIdentityMatch = stillOwned && currentFingerprint == expectedFingerprint
                    if (!ownerAndIdentityMatch || expectedFingerprint == null ||
                        cookieView?.thirdPartyCookies?.admitCertificateOrPopup() != true
                    ) {
                        if (pendingInPlaceClientAuth === pending) {
                            pending.request.ignore()
                            pendingInPlaceClientAuth = null
                            clearHiddenClientAuth()
                            interactiveProblem = InteractiveClientAuthProblem.RESPONSE_FAILED
                        }
                    } else {
                        pendingInPlaceClientAuth = null
                        val handler = ClientAuthRequestHandler(
                            grant = ClientAuthGrant(
                                authorized = pending.authorized.refreshedAfterUserConfirmation(),
                                navigationEpoch = pending.navigationEpoch,
                                expectedCertificateFingerprint = expectedFingerprint,
                            ),
                            identityProvider = { currentIdentityProvider() },
                            currentNavigationEpoch = dedicatedOwnerEpoch,
                            clearClientCertPreferences = {
                                mainHandler.post { requestPopupAwarePreferenceClear() }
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
                onUnlock = {
                    if (pendingInPlaceClientAuth === pending) {
                        abandonClientAuth()
                        onChangeCertificate()
                    }
                },
                onCancel = {
                    if (pendingInPlaceClientAuth === pending) {
                        pending.request.ignore()
                        pendingInPlaceClientAuth = null
                        clearHiddenClientAuth()
                        onCancelSigning(SigningCancelReason.USER, null)
                    }
                },
            ),
        )
    }

    pendingClientAuthTarget?.takeUnless { certificatePanelVisible }?.let { authorized ->
        val displayedIdentity = currentIdentityProvider()
            ?.takeIf { it.summary == certificateState?.summary }
        val expectedFingerprint = displayedIdentity?.let(::certificateSelectionFingerprint)
        val displayedEpoch = pendingClientAuthTargetEpoch
        ClientAuthConfirmationDialog(
            organization = effectiveProfile?.displayName
                ?: selectedProfile?.displayName
                ?: stringResource(R.string.app_name),
            host = authorized.target.host,
            certificate = ClientAuthConsentIdentity(
                displayedIdentity?.summary?.ownerName ?: stringResource(R.string.browser_no_unlocked_certificate),
                expectedFingerprint,
            ),
            actions = ClientAuthDialogActions(
                onContinue = {
                    val stillOwned = popupStack.isTop(popupFrame?.token) && pendingClientAuthTarget === authorized &&
                        authorized.profileId == effectiveTopLevelProfileId &&
                        displayedEpoch == dedicatedOwnerEpoch()
                    val currentFingerprint = currentIdentityProvider()?.let(::certificateSelectionFingerprint)
                    if (!stillOwned || expectedFingerprint == null || currentFingerprint != expectedFingerprint) {
                        if (pendingClientAuthTarget === authorized) {
                            settlePendingEuskadiClientAuth(EuskadiClientAuthPostSettlementStatus.FAILED)
                            abandonClientAuth()
                            interactiveProblem = InteractiveClientAuthProblem.RESPONSE_FAILED
                        }
                    } else {
                        carneJovenPreTlsRetryController.reset()
                        val confirmedTarget = authorized.refreshedAfterUserConfirmation()
                        pendingClientAuthTarget = null
                        onCancelSigning(SigningCancelReason.NAVIGATION, null)
                        dispatchConfirmedClientAuthPreparation(
                            policy = confirmedTarget.policy,
                            beginInPlace = {
                                beginConfirmedInPlaceClientAuthPreparation(confirmedTarget, expectedFingerprint)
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
                                        expectedCertificateFingerprint = expectedFingerprint,
                                    ),
                                )
                            },
                        )
                    }
                },
                onUnlock = {
                    if (pendingClientAuthTarget === authorized) {
                        abandonClientAuth()
                        onChangeCertificate()
                    }
                },
                onCancel = {
                    if (pendingClientAuthTarget === authorized) {
                        pendingClientAuthTarget = null
                        clientAuthGrant = null
                        abandonClientAuth()
                        advanceNavigationEpoch()
                        onCancelSigning(SigningCancelReason.USER, null)
                    }
                },
            ),
        )
    }

    } // Retained parent content; no profile or native key authority is copied.
    activePopup?.takeIf { it.requiresConfirmation }?.let { popup ->
        BrowserPopupConfirmationDialog(
            onConfirm = { confirmScriptedPopup(popup.token) },
            onCancel = { closePopup(popup.token) },
        )
    }
    activePopup?.takeIf { !it.requiresConfirmation }?.let { popup ->
        key(popup.token) {
            val popupModifier = if (popup.frame.hasVisibleChild) Modifier else Modifier.testTag("browser-popup-window")
            androidx.compose.material3.Surface(Modifier.fillMaxSize().then(popupModifier)) {
                val contentModifier = if (popupFrame == null) {
                    Modifier.browserPopupSafeInsets(BrowserWindowInsetsPolicy.current())
                } else Modifier
                Column(Modifier.fillMaxSize().then(contentModifier)) {
                    if (!popup.frame.hasVisibleChild) BrowserPopupHeader { closePopup(popup.token) }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        CompositionLocalProvider(LocalBrowserPopupFrame provides popup.frame) {
                            BrowserScreen(
                                profileId = null,
                                entryUrl = popup.entryOrigin,
                                certificateState = certificateState,
                                logger = logger,
                                signingState = signingState,
                                onMiniAppletRequest = onMiniAppletRequest,
                                onMiniAppletCancel = onMiniAppletCancel,
                                onMelillaBatchRequest = onMelillaBatchRequest,
                                onMelillaBatchCancel = onMelillaBatchCancel,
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
                                    if (activePopup === popup) {
                                        if (child != null && popup.transport.attached) {
                                            popupLease.markAttached(popup.token)
                                        }
                                        onWebViewChanged(child)
                                    }
                                },
                                onNavigationEpochChanged = { epoch ->
                                    if (activePopup === popup) onNavigationEpochChanged(epoch)
                                },
                                onShowFileChooser = onShowFileChooser,
                                onDocumentDownload = onDocumentDownload,
                                onExternalAppRequest = onExternalAppRequest,
                                certificatePanelVisible = certificatePanelVisible,
                                mayRetainExternalReturn = mayRetainExternalReturn,
                                consumeExternalReturn = consumeExternalReturn,
                                popupTransport = popup.transport,
                                onPopupWindowClose = { closePopup(popup.token) },
                            )
                        }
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
    if (popupFrame == null) {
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
    }
    }
}


@Composable
internal fun InteractiveTlsProblemDialog(onDismiss: () -> Unit) {
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.interactive_tls_title)) },
        text = { Text(stringResource(R.string.interactive_tls_ended)) },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = consentActionModifier()) {
                ConsentActionLabel(stringResource(R.string.interactive_tls_close))
            }
        },
        dismissButton = {},
    )
}

private const val WARMUP_TIMEOUT_MS = 8_000L

/** Closed fallback code shown when an accepted request cannot become a native operation. */
private const val NATIVE_OPERATION_UNAVAILABLE = "native_operation_unavailable"
