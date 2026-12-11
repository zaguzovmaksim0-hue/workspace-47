package dev.junta.firmamobile.ui

import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.SiteDataCleaner
import dev.junta.firmamobile.browser.WebViewProfileCapabilities
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchCoordinator
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchEvent
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchMenuItem
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchMenuState
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchResult
import dev.junta.firmamobile.browser.print.BrowserPagePdfExporter
import dev.junta.firmamobile.browser.print.BrowserPdfExportOptions
import dev.junta.firmamobile.browser.print.BrowserPdfExportResult
import dev.junta.firmamobile.browser.print.BrowserPrintPolicy
import dev.junta.firmamobile.catalog.scenarios.GuidedScenarioBanner
import dev.junta.firmamobile.catalog.scenarios.GuidedScenarioBannerOptions
import dev.junta.firmamobile.catalog.scenarios.GuidedScenarioCatalog
import dev.junta.firmamobile.catalog.scenarios.ScenarioLocale
import dev.junta.firmamobile.ui.polish.AntiFlashCoverPhase
import dev.junta.firmamobile.ui.polish.AntiFlashCoverState
import dev.junta.firmamobile.ui.polish.DarkWebViewAntiFlashPolicy
import dev.junta.firmamobile.ui.theme.JuntaInk
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

internal data class Wave1BrowserMenuActions(
    val hotCertSwitchState: HotCertSwitchMenuState,
    val onHotCertSwitch: () -> Unit,
    val exportPdfLabel: String,
    val exportPdfEnabled: Boolean,
    val onExportPdf: () -> Unit,
    val pendingHotSwitchConfirm: Boolean = false,
    val onConfirmHotSwitch: () -> Unit = {},
    val onDismissHotSwitch: () -> Unit = {},
    val pendingPrintConfirm: Boolean = false,
    val onConfirmPrint: () -> Unit = {},
    val onDismissPrint: () -> Unit = {},
)

internal val LocalWave1BrowserMenuActions = compositionLocalOf<Wave1BrowserMenuActions?> { null }

internal data class Wave1BrowserPageContext(
    val currentUrl: String,
    val certificateAvailable: Boolean,
    val hasBrowserError: Boolean,
    val webViewProvider: () -> WebView?,
    val isMainFrameCommitted: Boolean = false,
    val isLoading: Boolean = true,
    val hasTlsError: Boolean = false,
    val navigationGeneration: Long = 0L,
)

internal data class Wave1BrowserMenuCallbacks(
    val siteDataCleaner: SiteDataCleaner,
    val capabilitiesProvider: () -> WebViewProfileCapabilities,
    val onReloadAfterHotSwitch: () -> Unit,
    val onNotice: (String) -> Unit,
)

internal class BrowserAntiFlashController(
    darkModeEnabled: Boolean,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = darkModeEnabled)

    var coverState: AntiFlashCoverState by mutableStateOf(policy.state)
        private set

    fun dispatch(update: DarkWebViewAntiFlashPolicy.(Long) -> AntiFlashCoverState) {
        coverState = policy.update(clockMs())
    }
}

private const val DARK_LUMINANCE_THRESHOLD = 0.5f

internal val Color.isDarkSurface: Boolean
    get() = luminance() < DARK_LUMINANCE_THRESHOLD

private val currentConfigLocale: Locale
    @Composable get() = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.ENGLISH

internal object Wave1BrowserWiring {
    const val ANTI_FLASH_COVER_TAG = "browser-dark-anti-flash-cover"
    const val EXPORT_PDF_MENU_ITEM_TAG = "browser-export-pdf-menu-item"
    const val CATALOG_SCENARIOS_TAG = "catalog-guided-scenarios"

    fun applyWebViewAntiFlashBackground(
        webView: WebView,
        darkMode: Boolean,
        surfaceColorArgb: Int,
    ) {
        webView.setBackgroundColor(if (darkMode) surfaceColorArgb else AndroidColor.WHITE)
    }

    fun canHotSwitchCertificate(
        url: String?,
        certificateAvailable: Boolean,
    ): Boolean = certificateAvailable && BrowserPrintPolicy.isPrintableUrl(url)

    fun resolveExportPdfLabel(locale: Locale): String =
        when (locale.language.lowercase(Locale.ROOT)) {
            "es" -> "Guardar o imprimir como PDF"
            "ca" -> "Desar o imprimir com a PDF"
            "eu" -> "Gorde edo inprimatu PDF gisa"
            "gl" -> "Gardar ou imprimir como PDF"
            "ru" -> "Сохранить или распечатать в PDF"
            else -> "Save or print as PDF"
        }

    private val pdfErrorNotices = mapOf(
        "es" to "No se puede guardar esta página como PDF.",
        "ca" to "No es pot desar aquesta pàgina com a PDF.",
        "eu" to "Ezin da orri hau PDF gisa gorde.",
        "gl" to "Non se pode gardar esta páxina como PDF.",
        "ru" to "Не удалось сохранить эту страницу в PDF.",
        "en" to "Unable to save this page as PDF.",
    )
    private val hotSwitchReloadNotices = mapOf(
        "es" to "Certificado reiniciado. Recargando página…",
        "ca" to "Certificat reiniciat. Recarregant la pàgina…",
        "eu" to "Ziurtagiria berrezarri da. Orria birkargatzen…",
        "gl" to "Certificado reiniciado. Recargando a páxina…",
        "ru" to "Сертификат сброшен. Перезагрузка страницы…",
        "en" to "Certificate reset. Reloading page…",
    )
    private val hotSwitchPartialNotices = mapOf(
        "es" to "Sesión limpiada parcialmente. Para cambiar de certificado con seguridad, reinicia la app.",
        "ca" to "Sessió netejada parcialment. Per canviar de certificat amb seguretat, reinicia l'app.",
        "eu" to "Saioa partzialki garbitu da. Ziurtagiria segurtasunez aldatzeko, berrabiarazi aplikazioa.",
        "gl" to "Sesión limpada parcialmente. Para cambiar de certificado con seguridade, reinicia a app.",
        "ru" to "Сессия очищена частично. Для надёжной смены сертификата перезапустите приложение.",
        "en" to "Session partially cleared. Restart the app for an isolated certificate switch.",
    )
    private val hotSwitchFailedNotices = mapOf(
        "es" to "No se pudo cambiar el certificado en esta página.",
        "ca" to "No s'ha pogut canviar el certificat en aquesta pàgina.",
        "eu" to "Ezin izan da ziurtagiria aldatu orri honetan.",
        "gl" to "Non se puido cambiar o certificado nesta páxina.",
        "ru" to "Не удалось сменить сертификат на этой странице.",
        "en" to "Could not switch certificate on this page.",
    )

    fun resolveActionNotice(
        locale: Locale,
        pdfResult: BrowserPdfExportResult? = null,
        hotSwitchEvent: HotCertSwitchEvent? = null,
    ): String? {
        val lang = locale.language.lowercase(Locale.ROOT)
        val table = when {
            pdfResult is BrowserPdfExportResult.Rejected || pdfResult is BrowserPdfExportResult.Failed ->
                pdfErrorNotices
            hotSwitchEvent?.result == HotCertSwitchResult.READY_FOR_RELOAD ->
                hotSwitchReloadNotices
            hotSwitchEvent?.result == HotCertSwitchResult.PARTIAL_CLEAR_REQUIRES_FRESH_SESSION ->
                hotSwitchPartialNotices
            hotSwitchEvent?.result == HotCertSwitchResult.INVALID_URL ||
                hotSwitchEvent?.result == HotCertSwitchResult.FAILED ->
                hotSwitchFailedNotices
            else -> null
        }
        return table?.let { it[lang] ?: it.getValue("en") }
    }
}

@Composable
internal fun rememberWave1BrowserMenuActions(
    page: Wave1BrowserPageContext,
    callbacks: Wave1BrowserMenuCallbacks,
): Wave1BrowserMenuActions {
    val context = LocalContext.current
    val activeLocale = currentConfigLocale
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val latestPage by rememberUpdatedState(page)
    val latestCallbacks by rememberUpdatedState(callbacks)
    val isActive = remember { AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { isActive.set(false) } }
    val coordinator = remember(callbacks.siteDataCleaner) {
        HotCertSwitchCoordinator(
            siteDataCleaner = callbacks.siteDataCleaner,
            capabilitiesProvider = { latestCallbacks.capabilitiesProvider() },
        )
    }
    val isBusy by coordinator.isBusy.collectAsState()
    var pendingHotSwitchConfirm by remember { mutableStateOf(false) }
    var pendingPrintConfirm by remember { mutableStateOf(false) }
    val hotCertState = HotCertSwitchMenuState(
        isBusy = isBusy,
        enabled = Wave1BrowserWiring.canHotSwitchCertificate(page.currentUrl, page.certificateAvailable),
        activeHost = BrowserAddressPresentation.exactHostOf(page.currentUrl),
        localeOverride = activeLocale,
    )
    val exportPdfEnabled = !page.isLoading &&
        page.isMainFrameCommitted &&
        !page.hasBrowserError &&
        !page.hasTlsError &&
        BrowserPrintPolicy.isPrintableUrl(page.currentUrl)
    return Wave1BrowserMenuActions(
        hotCertSwitchState = hotCertState,
        onHotCertSwitch = { if (hotCertState.enabled && !isBusy) pendingHotSwitchConfirm = true },
        exportPdfLabel = Wave1BrowserWiring.resolveExportPdfLabel(activeLocale),
        exportPdfEnabled = exportPdfEnabled,
        onExportPdf = { if (exportPdfEnabled) pendingPrintConfirm = true },
        pendingHotSwitchConfirm = pendingHotSwitchConfirm,
        onDismissHotSwitch = { pendingHotSwitchConfirm = false },
        onConfirmHotSwitch = {
            pendingHotSwitchConfirm = false
            executeWave1HotSwitch(
                coordinator = coordinator,
                page = latestPage,
                callbacks = latestCallbacks,
                runtime = HotSwitchDispatchRuntime(mainHandler, isActive, activeLocale),
            )
        },
        pendingPrintConfirm = pendingPrintConfirm,
        onDismissPrint = { pendingPrintConfirm = false },
        onConfirmPrint = {
            pendingPrintConfirm = false
            executeWave1ExportPdf(context, latestPage, activeLocale, latestCallbacks.onNotice)
        },
    )
}

private data class HotSwitchDispatchRuntime(
    val mainHandler: Handler,
    val isActive: AtomicBoolean,
    val locale: Locale,
)

private fun executeWave1HotSwitch(
    coordinator: HotCertSwitchCoordinator,
    page: Wave1BrowserPageContext,
    callbacks: Wave1BrowserMenuCallbacks,
    runtime: HotSwitchDispatchRuntime,
) {
    val targetUrl = page.webViewProvider()
        ?.let { view -> runCatching { view.url }.getOrNull() }
        ?.takeIf(String::isNotBlank)
        ?: page.currentUrl
    coordinator.switchCertificate(targetUrl, allowGlobalClientCertReset = true) { event ->
        runtime.mainHandler.post {
            if (!runtime.isActive.get()) return@post
            Wave1BrowserWiring.resolveActionNotice(runtime.locale, hotSwitchEvent = event)
                ?.let(callbacks.onNotice)
            if (event.result == HotCertSwitchResult.READY_FOR_RELOAD) {
                callbacks.onReloadAfterHotSwitch()
            }
        }
    }
}

private fun executeWave1ExportPdf(
    context: android.content.Context,
    snapshot: Wave1BrowserPageContext,
    locale: Locale,
    onNotice: (String) -> Unit,
) {
    val result = BrowserPagePdfExporter.exportCurrentPage(
        context = context,
        webView = snapshot.webViewProvider(),
        options = BrowserPdfExportOptions(
            externalPrintServiceConsentGranted = true,
            isMainFrameCommitted = snapshot.isMainFrameCommitted && !snapshot.isLoading,
            hasBrowserError = snapshot.hasBrowserError,
            hasTlsError = snapshot.hasTlsError,
            navigationGeneration = snapshot.navigationGeneration,
            jobNameOverride = "FirmaMobile_Document",
        ),
    )
    Wave1BrowserWiring.resolveActionNotice(locale, pdfResult = result)?.let(onNotice)
}

@Composable
internal fun Wave1BrowserConsentDialogs(actions: Wave1BrowserMenuActions) {
    if (actions.pendingHotSwitchConfirm) {
        AlertDialog(
            onDismissRequest = actions.onDismissHotSwitch,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text("Reset WebView client certificates") },
            text = {
                Text(
                    "This clears cached client-certificate decisions across the app's WebView " +
                        "and host site data so you can choose a different certificate.",
                )
            },
            confirmButton = {
                TextButton(onClick = actions.onConfirmHotSwitch) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismissHotSwitch) { Text("Cancel") }
            },
        )
    }
    if (actions.pendingPrintConfirm) {
        AlertDialog(
            onDismissRequest = actions.onDismissPrint,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(actions.exportPdfLabel) },
            text = {
                Text(
                    "Android's print service will receive this page so you can save it as PDF " +
                        "or print it. Continue only if you trust the selected print service.",
                )
            },
            confirmButton = {
                TextButton(onClick = actions.onConfirmPrint) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismissPrint) { Text("Cancel") }
            },
        )
    }
}

@Composable
internal fun Wave1BrowserOverflowItems(
    actions: Wave1BrowserMenuActions,
    onDismiss: () -> Unit = {},
) {
    HotCertSwitchMenuItem(
        state = actions.hotCertSwitchState,
        onClick = {
            onDismiss()
            actions.onHotCertSwitch()
        },
    )
    DropdownMenuItem(
        text = {
            Text(
                text = AnnotatedString(actions.exportPdfLabel),
                modifier = Modifier.fillMaxWidth(),
                color = JuntaInk,
                style = MaterialTheme.typography.bodyMedium,
                softWrap = true,
            )
        },
        leadingIcon = {
            Icon(
                painter = painterResource(R.drawable.ic_ui_document),
                contentDescription = null,
                tint = JuntaInk,
                modifier = Modifier.size(20.dp),
            )
        },
        onClick = {
            onDismiss()
            actions.onExportPdf()
        },
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(Wave1BrowserWiring.EXPORT_PDF_MENU_ITEM_TAG),
    )
}

@Composable
internal fun DarkWebViewAntiFlashOverlay(
    controller: BrowserAntiFlashController,
    modifier: Modifier = Modifier,
) {
    val state = controller.coverState
    LaunchedEffect(state.navigationId, state.phase, state.timeoutDeadlineMs) {
        if (state.phase == AntiFlashCoverPhase.OPAQUE && state.timeoutDeadlineMs != null) {
            delay(DarkWebViewAntiFlashPolicy.DEFAULT_SAFETY_TIMEOUT_MS)
            controller.dispatch { now -> onSafetyTimeout(now, state.navigationId) }
        }
    }
    if (!state.isCoverVisible) return
    val animatedAlpha by animateFloatAsState(
        targetValue = state.targetAlpha,
        animationSpec = tween(durationMillis = state.fadeOutDurationMs.toInt()),
        finishedListener = {
            if (state.phase == AntiFlashCoverPhase.FADING_OUT) {
                controller.dispatch { onFadeOutCompleted(state.navigationId) }
            }
        },
        label = "webview-anti-flash-alpha",
    )
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background.copy(alpha = animatedAlpha))
            .testTag(Wave1BrowserWiring.ANTI_FLASH_COVER_TAG),
    )
}

@Composable
internal fun BrowserGuidedScenarioOverlay(
    currentUrl: String,
    modifier: Modifier = Modifier,
) {
    val scenario = remember(currentUrl) {
        currentUrl.takeIf(String::isNotBlank)?.let(GuidedScenarioCatalog::findBestMatchForUrl)
    }
    var dismissedScenarioId by rememberSaveable { mutableStateOf<String?>(null) }
    if (scenario == null || dismissedScenarioId == scenario.id.value) return
    val locale = ScenarioLocale.fromLocale(currentConfigLocale)
    GuidedScenarioBanner(
        scenario = scenario,
        locale = locale,
        modifier = modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        options = GuidedScenarioBannerOptions(
            initiallyCollapsed = false,
            onFinish = { dismissedScenarioId = scenario.id.value },
            onDismiss = { dismissedScenarioId = scenario.id.value },
        ),
    )
}

@Composable
internal fun CatalogGuidedScenarioStrip(
    onOpenScenarioUrl: ((URI) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val scenarios = GuidedScenarioCatalog.all
    if (scenarios.isEmpty()) return
    val locale = ScenarioLocale.fromLocale(currentConfigLocale)
    var selectedScenarioId by rememberSaveable { mutableStateOf(scenarios.first().id.value) }
    val activeScenario = remember(selectedScenarioId) {
        GuidedScenarioCatalog.findById(selectedScenarioId) ?: scenarios.first()
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(Wave1BrowserWiring.CATALOG_SCENARIOS_TAG),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items = scenarios, key = { it.id.value }) { scenario ->
                FilterChip(
                    selected = scenario.id == activeScenario.id,
                    onClick = { selectedScenarioId = scenario.id.value },
                    label = {
                        Text(
                            text = scenario.titleFor(locale),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        GuidedScenarioBanner(
            scenario = activeScenario,
            locale = locale,
            options = GuidedScenarioBannerOptions(
                initiallyCollapsed = true,
                onFinish = onOpenScenarioUrl?.let { open -> { open(activeScenario.officialUrl) } },
            ),
        )
    }
}
