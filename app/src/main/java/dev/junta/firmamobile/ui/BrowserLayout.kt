package dev.junta.firmamobile.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.cobrePress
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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import dev.junta.firmamobile.afirma.servlet.AfirmaDeferredResolver
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalController
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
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
import dev.junta.firmamobile.profile.TrustMode
import dev.junta.firmamobile.security.SanitizedLogger
import dev.junta.firmamobile.signing.SigningCancelReason
import dev.junta.firmamobile.signing.SigningReplySink
import dev.junta.firmamobile.signing.SigningUiState
import androidx.compose.runtime.CompositionLocalProvider
import dev.junta.firmamobile.ui.browseraddons.LocalPageReadiness
import dev.junta.firmamobile.ui.browseraddons.PagePrintButton
import dev.junta.firmamobile.ui.browseraddons.rememberPageActions
import dev.junta.firmamobile.ui.browseraddons.PortalCover
import dev.junta.firmamobile.ui.browseraddons.PortalUnlockReminder
import dev.junta.firmamobile.ui.browseraddons.directoryLabel
import java.util.UUID
import java.net.URI
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.concurrent.atomic.AtomicReference

// Compose entry point: one slot per browser action keeps BrowserScreen wiring explicit.
@Suppress("FunctionNaming", "LongMethod", "LongParameterList")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BrowserLayout(
    certificateOwner: String,
    currentUrl: String = JuntaOriginPolicy.START_URL,
    profileName: String? = null,
    trustLabel: String = stringResource(R.string.browser_site_status),
    browserInsets: WindowInsets = BrowserWindowInsetsPolicy.current(),
    onBack: () -> Unit,
    onHome: () -> Unit,
    onReload: () -> Unit,
    onChangeCertificate: () -> Unit,
    onLockCertificate: () -> Unit,
    onClearCurrentSite: () -> Unit,
    onClearSession: () -> Unit,
    onDeleteAllBrowserData: () -> Unit,
    onOpenInBrowser: (() -> Unit)? = null,
    certificateAvailable: Boolean = true,
    clearCurrentOriginOnly: Boolean = false,
    desktopSite: Boolean = false,
    onToggleDesktopSite: (() -> Unit)? = null,
    cookieCompatibility: dev.junta.firmamobile.browser.SessionThirdPartyCookies? = null,
    cookieConsentAllowed: () -> Boolean = { true },
    cookieNavigationEpoch: () -> Long = { 0L },
    imeVisible: Boolean = WindowInsets.isImeVisible,
    content: @Composable (Modifier) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val compact = BrowserViewportPolicy.compact(
        configuration.screenHeightDp, LocalDensity.current.fontScale,
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE, imeVisible,
    )
    // Keep the certificate explanation if opening the dialog dismisses the IME.
    var siteInfoWithCertificate by remember(currentUrl) { mutableStateOf<Boolean?>(null) }
    val showInfo: () -> Unit = {
        cookieCompatibility?.invalidatePending()
        siteInfoWithCertificate = compact
    }
    val showCertificateInfo: () -> Unit = {
        cookieCompatibility?.invalidatePending()
        siteInfoWithCertificate = true
    }
    val cookieSessionEnabled = cookieCompatibility?.sessionEnabled == true
    var pendingClearReview by rememberSaveable(stateSaver = BrowserClearScopeOwnerStateSaver) {
        mutableStateOf<BrowserClearScopeOwnerState?>(null)
    }
    val activeClearReview = pendingClearReview?.takeIf {
        it.matches(currentUrl, clearCurrentOriginOnly, cookieSessionEnabled)
    }
    LaunchedEffect(pendingClearReview, activeClearReview) {
        if (pendingClearReview != null && activeClearReview == null) pendingClearReview = null
    }

    val cookieMenu = rememberCookieCompatibilityMenu(cookieCompatibility, cookieNavigationEpoch) {
        cookieConsentAllowed() && !browserLayoutDialogOpen(
            siteInfoWithCertificate,
            activeClearReview?.mode == BrowserClearScopeMode.CURRENT_SITE,
            activeClearReview?.mode == BrowserClearScopeMode.SESSION,
            activeClearReview?.mode == BrowserClearScopeMode.ALL_DATA,
        )
    }

    val actions = rememberPageActions(
        currentUrl, profileName != null, cookieNavigationEpoch,
        allowed = { pageActionsAllowed(cookieConsentAllowed, siteInfoWithCertificate, activeClearReview) },
        change = onChangeCertificate,
    )
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            if (certificateAvailable && !imeVisible) PortalUnlockReminder(currentUrl)
        },
        topBar = {
            viewportToolbar(compact, browserInsets, showCertificateInfo) { toolbarModifier ->
                IndustrialBrowserTopBar(
                    host = BrowserAddressPresentation.hostOf(
                        currentUrl,
                        unavailableAddress = stringResource(R.string.browser_address_unavailable),
                    ),
                    onBack = onBack,
                    onHome = onHome,
                    onReload = onReload,
                    desktopSite = desktopSite,
                    onToggleDesktopSite = onToggleDesktopSite,
                    onChangeCertificate = actions.pick,
                    onLockCertificate = onLockCertificate,
                    onClearCurrentSiteRequested = {
                        cookieCompatibility?.invalidatePending()
                        pendingClearReview = BrowserClearScopeOwnerState.forLiveScope(
                            BrowserClearScopeMode.CURRENT_SITE, currentUrl, clearCurrentOriginOnly,
                            cookieSessionEnabled,
                        )
                    },
                    onClearSessionRequested = {
                        cookieCompatibility?.invalidatePending()
                        pendingClearReview = BrowserClearScopeOwnerState.forLiveScope(
                            BrowserClearScopeMode.SESSION, currentUrl, clearCurrentOriginOnly,
                            cookieSessionEnabled,
                        )
                    },
                    onDeleteAllBrowserDataRequested = {
                        cookieCompatibility?.invalidatePending()
                        pendingClearReview = BrowserClearScopeOwnerState.forLiveScope(
                            BrowserClearScopeMode.ALL_DATA, currentUrl, clearCurrentOriginOnly,
                            cookieSessionEnabled,
                        )
                    },
                    onOpenInBrowser = onOpenInBrowser,
                    onShowSiteInformation = showInfo,
                    cookieMenu = cookieMenu,
                    modifier = toolbarModifier,
                )
            }
        },
        bottomBar = {
            if (compact) {
                // Transfer only the remaining bottom inset, never IME plus navigation-bar heights.
                Spacer(Modifier.windowInsetsBottomHeight(browserInsets))
            } else {
                val bottom = browserInsets.only(WindowInsetsSides.Bottom)
                Row(
                    modifier = Modifier.windowInsetsPadding(browserInsets.only(WindowInsetsSides.Horizontal)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrowserCertificateStrip(
                        certificateOwner = certificateOwner,
                        certificateAvailable = certificateAvailable,
                        modifier = Modifier.weight(1f).testTag(BROWSER_BOTTOM_BAR_TAG).clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.browser_site_information),
                            onClick = showCertificateInfo,
                        ),
                        windowInsets = bottom,
                    )
                    // Siblings share one bottom edge. Neither the print button nor the strip can consume it twice.
                    actions.print?.let { print ->
                        Box(Modifier.windowInsetsPadding(bottom)) { PagePrintButton(print) }
                    }
                }
            }
        },
    ) { padding ->
        val viewport = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            .windowInsetsPadding(browserInsets.only(WindowInsetsSides.Horizontal))
        CompositionLocalProvider(LocalPageReadiness provides actions.readiness) {
            Box(viewport) {
                content(Modifier.fillMaxSize())
                PortalCover(actions.readiness, cookieNavigationEpoch())
            }
        }
    }

    siteInfoWithCertificate?.let { includeCertificate ->
        val summary = browserLayoutTrustSummary(
            includeCertificate || compact, certificateAvailable, certificateOwner, trustLabel,
        )
        SiteDetails(currentUrl, profileName, summary) { siteInfoWithCertificate = null }
    }

    activeClearReview?.let { review ->
        BrowserClearScopeDialog(
            mode = review.mode,
            currentUrl = currentUrl,
            options = review.options(),
            onDismiss = { pendingClearReview = null },
            onConfirm = {
                pendingClearReview = null
                when (review.mode) {
                    BrowserClearScopeMode.CURRENT_SITE -> onClearCurrentSite()
                    BrowserClearScopeMode.SESSION -> onClearSession()
                    BrowserClearScopeMode.ALL_DATA -> onDeleteAllBrowserData()
                }
            },
        )
    }
}

@Composable
private fun SiteDetails(currentUrl: String, name: String?, summary: String, dismiss: () -> Unit) {
    val host = BrowserAddressPresentation.exactHostOf(currentUrl)
    val hint = if (host == null) null else stringResource(directoryLabel(currentUrl))
    CompositionLocalProvider(LocalSiteDirectoryHint provides hint) {
        BrowserSiteInformationDialog(
            profileName = name,
            host = host.orEmpty(),
            trustLabel = summary,
            onDismiss = dismiss,
        )
    }
}

private fun pageActionsAllowed(canLeave: () -> Boolean, siteInfo: Boolean?, clearing: BrowserClearScopeOwnerState?) =
    siteInfo == null && clearing == null && canLeave()

/** The toolbar keeps its original width in regular layouts; only its decorative strip moves when compact. */
@Composable
private fun viewportToolbar(
    compact: Boolean,
    insets: WindowInsets,
    onCertificateInfo: () -> Unit,
    controls: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().testTag(BROWSER_TOOLBAR_TAG)
            .background(JuntaPaper)
            .windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        val showSiteInfo = BrowserViewportPolicy.showCompactSiteInfoButton(compact, maxWidth)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            controls(Modifier.weight(1f))
            if (showSiteInfo) {
                IconButton(
                    onClick = onCertificateInfo,
                    modifier = Modifier.size(48.dp).cobrePress().testTag("browser-certificate-site-information"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_ui_shield),
                        contentDescription = stringResource(R.string.browser_site_information),
                        tint = Firma.accentText,
                    )
                }
            }
        }
    }
}

@Composable
private fun browserLayoutTrustSummary(
    includeCertificate: Boolean,
    certificateAvailable: Boolean,
    certificateOwner: String,
    trustLabel: String,
): String {
    if (!includeCertificate) return trustLabel
    val status = if (certificateAvailable) {
        stringResource(R.string.browser_certificate_status, certificateDisplayNameText(certificateOwner))
    } else {
        stringResource(R.string.browser_no_unlocked_certificate)
    }
    return "$trustLabel\n$status"
}

private fun browserLayoutDialogOpen(
    siteInfoWithCertificate: Boolean?,
    confirmClearCurrentSite: Boolean,
    confirmClearSession: Boolean,
    confirmDeleteAllData: Boolean,
): Boolean = siteInfoWithCertificate != null || confirmClearCurrentSite || confirmClearSession || confirmDeleteAllData
