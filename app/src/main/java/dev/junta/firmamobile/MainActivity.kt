package dev.junta.firmamobile

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.webkit.WebView
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.junta.firmamobile.browser.BrowserSessionStatePolicy
import dev.junta.firmamobile.browser.MelillaBatchBridgeRequest
import dev.junta.firmamobile.browser.MelillaBatchReplyChannel
import dev.junta.firmamobile.browser.MiniAppletBridgeRequest
import dev.junta.firmamobile.browser.download.DocumentDownloadActivity
import dev.junta.firmamobile.catalog.PortalCatalogViewModel
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PublicPortalCatalogParser
import dev.junta.firmamobile.certificate.CertificateRepository
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.network.TunnelRouteEvent
import dev.junta.firmamobile.network.TunnelRouteObserver
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.Capability
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.ProtocolOperation
import dev.junta.firmamobile.signing.BuiltInProtocolAdapterRegistry
import dev.junta.firmamobile.signing.SigningCancelReason
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningReplySink
import dev.junta.firmamobile.smoke.CatalogSmokeController
import dev.junta.firmamobile.smoke.CatalogSmokeHook
import dev.junta.firmamobile.ui.AfirmaSaveDocumentContract
import dev.junta.firmamobile.ui.AfirmaSavePickerHost
import dev.junta.firmamobile.ui.AfirmaSavePickerNotice
import dev.junta.firmamobile.ui.LocalAfirmaSavePickerHost
import dev.junta.firmamobile.ui.SavePickerLedger
import dev.junta.firmamobile.ui.AppRoot
import dev.junta.firmamobile.ui.CertificateEntryChoiceActions
import dev.junta.firmamobile.ui.LocalCertificateEntryChoice
import dev.junta.firmamobile.ui.LocalSavedCertificates
import dev.junta.firmamobile.ui.SavedCertificatesActions
import dev.junta.firmamobile.ui.BrowserScreen
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.CertificateViewModel
import dev.junta.firmamobile.ui.SensitiveWindowProtection
import dev.junta.firmamobile.ui.SensitiveWindowStatePolicy
import dev.junta.firmamobile.ui.WindowSecureFlagPolicy
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private class PendingExternalApp(
        val token: UUID,
        val sourceHost: String,
        val target: dev.junta.firmamobile.browser.ExternalAppLink,
    )
    private var pendingExternalApp by mutableStateOf<PendingExternalApp?>(null)
    private val externalAppConsent by lazy {
        dev.junta.firmamobile.browser.ExternalAppConsentLease<WebView>(
            isCurrent = { view, epoch -> view === currentWebView && epoch == currentNavigationEpoch },
            canRespond = { lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                !certificatePanelVisible && currentWebView?.isShown == true && !isFinishing && !isDestroyed },
        )
    }

    private class PendingExternalHandoff(
        val request: dev.junta.firmamobile.browser.ExternalHandoff.Request,
        val expiresAtElapsedMs: Long,
    )
    private var pendingExternalHandoff by mutableStateOf<PendingExternalHandoff?>(null)
    private var externalHandoffFailed by mutableStateOf(false)
    private val browserExternalReturn = dev.junta.firmamobile.browser.BrowserExternalReturnLease<WebView>()
    private var browserFileReturnToken: UUID? = null
    private var documentDownloadReturnToken: UUID? = null
    private val documentDownloadLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        documentDownloadReturnToken?.let(browserExternalReturn::finish)
        documentDownloadReturnToken = null
    }
    // The browser is intentionally discarded on recreation; the SAF result is not.
    private var nativeSaveReturnToken: UUID? = null
    private val nativeSaveMarker = mutableStateOf<String?>(null)
    private val nativeSaveLedger = SavePickerLedger(nativeSaveMarker)
    private var certificateReturnToken: UUID? = null
    private val browserFilePicker: androidx.activity.result.ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        browserFileReturnToken?.let(browserExternalReturn::finish)
        browserFileReturnToken = null
        browserFileChooser.deliver(result.resultCode, result.data)
    }
    private val browserFileChooserDelegate = lazy {
        dev.junta.firmamobile.browser.BrowserFileChooser(
            navigationEpoch = { currentNavigationEpoch },
            isCurrentView = { it === currentWebView },
            canRead = { uri ->
                // Only a picker-granted content URI, not app-private files or a
                // forged file:// path, is returned to a website.
                checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
            },
            launch = { intent ->
                withBrowserExternalReturn(onToken = { browserFileReturnToken = it }) {
                    browserFilePicker.launch(intent)
                }
            },
            permissionDispatcher = Dispatchers.IO,
        )
    }
    private val browserFileChooser: dev.junta.firmamobile.browser.BrowserFileChooser by browserFileChooserDelegate

    private var currentWebView: WebView? = null
    private val navigation = AppNavigationState()
    internal val wave1EntryState = Wave1EntryState()
    private val verificationJournal = dev.junta.firmamobile.history.InMemoryOperationJournal()
    private val destination get() = navigation.destination
    internal val activeBrowserSession: AppBrowserSession?
        get() = navigation.activeBrowserSessionId?.let(navigation::resolveBrowserSession)
    private val certificatePanelVisible get() = navigation.certificatePanelVisible
    // Preserve the JVM field read by the instrumentation signing probes.
    private var signing: SigningOrchestrator? = null
        set(value) {
            field = value
            signingReadyState = value
        }
    private var signingReadyState by mutableStateOf<SigningOrchestrator?>(null)
    private var signingWarmupFailed by mutableStateOf(false)
    private var signingWarmupJob: kotlinx.coroutines.Job? = null
    private var pendingCertificateSelection: Pair<Uri, Boolean>? = null
    private val externalOwnerLease = dev.junta.firmamobile.afirma.servlet.ExternalAfirmaOwnerLease(
        eligible = ::externalWindowEligible,
        activityFocused = ::hasWindowFocus,
    )
    private val externalScreenOffReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) revokeExternalOwner()
        }
    }
    private var externalAfirma: dev.junta.firmamobile.afirma.servlet.ExternalAfirmaController? = null
    private var externalAfirmaPrompt by mutableStateOf<dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt?>(null)
    private var externalFetchPrompt by
        mutableStateOf<dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt?>(null)
    /** Activity-owned operations that survive onStop; an external afirma delivery is refused while any holds. */
    private val activityPortalBusy: () -> Boolean = {
        signing?.hasOwner() == true || pendingExternalApp != null || pendingExternalHandoff != null ||
            certificatePanelVisible || certificateReturnToken != null || documentDownloadReturnToken != null ||
            browserFileReturnToken != null || nativeSaveLedger.busy ||
            wave1EntryState.isLocalSigningBusy ||
            (browserFileChooserDelegate.isInitialized() && browserFileChooser.pickerBusy)
    }
    private var startupJob: kotlinx.coroutines.Job? = null
    private lateinit var catalogRepository: PortalCatalogRepository
    private lateinit var catalogViewModel: PortalCatalogViewModel
    private lateinit var catalogSmokeHook: CatalogSmokeHook
    private var currentNavigationEpoch: Long = 0L

    private val certificateViewModel: CertificateViewModel by viewModels {
        val app = application as JuntaFirmaApplication
        app.appContainer.certificateViewModelFactory(
            app.certificateGateway,
            app.certificateSession,
            app.certificateUnlockCache,
        )
    }

    private val certificatePicker = registerForActivityResult(
        OpenableDocumentContract,
    ) { uri ->
        certificateReturnToken?.let(browserExternalReturn::finish)
        certificateReturnToken = null
        uri?.let { deliverCertificateSelection(it, saved = false) }
    }

    private val savedCertificatePicker = registerForActivityResult(
        OpenableDocumentContract,
    ) { uri ->
        certificateReturnToken?.let(browserExternalReturn::finish)
        certificateReturnToken = null
        uri?.let { deliverCertificateSelection(it, saved = true) }
    }

    private val coarseLocationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (::catalogViewModel.isInitialized) {
            if (granted) catalogViewModel.detectRegion()
            else catalogViewModel.onLocationPermissionDenied()
        }
    }

    // Append to existing registrations to keep their saved registry keys stable.
    private val nativeSavePicker = registerForActivityResult(AfirmaSaveDocumentContract()) { uri ->
        nativeSaveReturnToken?.let(browserExternalReturn::finish)
        nativeSaveReturnToken = null
        nativeSaveLedger.deliver(uri)
    }
    private val nativeSaveHost = AfirmaSavePickerHost(nativeSaveLedger) { input ->
        try {
            withBrowserExternalReturn(onToken = { nativeSaveReturnToken = it }) {
                nativeSavePicker.launch(input)
            }
        } catch (error: Exception) {
            nativeSaveReturnToken = null
            throw error
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        BrowserSessionStatePolicy.discardLegacyWebViewState(savedInstanceState)
        nativeSaveLedger.restore(savedInstanceState?.getString(NATIVE_SAVE_MARKER_KEY))
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
        (application as JuntaFirmaApplication).signingAdmission.registerPortal(this, activityPortalBusy)
        if (savedInstanceState == null) handleWidgetIntent(intent)
        beginSigningWarmup()
        beginCatalogStartup()
        window.decorView.post(::drainShareSign)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
        window.decorView.post(::drainExternalAfirma)
        window.decorView.post(::drainShareSign)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(NATIVE_SAVE_MARKER_KEY, nativeSaveMarker.value)
    }

    private fun beginCatalogStartup() {
        if (startupJob?.isActive == true || ::catalogRepository.isInitialized) return
        if (isFinishing || isDestroyed) return
        showCatalogStartup(failed = false)
        startupJob = lifecycleScope.launch {
            val app = application as JuntaFirmaApplication
            val repository = try {
                app.loadCatalogRepository()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                if (!isFinishing && !isDestroyed) showCatalogStartup(failed = true)
                return@launch
            }
            ensureActive()
            if (isFinishing || isDestroyed) return@launch
            startupTrace("JuntaFirma.initReadyContent") {
                initializeReadyContent(repository)
            }
            window.decorView.post(::drainExternalAfirma)
            window.decorView.post(::drainShareSign)
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                catalogSmokeHook.start()
            }
        }
    }

    private fun beginSigningWarmup() {
        if (isFinishing || isDestroyed) return
        if (signingWarmupJob?.isActive == true || signing != null) return
        signingWarmupFailed = false
        signingWarmupJob = lifecycleScope.launch {
            val app = application as JuntaFirmaApplication
            try {
                app.warmSigningProvider()
            } catch (_: kotlinx.coroutines.CancellationException) {
                ensureActive()
                signingWarmupFailed = true
                window.decorView.post(::drainExternalAfirma)
                window.decorView.post(::drainShareSign)
                return@launch
            } catch (_: Exception) {
                ensureActive()
                signingWarmupFailed = true
                window.decorView.post(::drainExternalAfirma)
                window.decorView.post(::drainShareSign)
                return@launch
            }
            ensureActive()
            if (!isFinishing && !isDestroyed) {
                initializeSigning()
                window.decorView.post(::drainExternalAfirma)
                window.decorView.post(::drainShareSign)
            }
        }
    }

    private fun deliverCertificateSelection(uri: Uri, saved: Boolean) {
        if (signing == null) {
            pendingCertificateSelection = uri to saved
        } else if (saved) {
            certificateViewModel.addSavedCertificate(uri)
        } else {
            certificateViewModel.onCertificateSelected(uri)
        }
    }

    private fun showCatalogStartup(failed: Boolean) {
        setContent {
            JuntaFirmaTheme {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Column(
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                    ) {
                        if (failed) {
                            androidx.compose.material3.Text(getString(R.string.catalog_open_failed))
                            androidx.compose.material3.TextButton(onClick = ::beginCatalogStartup) {
                                androidx.compose.material3.Text(getString(R.string.browser_retry))
                            }
                        } else {
                            androidx.compose.material3.CircularProgressIndicator()
                            androidx.compose.material3.Text(getString(R.string.catalog_loading))
                        }
                    }
                }
                AfirmaSavePickerNotice(nativeSaveLedger)
            }
        }
    }

    private fun createSigningOrchestrator(): SigningOrchestrator {
        val app = application as JuntaFirmaApplication
        val signingModule = app.appContainer.createSigningModule(
            certificateSession = app.certificateSession,
            scope = lifecycleScope,
        )
        val signingCoordinator = signingModule.ordinary(
            tunnelRuntime = app.secureTunnelRuntime,
            routeObserver = TunnelRouteObserver(::onTunnelRouteEvent),
            currentOrigin = originProvider@{
                val selectedProfileId = (destination as? AppDestination.Browser)?.profileId
                    ?: return@originProvider null
                currentWebView?.url?.let { url ->
                    runCatching {
                        JuntaOriginPolicy.signingOriginFor(
                            Uri.parse(url),
                            selectedProfileId,
                        )
                    }.getOrNull()
                }
            },
            currentNavigationEpoch = { currentNavigationEpoch },
            currentPageUrl = { currentWebView?.url },
            warmedProvider = app.warmedSigningProvider(),
        )
        val melillaProfile = checkNotNull(
            BuiltInSiteProfiles.catalog.profiles.singleOrNull {
                it.profileId == ProfileId("melilla-sede")
            },
        )
        val batchBridgeRoutes = signingModule.batchBridgeRoutes(BuiltInSiteProfiles.runtimeRegistry)
        val batchSigningCoordinator = signingModule.batch(
            currentOrigin = { currentSigningOrigin() },
            currentNavigationEpoch = { currentNavigationEpoch },
            profileDisplayName = melillaProfile.displayName,
            compatibilityStatus = melillaProfile.compatibilityStatus,
            profileRegistry = BuiltInSiteProfiles.runtimeRegistry,
            onLugoStage = ::recordLugoProtocolStage,
        )
        return SigningOrchestrator(
            signingCoordinator = signingCoordinator,
            batchSigningCoordinator = batchSigningCoordinator,
            batchBridgeRoutes = batchBridgeRoutes,
            scope = lifecycleScope,
            externalAfirmaActive = ::externalAfirmaActive,
            recordMiniAppletStage = ::recordMiniAppletBridgeDiagnostic,
        )
    }

    private fun initializeSigning() {
        val app = application as JuntaFirmaApplication
        val signing = createSigningOrchestrator()
        externalAfirma = dev.junta.firmamobile.afirma.servlet.ExternalAfirmaController(
            scope = lifecycleScope,
            canRespond = externalOwnerLease::valid,
            identityProvider = { app.certificateSession.identityForSigning() },
            prepare = { dev.junta.firmamobile.afirma.servlet.nativeOperation(it) },
            onPrompt = {
                if (it != null && externalAfirmaPrompt == null) expectExternalDialog()
                externalAfirmaPrompt = it
                if (it == null && externalFetchPrompt == null) releaseExternalOwner()
            },
            fetchSupport = dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchSupport(onPrompt = {
                if (it != null && externalFetchPrompt == null) expectExternalDialog()
                externalFetchPrompt = it
                if (it == null && externalAfirmaPrompt == null) releaseExternalOwner()
            }),
        )
        this.signing = signing
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            certificateViewModel.onAppForegrounded()
            externalAfirma?.onForeground()
        }
        pendingCertificateSelection?.let { (uri, saved) ->
            pendingCertificateSelection = null
            deliverCertificateSelection(uri, saved)
        }
    }

    private fun initializeReadyContent(repository: PortalCatalogRepository) {
        val app = application as JuntaFirmaApplication
        catalogRepository = repository
        catalogViewModel = ViewModelProvider(
            this,
            app.appContainer.catalogViewModelFactory(
                applicationContext, catalogRepository, app.catalogPreferencesStoreForTest,
            ),
        )[PortalCatalogViewModel::class.java]
        catalogSmokeHook = CatalogSmokeHook(
            activity = this,
            execute = CatalogSmokeController(
                repository = catalogRepository,
                certificateUnlocked = {
                    signing != null && certificateViewModel.state.value is CertificateUiState.Unlocked
                },
                openProfile = { launch ->
                    cancelSigning(SigningCancelReason.NAVIGATION)
                    currentWebView = null
                    navigation.openBrowser(
                        profileId = launch.profileId,
                        entryUrl = launch.entryUrl,
                    )
                },
                activeWebViewMatches = { profileId -> activeWebViewMatches(profileId) },
                adapterIdForProfile = { profileId -> smokeAdapterId(profileId) },
            )::execute,
        )
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(
                lightScrim = getColor(R.color.jfm_paper_light),
                darkScrim = getColor(R.color.jfm_paper_dark),
            ),
        )
        setContent {
            val readySigning = signingReadyState
            val certificateState = if (readySigning != null) {
                certificateViewModel.state.collectAsStateWithLifecycle().value
            } else CertificateUiState.LoadingReference
            val catalogState = catalogViewModel.state.collectAsStateWithLifecycle()
            val ordinarySigningState = readySigning?.ordinaryState?.collectAsStateWithLifecycle()
            val batchSigningState = readySigning?.batchState?.collectAsStateWithLifecycle()
            // Read both observable states unconditionally. Ownership is an imperative gate rather than
            // Compose state; conditional reads would leave the initial Idle composition unsubscribed
            // from the coordinator that later acquires ownership and enters AwaitingConfirmation.
            val signingState = if (readySigning != null) {
                readySigning.visibleState(
                    checkNotNull(ordinarySigningState).value, checkNotNull(batchSigningState).value,
                )
            } else dev.junta.firmamobile.signing.SigningUiState.Idle
            val updateSecureWindow = remember(window) {
                { sensitive: Boolean ->
                    WindowSecureFlagPolicy.apply(window, sensitive)
                }
            }
            SensitiveWindowProtection(
                enabled = SensitiveWindowStatePolicy.requiresSecureWindow(
                    certificateState = certificateState,
                    signingState = signingState,
                ),
                updateSecure = updateSecureWindow,
            )
            val savedCertificateActions = if (readySigning != null) SavedCertificatesActions(
                state = certificateViewModel.savedCertificates.collectAsStateWithLifecycle().value,
                onAdd = { launchCertificateDocumentPicker(savedCertificatePicker) },
                onSwitch = { entry ->
                    // Same signing cancellation as choosing a new file.
                    cancelSigning(SigningCancelReason.CERTIFICATE_LOCKED)
                    certificateViewModel.switchToSavedCertificate(entry)
                },
                onRemove = certificateViewModel::removeSavedCertificate,
            ) else null
            val entryChoiceActions = if (readySigning != null) CertificateEntryChoiceActions(
                onChoose = certificateViewModel::chooseCertificate,
                onCancel = certificateViewModel::cancelCertificateChoice,
            ) else null
            CompositionLocalProvider(
                LocalSavedCertificates provides savedCertificateActions,
                LocalCertificateEntryChoice provides entryChoiceActions,
                LocalAfirmaSavePickerHost provides nativeSaveHost,
                dev.junta.firmamobile.ui.LocalSigningAdmission provides wave1EntryState,
            ) { JuntaFirmaTheme {
                val currentReadySigning = rememberUpdatedState(readySigning)
                val currentCertificateState = rememberUpdatedState(certificateState)
                val currentSigningState = rememberUpdatedState(signingState)
                val app = application as JuntaFirmaApplication
                val navController = rememberNavController()
                LaunchedEffect(destination, navigation.activeBrowserSessionId) {
                    val currentEntry = navController.currentBackStackEntry
                    val currentDestination = currentEntry?.destination
                    val route = when (val destination = destination) {
                        AppDestination.Certificate -> AppNavigationRoutes.CERTIFICATE
                        AppDestination.Catalog -> AppNavigationRoutes.CATALOG
                        is AppDestination.Browser ->
                            AppNavigationRoutes.browser(navigation.activeBrowserSessionId.orEmpty())
                    }
                    val isCurrent = when (val destination = destination) {
                        AppDestination.Certificate ->
                            currentDestination?.route == AppNavigationRoutes.CERTIFICATE
                        AppDestination.Catalog ->
                            currentDestination?.route == AppNavigationRoutes.CATALOG
                        is AppDestination.Browser ->
                            currentDestination?.route == AppNavigationRoutes.BROWSER &&
                                currentEntry.arguments?.getString(
                                    AppNavigationRoutes.SESSION_ARG,
                                ) == navigation.activeBrowserSessionId
                    }
                    if (!isCurrent) {
                        navController.navigate(route) {
                            popUpTo(navController.graph.id) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }
                Column(Modifier.fillMaxSize()) {
                    if (signingWarmupFailed && destination == AppDestination.Catalog) {
                        SigningWarmupNotice(Modifier.fillMaxWidth().statusBarsPadding())
                    }
                    NavHost(
                        modifier = Modifier.weight(1f),
                        navController = navController,
                        startDestination = AppNavigationRoutes.CERTIFICATE,
                        enterTransition = { EnterTransition.None },
                        exitTransition = { ExitTransition.None },
                        popEnterTransition = { EnterTransition.None },
                        popExitTransition = { ExitTransition.None },
                    ) {
                        composable(AppNavigationRoutes.CERTIFICATE) {
                            if (currentReadySigning.value == null) {
                                WaitingForSigning(home = true)
                            } else AppRoot(
                                verificationJournal = verificationJournal,
                                state = currentCertificateState.value,
                                onSelectCertificate = ::launchCertificatePicker,
                                onUnlock = certificateViewModel::unlock,
                                onRestoreSavedUnlock = certificateViewModel::restoreSavedUnlock,
                                onLeaveCertificateSurface = certificateViewModel::onCertificateSurfaceLeft,
                                onLock = certificateViewModel::lock,
                                onForget = certificateViewModel::forget,
                                onContinue = { navigation.showCatalog() },
                            )
                        }
                        composable(AppNavigationRoutes.CATALOG) {
                            PortalCatalogScreen(
                                state = catalogState.value,
                                onSearchTextChange = catalogViewModel.searchSink,
                                onSelectRegion = catalogViewModel::selectRegion,
                                onUseLocation = {
                                    if (
                                        ContextCompat.checkSelfPermission(
                                            this@MainActivity,
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                        ) == PackageManager.PERMISSION_GRANTED
                                    ) {
                                        catalogViewModel.detectRegion()
                                    } else {
                                        coarseLocationPermission.launch(
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                        )
                                    }
                                },
                                onOpenLocationSettings = {
                                    runCatching {
                                        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                    }
                                },
                                onOpenAppSettings = {
                                    runCatching {
                                        startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:$packageName"),
                                            ),
                                        )
                                    }
                                },
                                onDismissLocationMessage = catalogViewModel::dismissLocationMessage,
                                onToggleFavorite = catalogViewModel::toggleFavorite,
                                onSelectFilter = catalogViewModel::selectFilter,
                                onBackToCertificate = { navigation.showCertificate() },
                                onOpenPortal = { item ->
                                    val target = catalogRepository.resolveOpenTarget(item)
                                    if (target == null) catalogViewModel.onOpenFailed() else {
                                        cancelSigning(SigningCancelReason.NAVIGATION)
                                        currentWebView = null
                                        catalogViewModel.recordOpened(item.portalId)
                                        navigation.openBrowser(profileId = target.profileId, entryUrl = target.entryUrl)
                                    }
                                },
                                onUserMessageShown = catalogViewModel::onUserMessageShown,
                                onOpenPublicWeb = { uri ->
                                    val accepted =
                                        dev.junta.firmamobile.browser.PublicBrowserAddress.parseNavigation(
                                            uri.toASCIIString(),
                                        )
                                    if (accepted == null) catalogViewModel.onOpenFailed() else {
                                        cancelSigning(SigningCancelReason.NAVIGATION)
                                        currentWebView = null
                                        navigation.openBrowser(profileId = null, entryUrl = accepted)
                                    }
                                },
                            )
                        }
                        composable(AppNavigationRoutes.BROWSER) { entry ->
                            val sessionId =
                                entry.arguments?.getString(AppNavigationRoutes.SESSION_ARG).orEmpty()
                            val session = navigation.resolveBrowserSession(sessionId)
                            if (session == null) {
                                LaunchedEffect(sessionId) {
                                    navigation.showCertificate()
                                }
                            } else {
                                if (currentReadySigning.value == null) {
                                    WaitingForSigning(home = false)
                                } else key(
                                    session.profileId?.value,
                                    session.entryUrl.toASCIIString(),
                                ) {
                                    BrowserScreen(
                                        profileId = session.profileId,
                                        entryUrl = session.entryUrl,
                                        certificateState = currentCertificateState.value
                                            as? CertificateUiState.Unlocked,
                                        certificatePanelVisible = certificatePanelVisible,
                                        mayRetainExternalReturn = {
                                            currentWebView?.let {
                                                browserExternalReturn.markDeparture(it, currentNavigationEpoch)
                                            } == true
                                        },
                                        consumeExternalReturn = {
                                            currentWebView?.let {
                                                browserExternalReturn.consume(it, currentNavigationEpoch)
                                            } == true
                                        },
                                        logger = app.sanitizedLogger,
                                        signingState = currentSigningState.value,
                                        onMiniAppletRequest = ::prepareMiniAppletSigning,
                                        onMiniAppletCancel = { requestId ->
                                            cancelSigning(SigningCancelReason.JAVASCRIPT, requestId)
                                        },
                                        onMelillaBatchRequest = ::prepareMelillaBatchSigning,
                                        onMelillaBatchCancel = { requestId ->
                                            cancelSigning(SigningCancelReason.JAVASCRIPT, requestId)
                                        },
                                        onConfirmSigning = ::confirmSigning,
                                        onCancelSigning = ::cancelSigning,
                                        onDismissSigningState = ::dismissSigningState,
                                        onExitBrowser = {
                                            cancelSigning(SigningCancelReason.NAVIGATION)
                                            navigation.showCatalog()
                                        },
                                        onOpenExternal = { uri ->
                                            requestExternalHandoff(
                                                dev.junta.firmamobile.browser.ExternalHandoff.Kind.BROWSER,
                                                uri,
                                            )
                                        },
                                        onOpenOfficialAutoFirma = { uri ->
                                            requestExternalHandoff(
                                                dev.junta.firmamobile.browser.ExternalHandoff.Kind.AUTOFIRMA,
                                                uri,
                                            )
                                        },
                                        onExternalAppRequest = ::requestExternalApp,
                                        onChangeCertificate = {
                                            cancelSigning(SigningCancelReason.CERTIFICATE_LOCKED)
                                            navigation.showCertificatePanel()
                                        },
                                        onLockCertificate = {
                                            cancelSigning(SigningCancelReason.CERTIFICATE_LOCKED)
                                            certificateViewModel.lock()
                                        },
                                        onClearSession = {
                                            cancelSigning(SigningCancelReason.CERTIFICATE_LOCKED)
                                            certificateViewModel.lock()
                                        },
                                        clientCertificateIdentityProvider = {
                                            app.certificateSession.identityForSigning()
                                        },
                                        clientCertPreferenceCoordinator = app.clientCertPreferenceCoordinator,
                                        onShowFileChooser = { view, callback, params ->
                                            browserFileChooser.open(view, callback, params)
                                        },
                                        onDocumentDownload = { view, request ->
                                            val ownView = currentWebView === view ||
                                                (currentWebView == null && view.isAttachedToWindow && view.isShown)
                                            val isDocumentDownloadTarget =
                                                request.component?.packageName == packageName &&
                                                request.component?.className ==
                                                DocumentDownloadActivity::class.java.name
                                            if (!ownView || certificatePanelVisible ||
                                                !isDocumentDownloadTarget
                                            ) false else try {
                                                withBrowserExternalReturn(
                                                    onToken = { documentDownloadReturnToken = it },
                                                ) {
                                                    documentDownloadLauncher.launch(request)
                                                }
                                                true
                                            } catch (_: Exception) { false }
                                        },
                                        onWebViewChanged = {
                                            if (currentWebView !== it) {
                                                clearExternalApp()
                                                if (browserFileChooserDelegate.isInitialized()) {
                                                    browserFileChooser.cancel()
                                                }
                                                pendingExternalHandoff = null
                                                browserExternalReturn.invalidate()
                                            }
                                            currentWebView = it
                                        },
                                        onNavigationEpochChanged = {
                                            clearExternalApp()
                                            browserExternalReturn.invalidate()
                                            if (browserFileChooserDelegate.isInitialized()) {
                                                browserFileChooser.cancel()
                                            }
                                            pendingExternalHandoff = null
                                            currentNavigationEpoch = it
                                        },
                                    )
                                }
                                DisposableEffect(sessionId) {
                                    onDispose {
                                        navigation.invalidateBrowserSession(sessionId)
                                    }
                                }
                            }
                        }
                    }
                }
                AfirmaSavePickerNotice(nativeSaveLedger)
                pendingExternalApp?.let { request ->
                    LaunchedEffect(request.token) {
                        kotlinx.coroutines.delay(120_000)
                        if (pendingExternalApp === request) clearExternalApp()
                    }
                    dev.junta.firmamobile.ui.ExternalAppConsentDialog(
                        details = dev.junta.firmamobile.ui.ExternalAppConsentDetails(
                            sourceHost = request.sourceHost,
                            scheme = request.target.scheme,
                            requestedPackage = request.target.packageName,
                            fallbackHost = request.target.webFallback?.host,
                            contactDestination = request.target.contactDestination,
                            contactSubject = request.target.contactSubject,
                        ),
                        onOpenApp = { launchExternalApp(request, fallback = false) },
                        onOpenWeb = { launchExternalApp(request, fallback = true) },
                        onCancel = ::clearExternalApp,
                    )
                }
                ExternalFetchReview()
                Wave1ShareSignOverlay(
                    entryState = wave1EntryState,
                    session = app.certificateSession,
                    certificateUnlocked = certificateState is CertificateUiState.Unlocked,
                    certificatePanelVisible = certificatePanelVisible,
                    onUnlockCertificate = { navigation.showCertificatePanel() },
                )
                Wave1WidgetSignPdfOverlay(
                    entryState = wave1EntryState,
                    session = app.certificateSession,
                    certificateUnlocked = certificateState is CertificateUiState.Unlocked,
                    certificatePanelVisible = certificatePanelVisible,
                    onCertificateDestination = destination == AppDestination.Certificate,
                )
                externalAfirmaPrompt?.let { prompt ->
                    LaunchedEffect(prompt.token, prompt.phase) {
                        while (prompt.phase != dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase.FINISHED) {
                            kotlinx.coroutines.delay(EXTERNAL_AFIRMA_TICK_MILLIS)
                            tickExternalOwner()
                        }
                    }
                    // Hidden, not cancelled, while the user unlocks a certificate for it.
                    if (!certificatePanelVisible) {
                        dev.junta.firmamobile.ui.NativeAfirmaConsentDialog(
                            prompt = prompt,
                            actions = dev.junta.firmamobile.ui.NativeConsentActions(
                                onConfirm = { externalAfirma?.confirm(prompt.token) },
                                onUnlock = { expectExternalDialog(); navigation.showCertificatePanel() },
                                onCancel = { externalAfirma?.cancel(prompt.token) },
                                onDismiss = { externalAfirma?.dismiss(prompt.token) },
                            ),
                            owner = dev.junta.firmamobile.ui.ExternalOwnerBinding(
                                externalOwnerLease.generation,
                                ::externalDialogWindow,
                                externalOwnerLease::ownsFocusedDialog,
                            ),
                        )
                    }
                }
                LaunchedEffect(certificateState, certificatePanelVisible) {
                    externalOwnerLease.refreshIdentityWhenOwned(requested = true) { externalAfirma?.refreshIdentity() }
                }
                pendingExternalHandoff?.let { pending ->
                    LaunchedEffect(pending) {
                        kotlinx.coroutines.delay(EXTERNAL_HANDOFF_TTL_MILLIS)
                        if (pendingExternalHandoff === pending) pendingExternalHandoff = null
                    }
                    val request = pending.request
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { pendingExternalHandoff = null },
                        title = { androidx.compose.material3.Text(getString(R.string.external_handoff_title)) },
                        text = {
                            dev.junta.firmamobile.ui.FilterObscuredTouches()
                            androidx.compose.material3.Text(getString(
                                if (request.kind == dev.junta.firmamobile.browser.ExternalHandoff.Kind.BROWSER)
                                    R.string.external_browser_copy else R.string.external_autofirma_copy,
                                request.sourceHost.orEmpty(),
                            ))
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { confirmExternalHandoff(pending) },
                            ) { androidx.compose.material3.Text(getString(R.string.external_handoff_continue)) }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { pendingExternalHandoff = null }) {
                                androidx.compose.material3.Text(getString(R.string.cancel))
                            }
                        },
                    )
                }
                if (externalHandoffFailed) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { externalHandoffFailed = false },
                        title = { androidx.compose.material3.Text(getString(R.string.external_handoff_unavailable_title)) },
                        text = { androidx.compose.material3.Text(getString(R.string.external_handoff_unavailable_copy)) },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = { externalHandoffFailed = false }) {
                                androidx.compose.material3.Text(getString(R.string.close))
                            }
                        },
                    )
                }
                if (certificatePanelVisible && readySigning != null) {
                    androidx.compose.ui.window.Dialog(
                        onDismissRequest = {
                            // A dismissed panel must not keep the typed password for a later entry choice.
                            certificateViewModel.cancelCertificateChoice()
                            if (externalAfirmaPrompt != null) expectExternalDialog()
                            navigation.hideCertificatePanel()
                        },
                        properties = androidx.compose.ui.window.DialogProperties(
                            usePlatformDefaultWidth = false,
                            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn,
                        ),
                    ) {
                        dev.junta.firmamobile.ui.ExternalOwnerWindow(
                            externalOwnerLease.generation.takeIf { externalAfirmaPrompt != null },
                            ::externalDialogWindow,
                        )
                        AppRoot(
                            verificationJournal = verificationJournal,
                            state = certificateState,
                            onSelectCertificate = ::launchCertificatePicker,
                            onUnlock = certificateViewModel::unlock,
                            onRestoreSavedUnlock = certificateViewModel::restoreSavedUnlock,
                            onLeaveCertificateSurface = certificateViewModel::onCertificateSurfaceLeft,
                            onLock = certificateViewModel::lock,
                            onForget = certificateViewModel::forget,
                            onContinue = {
                                if (externalAfirmaPrompt != null) expectExternalDialog()
                                navigation.hideCertificatePanel()
                            },
                        )
                    }
                }
            } }
        }
    }

    /** Before provider readiness no certificate ViewModel (automatic restore), verification,
     * local signing or native browser controllers may be constructed. The catalog stays mounted. */
    @Composable
    private fun WaitingForSigning(home: Boolean) {
        val goToCatalog = { navigation.showCatalog(); Unit }
        if (!home) BackHandler(onBack = goToCatalog)
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            if (home) dev.junta.firmamobile.ui.JuntaBackdrop(
                Modifier.fillMaxSize().testTag("jfm-home-background"),
            )
            Column(
                modifier = Modifier.align(Alignment.Center).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (home) Text(stringResource(R.string.app_name))
                SigningWarmupNotice()
                TextButton(
                    onClick = goToCatalog,
                    modifier = Modifier.testTag(if (home) "browse-without-certificate" else "startup-back-to-catalog"),
                ) {
                    Text(stringResource(
                        if (home) R.string.browse_without_certificate else R.string.browser_action_back,
                    ))
                }
            }
        }
    }

    @Composable
    private fun SigningWarmupNotice(modifier: Modifier = Modifier) {
        Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            if (signingWarmupFailed) {
                Text(stringResource(R.string.signing_failed_title))
                TextButton(onClick = ::beginSigningWarmup, modifier = Modifier.testTag("signing-warmup-retry")) {
                    Text(stringResource(R.string.browser_retry))
                }
            } else {
                CircularProgressIndicator(Modifier.testTag("signing-warmup-pending"))
                Text(stringResource(R.string.home_status_loading))
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, externalScreenOffReceiver,
            android.content.IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        (application as JuntaFirmaApplication).certificateUnlockAuthentication.bind(this)
        if (signing != null) certificateViewModel.onAppForegrounded()
        externalAfirma?.onForeground()
        if (::catalogSmokeHook.isInitialized) catalogSmokeHook.start()
    }

    override fun onResume() {
        super.onResume()
        // The lifecycle reaches RESUMED after the Activity callback returns.
        window.decorView.post(::drainExternalAfirma)
        window.decorView.post(::drainShareSign)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        reconcileExternalOwner()
        if (hasFocus) {
            drainExternalAfirma()
            drainShareSign()
        }
    }

    override fun onPause() {
        revokeExternalOwner()
        super.onPause()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        if (isInMultiWindowMode) {
            revokeExternalOwner()
            window.decorView.post(::drainExternalAfirma)
            window.decorView.post(::drainShareSign)
        }
    }

    private fun externalWindowEligible(): Boolean =
        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            !isInMultiWindowMode && !isFinishing && !isDestroyed && window.decorView.isShown &&
            window.decorView.windowVisibility == android.view.View.VISIBLE &&
            getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == false

    private fun externalDialogWindow(generation: Long, view: android.view.View, present: Boolean?) {
        if (externalOwnerLease.generation != generation) return
        when (present) {
            true -> externalOwnerLease.register(generation, view) {
                view.isAttachedToWindow && view.isShown && view.windowVisibility == android.view.View.VISIBLE &&
                    view.hasWindowFocus()
            }
            false -> externalOwnerLease.unregister(generation, view)
            null -> externalOwnerLease.windowChanged(generation, view)
        }
        reconcileExternalOwner()
    }

    private fun expectExternalDialog() { externalOwnerLease.expectDialog() }

    private fun reconcileExternalOwner() {
        if (!externalWindowEligible()) {
            revokeExternalOwner()
        } else if (externalOwnerLease.valid()) {
            externalOwnerLease.refreshIdentityWhenOwned { externalAfirma?.refreshIdentity() }
        } else {
            val transition = externalOwnerLease.transition
            if (transition == null) {
                revokeExternalOwner()
            } else {
                // Start the bounded gap only when focus actually leaves our windows.
                window.decorView.postDelayed({
                    if (externalOwnerLease.endTransition(transition)) externalAfirma?.onBackground()
                }, EXTERNAL_OWNER_TRANSITION_MILLIS)
            }
        }
    }

    private fun tickExternalOwner() {
        reconcileExternalOwner()
        if (externalOwnerLease.transition == null || externalOwnerLease.valid()) externalAfirma?.tick()
    }

    private fun revokeExternalOwner() {
        if (externalOwnerLease.revoke()) externalAfirma?.onBackground()
    }

    private fun releaseExternalOwner() {
        externalOwnerLease.revoke()
        (application as JuntaFirmaApplication).signingAdmission.releaseExternal(this)
    }

    /** Admits a parked external afirma delivery only into a resumed, focused, unlocked window, or reports why
     * not. Exactly one outcome per delivery: consent dialog, busy, rejected or expired (ADR 0006). */
    @androidx.compose.runtime.Composable
    private fun ExternalFetchReview() {
        externalFetchPrompt?.let { prompt ->
            LaunchedEffect(prompt.token, prompt.problem) {
                while (prompt.problem == null) {
                    kotlinx.coroutines.delay(EXTERNAL_AFIRMA_TICK_MILLIS)
                    tickExternalOwner()
                }
            }
            dev.junta.firmamobile.ui.ExternalAfirmaFetchDialog(
                prompt = prompt,
                onConfirm = { externalAfirma?.retrieval?.confirm(prompt.token) },
                onDismiss = { externalAfirma?.retrieval?.dismiss(prompt.token) },
                owner = dev.junta.firmamobile.ui.ExternalOwnerBinding(
                    externalOwnerLease.generation, ::externalDialogWindow, externalOwnerLease::ownsFocusedDialog,
                ),
            )
        }
    }

    private fun drainExternalAfirma() {
        val app = application as JuntaFirmaApplication
        val resumed = ::catalogRepository.isInitialized &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        if (!resumed || !app.externalAfirmaInbox.hasPending()) return
        val unavailable = isInMultiWindowMode || signingWarmupFailed
        val busy = app.signingAdmission.externalActive || app.signingAdmission.portalBusy()
        val ready = externalAfirma != null && (busy || readyForExternalConsent())
        if (!unavailable && !ready) return
        externalAfirmaOutcome(app, busy, unavailable)?.let {
            android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun handleWidgetIntent(intent: Intent?) {
        val action = resolveWave1WidgetAction(intent) ?: return
        val app = application as JuntaFirmaApplication
        val busy = app.signingAdmission.externalActive ||
            app.signingAdmission.portalBusy() ||
            wave1EntryState.isLocalSigningBusy
        applyWave1WidgetNavigation(
            action = action,
            navigation = navigation,
            entryState = wave1EntryState,
            isBusy = busy,
            onCancelSigning = { cancelSigning(SigningCancelReason.NAVIGATION) },
        )
    }

    private fun drainShareSign() {
        val app = application as JuntaFirmaApplication
        val resumed = ::catalogRepository.isInitialized &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        val admission = dev.junta.firmamobile.signing.share.ShareSignAdmissionRegistry.current
        if (!resumed || !admission.hasPending()) return
        val unavailable = isInMultiWindowMode || signingWarmupFailed
        val busy = app.signingAdmission.externalActive || app.signingAdmission.portalBusy()
        val ready = signing != null && (busy || readyForExternalConsent())
        if (!unavailable && !ready) return
        when (val outcome = drainShareSignRequest(admission, busy, unavailable)) {
            ShareSignDrainOutcome.None -> Unit
            is ShareSignDrainOutcome.ToastMessage ->
                android.widget.Toast.makeText(this, outcome.messageRes, android.widget.Toast.LENGTH_LONG).show()
            is ShareSignDrainOutcome.Admitted -> {
                cancelSigning(SigningCancelReason.NAVIGATION)
                navigation.hideCertificatePanel()
                navigation.showCertificate()
                wave1EntryState.pendingShareSign = outcome.request
            }
        }
    }

    private fun readyForExternalConsent(): Boolean = hasWindowFocus() && externalWindowEligible()

    private fun externalAfirmaOutcome(
        app: JuntaFirmaApplication,
        busy: Boolean,
        unavailable: Boolean,
    ): Int? = when (val delivery = app.externalAfirmaInbox.take()) {
        dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery.None -> null
        dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery.Stale -> R.string.external_afirma_expired
        is dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery.Fresh -> when {
            busy -> R.string.external_afirma_busy
            unavailable -> R.string.wave15_afirma_unavailable
            !app.signingAdmission.tryAcquireExternal(this) -> R.string.external_afirma_busy
            else -> {
                val result = if (externalOwnerLease.acquire()) {
                    externalAfirma?.onForeground()
                    externalAfirma?.receiveResult(delivery.rawUri)
                } else null
                val outcome = result ?: dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.UNAVAILABLE
                if (outcome != dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult.OFFERED) {
                    releaseExternalOwner()
                }
                dev.junta.firmamobile.afirma.external.externalAfirmaMessage(outcome)
            }
        }
    }

    override fun onStop() {
        unregisterReceiver(externalScreenOffReceiver)
        clearExternalApp()
        pendingExternalHandoff = null
        if (!wave1EntryState.pickerPending) wave1EntryState.clearShareSign()
        if (::catalogSmokeHook.isInitialized) catalogSmokeHook.stop()
        cancelSigning(SigningCancelReason.BACKGROUND)
        revokeExternalOwner()
        if (signing != null) certificateViewModel.onAppBackgrounded()
        super.onStop()
    }

    override fun onLowMemory() {
        cancelSigning(SigningCancelReason.CERTIFICATE_LOCKED)
        if (signing != null) certificateViewModel.onMemoryPressure()
        super.onLowMemory()
    }

    private fun requestExternalApp(view: WebView, target: dev.junta.firmamobile.browser.ExternalAppLink): Boolean {
        if (view !== currentWebView || pendingExternalApp != null || pendingExternalHandoff != null ||
            externalHandoffFailed || certificatePanelVisible || !view.hasWindowFocus()
        ) return false
        val source = dev.junta.firmamobile.browser.PublicBrowserAddress.parse(view.url ?: "") ?: return false
        val token = externalAppConsent.reserve(view, currentNavigationEpoch) ?: return false
        pendingExternalApp = PendingExternalApp(token, source.host, target)
        return true
    }

    private fun clearExternalApp() {
        pendingExternalApp = null
        externalAppConsent.invalidate()
    }

    private fun launchExternalApp(request: PendingExternalApp, fallback: Boolean) {
        if (pendingExternalApp !== request) return
        // Consume the exact owner/epoch ticket before the external side effect.
        if (!externalAppConsent.consume(request.token)) { clearExternalApp(); return }
        pendingExternalApp = null
        val intent = if (fallback) request.target.fallbackIntent() else request.target.minimalIntent()
        if (intent == null) return
        cancelSigning(SigningCancelReason.NAVIGATION)
        try {
            withBrowserExternalReturn { startActivity(intent) }
        } catch (_: android.content.ActivityNotFoundException) {
            externalHandoffFailed = true
        } catch (_: SecurityException) {
            externalHandoffFailed = true
        }
    }

    private fun canRequestExternalHandoff(): Boolean {
        val active = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            hasWindowFocus() && !certificatePanelVisible
        return active && pendingExternalHandoff == null && pendingExternalApp == null
    }

    private fun canConfirmExternalHandoff(pending: PendingExternalHandoff): Boolean {
        val active = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            !isFinishing && !isDestroyed
        val current = !certificatePanelVisible && pendingExternalHandoff === pending &&
            pending.request.navigationEpoch == currentNavigationEpoch
        return active && current && android.os.SystemClock.elapsedRealtime() < pending.expiresAtElapsedMs
    }

    private fun confirmExternalHandoff(pending: PendingExternalHandoff) {
        val valid = canConfirmExternalHandoff(pending)
        if (pendingExternalHandoff === pending) pendingExternalHandoff = null
        if (valid) launchExternalHandoff(pending.request)
    }

    private fun requestExternalHandoff(kind: dev.junta.firmamobile.browser.ExternalHandoff.Kind, uri: Uri) {
        if (!canRequestExternalHandoff()) return
        val host = if (kind == dev.junta.firmamobile.browser.ExternalHandoff.Kind.BROWSER) {
            uri.host
        } else {
            currentWebView?.url?.let { Uri.parse(it).host }
        }
        val request = dev.junta.firmamobile.browser.ExternalHandoff.Request(
            kind, uri, currentNavigationEpoch, host,
        )
        if (dev.junta.firmamobile.browser.ExternalHandoff.intentFor(request) == null) {
            externalHandoffFailed = true
        } else {
            val expiresAt = android.os.SystemClock.elapsedRealtime() + EXTERNAL_HANDOFF_TTL_MILLIS
            pendingExternalHandoff = PendingExternalHandoff(request, expiresAt)
        }
    }

    private fun launchExternalHandoff(request: dev.junta.firmamobile.browser.ExternalHandoff.Request) {
        val intent = dev.junta.firmamobile.browser.ExternalHandoff.intentFor(request) ?: return
        cancelSigning(SigningCancelReason.NAVIGATION)
        try {
            withBrowserExternalReturn { startActivity(intent) }
        } catch (_: android.content.ActivityNotFoundException) {
            externalHandoffFailed = true
        } catch (_: SecurityException) {
            externalHandoffFailed = true
        }
    }

    private fun <T> withBrowserExternalReturn(onToken: (UUID?) -> Unit = {}, action: () -> T): T {
        val token = currentWebView?.let { browserExternalReturn.begin(it, currentNavigationEpoch) }
        onToken(token)
        return try {
            action()
        } catch (error: Exception) {
            onToken(null)
            token?.let(browserExternalReturn::cancel)
            throw error
        }
    }

    private fun launchCertificatePicker() {
        cancelSigning(SigningCancelReason.CERTIFICATE_LOCKED)
        certificateViewModel.prepareForCertificateSelection()
        launchCertificateDocumentPicker(certificatePicker)
    }

    private fun launchCertificateDocumentPicker(
        picker: androidx.activity.result.ActivityResultLauncher<Array<String>>,
    ) {
        try {
            withBrowserExternalReturn(onToken = { certificateReturnToken = it }) {
                picker.launch(PKCS12_MIME_TYPES)
            }
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(
                this,
                R.string.external_handoff_unavailable_title,
                android.widget.Toast.LENGTH_LONG,
            ).show()
        } catch (_: SecurityException) {
            android.widget.Toast.makeText(
                this,
                R.string.external_handoff_unavailable_title,
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }

    override fun onDestroy() {
        wave1EntryState.clearAll()
        nativeSaveLedger.invalidateOwner()
        navigation.clearBrowserSessions()
        (application as JuntaFirmaApplication).certificateUnlockAuthentication.unbind(this)
        revokeExternalOwner()
        externalAfirma?.close()
        externalAfirma = null
        (application as JuntaFirmaApplication).signingAdmission.let {
            it.releaseExternal(this)
            it.unregisterPortal(this, activityPortalBusy)
        }
        if (browserFileChooserDelegate.isInitialized()) browserFileChooser.close()
        if (::catalogSmokeHook.isInitialized) catalogSmokeHook.stop()
        signing?.close()
        super.onDestroy()
        verificationJournal.clear()
    }

    private fun externalAfirmaActive() = (application as JuntaFirmaApplication).signingAdmission.externalActive

    private fun prepareMiniAppletSigning(
        request: MiniAppletBridgeRequest,
        reply: SigningReplySink,
    ) {
        signing?.prepareMiniAppletSigning(request, reply) ?: run {
            request.normalized.close()
            runCatching { reply.failure(SigningErrorCode.PROTOCOL_FAILED) }
        }
    }

    private fun recordMiniAppletBridgeDiagnostic(
        request: MiniAppletBridgeRequest,
        stage: String,
        errorCode: SigningErrorCode?,
    ) {
        if (!BuildConfig.ALLOW_QA_PROFILES) return
        (application as JuntaFirmaApplication).sanitizedLogger.recordMiniAppletBridge(
            stage = stage,
            originHost = request.normalized.context.origin.host,
            algorithm = request.normalized.algorithm.name,
            format = request.normalized.format.name,
            errorCode = errorCode?.name,
        )
    }

    private fun recordLugoProtocolStage(stage: String) {
        if (!BuildConfig.ALLOW_QA_PROFILES) return
        (application as JuntaFirmaApplication).sanitizedLogger.recordMiniAppletBridge(
            stage = "LUGO_PROTOCOL_$stage",
            originHost = "sede.deputacionlugo.org",
        )
    }

    private fun prepareMelillaBatchSigning(
        request: MelillaBatchBridgeRequest,
        reply: MelillaBatchReplyChannel,
    ) {
        signing?.prepareMelillaBatchSigning(request, reply)
            ?: runCatching { reply.failure(SigningErrorCode.INVALID_REQUEST) }
    }

    private fun confirmSigning(requestId: UUID) {
        signing?.confirmSigning(requestId)
    }

    private fun cancelSigning(
        reason: SigningCancelReason,
        requestId: UUID? = null,
    ) {
        signing?.cancelSigning(reason, requestId)
    }

    private fun dismissSigningState() {
        signing?.dismissSigningState()
    }

    private fun currentSigningOrigin() =
        (destination as? AppDestination.Browser)?.profileId?.let { selectedProfileId ->
            currentWebView?.url?.let { url ->
                runCatching {
                    JuntaOriginPolicy.signingOriginFor(Uri.parse(url), selectedProfileId)
                }.getOrNull()
            }
        }

    private fun onTunnelRouteEvent(requestId: UUID, event: TunnelRouteEvent) {
        lifecycleScope.launch(Dispatchers.Main.immediate) {
            if (signing?.onTunnelRouteEvent(requestId, event) == true) {
                (application as JuntaFirmaApplication).sanitizedLogger.recordTunnelRouteEvent(event)
            }
        }
    }

    private fun activeWebViewMatches(profileId: ProfileId): Boolean {
        val browser = destination as? AppDestination.Browser ?: return false
        if (browser.profileId != profileId) return false
        val currentUrl = currentWebView?.url ?: return false
        val uri = runCatching { URI(currentUrl) }.getOrNull() ?: return false
        return BuiltInSiteProfiles.runtimeRegistry.resolveForProfile(profileId, uri)?.profile?.profileId == profileId
    }

    private fun smokeAdapterId(profileId: ProfileId): String? {
        val profile = BuiltInSiteProfiles.runtimeRegistry.profile(profileId) ?: return null
        return when {
            Capability.SIGN in profile.capabilities -> BuiltInProtocolAdapterRegistry.registry
                .resolve(profileId, ProtocolOperation.SIGN)
                ?.signingProtocolId
                ?.value
            Capability.CLIENT_TLS_AUTH in profile.capabilities -> "client-tls-auth"
            else -> "browse-only"
        }
    }

    companion object {
        private const val EXTERNAL_OWNER_TRANSITION_MILLIS = 500L
        private const val EXTERNAL_HANDOFF_TTL_MILLIS = 120_000L
        private const val NATIVE_SAVE_MARKER_KEY = "afirma_save_picker_marker"
        private const val EXTERNAL_AFIRMA_TICK_MILLIS = 1_000L

        private object OpenableDocumentContract : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>): Intent =
                super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
        }

        private val PKCS12_MIME_TYPES = arrayOf(
            CertificateRepository.MIME_X_PKCS12,
            CertificateRepository.MIME_PKCS12,
            CertificateRepository.MIME_OCTET_STREAM,
        )
    }
}

internal enum class SigningFlowKind {
    ORDINARY,
    BATCH,
}

internal data class SigningFlowOwner(
    val kind: SigningFlowKind,
    val requestId: UUID,
)

internal class SigningFlowOwnershipGate {
    private var owner: SigningFlowOwner? = null

    @Synchronized
    fun acquire(kind: SigningFlowKind, requestId: UUID): Boolean {
        if (owner != null) return false
        owner = SigningFlowOwner(kind, requestId)
        return true
    }

    @Synchronized
    fun current(): SigningFlowOwner? = owner

    @Synchronized
    fun release(kind: SigningFlowKind, requestId: UUID): Boolean {
        if (owner != SigningFlowOwner(kind, requestId)) return false
        owner = null
        return true
    }
}
