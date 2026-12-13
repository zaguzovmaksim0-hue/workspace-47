package dev.junta.firmamobile

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.junta.firmamobile.catalog.PortalCatalogItem
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.certificate.CertificateSessionState
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.signing.share.ShareSignAdmissionRegistry
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.browseraddons.LocalPortalPreferences
import dev.junta.firmamobile.ui.browseraddons.PortalPreferences
import dev.junta.firmamobile.ui.certtools.CertificateHealthEntry
import dev.junta.firmamobile.ui.dnie.DnieCertificateEntry
import dev.junta.firmamobile.ui.documents.DocumentFeedback
import dev.junta.firmamobile.ui.documents.DocumentsScreen
import dev.junta.firmamobile.ui.polish.CryptoStampHaptics
import dev.junta.firmamobile.ui.settings.MaintenanceAndDiagnosticsSheet
import dev.junta.firmamobile.ui.shell.AppAppearancePreferences
import dev.junta.firmamobile.ui.shell.FirmaShell
import dev.junta.firmamobile.ui.shell.FirmaShellSlots
import dev.junta.firmamobile.ui.shell.FirmaShellState
import dev.junta.firmamobile.ui.shell.FirmaTab
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.shell.ShellFavorite
import dev.junta.firmamobile.widget.FirmaStatusWidgetProvider

internal fun widgetTab(action: String?): FirmaTab? = when (action) {
    FirmaStatusWidgetProvider.ACTION_OPEN_CATALOG -> FirmaTab.Portals
    FirmaStatusWidgetProvider.ACTION_SIGN_PDF -> FirmaTab.Documents
    else -> null
}

internal fun shareDestination(busy: Boolean, unlocked: Boolean): FirmaTab? = when {
    busy -> null
    unlocked -> FirmaTab.Documents
    else -> FirmaTab.Home
}

internal class RootTools(
    val navigation: AppNavigationState,
    val journal: InMemoryOperationJournal,
    val catalog: List<PortalCatalogItem>,
    val openPortal: (PortalCatalogItem) -> Unit,
    val busy: () -> Boolean,
    val refresh: (CertificateUiState.Unlocked) -> Unit,
)

@Composable
internal fun FirmaRoot(
    tools: RootTools,
    certificate: CertificateUiState,
    favorites: Set<PortalId>,
    content: @Composable () -> Unit,
) {
    val app = LocalContext.current.applicationContext as JuntaFirmaApplication
    val appearance = remember(app) { app.appearancePreferencesStoreForTest ?: AppAppearancePreferences(app) }
    val navigation = tools.navigation
    val current = navigation.destination
    val deadline = if (certificate is CertificateUiState.Unlocked) {
        (app.certificateSession.state() as? CertificateSessionState.Unlocked)?.expiresAt
    } else null
    val rail = remember(tools, favorites) {
        tools.catalog.filter { it.canOpen && it.portalId in favorites }.map { item ->
            ShellFavorite(item.displayName) { tools.openPortal(item) }
        }
    }
    val busy = tools.busy()
    val state = FirmaShellState(certificate, current.tab, current is AppDestination.Browser, busy, deadline, rail)
    val slots = FirmaShellSlots(
        certificateHealth = { CertificateHealthEntry(it, compact = true) },
        dnie = { DnieCertificateEntry() },
        maintenance = { MaintenanceAndDiagnosticsSheet(it, tools.journal.snapshot(), busy) },
        refreshUnlock = tools.refresh,
    )
    FirmaShell(
        state = state,
        appearance = appearance,
        slots = slots,
        onNavigate = { if (!tools.busy()) navigation.showTab(it) },
    ) {
        val preferences = PortalPreferences(reduceMotion = LocalReduceMotion.current, unlockExpiresAt = deadline)
        CompositionLocalProvider(LocalPortalPreferences provides preferences, content = content)
    }
}

@Composable
internal fun RootArrivals(
    tools: RootTools,
    certificate: CertificateUiState,
    widget: FirmaTab?,
    consumeWidget: () -> Unit,
) {
    val admission = ShareSignAdmissionRegistry.current
    val ticket by admission.pending.collectAsStateWithLifecycle()
    val busy = tools.busy() || tools.navigation.destination is AppDestination.Browser
    val unlocked = certificate is CertificateUiState.Unlocked
    LaunchedEffect(ticket, widget, busy, unlocked) {
        val pending = ticket
        if (widget != null) consumeWidget()
        if (pending != null && admission.available(pending)) {
            val target = shareDestination(busy || tools.busy(), unlocked)
            if (target == null) admission.reject(pending) else tools.navigation.showTab(target)
        } else if (widget != null && !busy && !tools.busy()) {
            tools.navigation.showTab(widget)
        }
    }
}

@Composable
internal fun DocumentRoot(tools: RootTools, state: CertificateUiState) {
    val view = LocalView.current
    val context = LocalContext.current
    val reduce = LocalReduceMotion.current
    val feedback = DocumentFeedback(reduce, tools.busy) {
        CryptoStampHaptics.performStamp(context, view, reduce)
    }
    BackHandler { tools.navigation.showCertificate() }
    DocumentsScreen(
        unlocked = state is CertificateUiState.Unlocked,
        journal = tools.journal,
        feedback = feedback,
        certificateCard = { CertificateHealthEntry(state) },
        onUnlock = { tools.navigation.showCertificate() },
    )
}
