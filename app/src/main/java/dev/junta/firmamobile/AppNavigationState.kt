package dev.junta.firmamobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.ui.shell.FirmaTab
import java.net.URI
import java.util.UUID

internal object AppNavigationRoutes {
    const val CERTIFICATE = "certificate"
    const val CATALOG = "catalog"
    const val DOCUMENTS = "documents"
    const val ASSISTANT = "assistant"
    const val SESSION_ARG = "sessionId"
    const val BROWSER = "browser/{$SESSION_ARG}"

    fun browser(sessionId: String): String = "browser/$sessionId"
}

internal sealed interface AppDestination {
    data object Certificate : AppDestination

    data object Catalog : AppDestination

    data object Documents : AppDestination

    data object Assistant : AppDestination

    data class Browser(
        val profileId: ProfileId?,
        val entryUrl: URI,
    ) : AppDestination
}

internal val AppDestination.tab: FirmaTab
    get() = when (this) {
        AppDestination.Certificate -> FirmaTab.Home
        AppDestination.Catalog, is AppDestination.Browser -> FirmaTab.Portals
        AppDestination.Documents -> FirmaTab.Documents
        AppDestination.Assistant -> FirmaTab.Assistant
    }

internal val AppDestination.routePattern: String
    get() = when (this) {
        AppDestination.Certificate -> AppNavigationRoutes.CERTIFICATE
        AppDestination.Catalog -> AppNavigationRoutes.CATALOG
        AppDestination.Documents -> AppNavigationRoutes.DOCUMENTS
        AppDestination.Assistant -> AppNavigationRoutes.ASSISTANT
        is AppDestination.Browser -> AppNavigationRoutes.BROWSER
    }

internal data class AppBrowserSession(
    val profileId: ProfileId?,
    val entryUrl: URI,
)

/**
 * Browser routes contain only random handles. The URI remains in this host's memory; no URI,
 * credential or WebView state is persisted in the route or restored after host loss.
 */
internal class AppBrowserSessionRegistry {
    private val sessions = mutableMapOf<String, AppBrowserSession>()

    @Synchronized
    fun create(profileId: ProfileId?, entryUrl: URI): String {
        val sessionId = UUID.randomUUID().toString()
        val session = AppBrowserSession(profileId, entryUrl)
        if (withResolvedProfile(session) != null) sessions[sessionId] = session
        return sessionId
    }

    @Synchronized
    fun resolve(sessionId: String): AppBrowserSession? {
        val session = sessions[sessionId] ?: return null
        return withResolvedProfile(session).also { if (it == null) sessions.remove(sessionId) }
    }

    private fun withResolvedProfile(session: AppBrowserSession): AppBrowserSession? =
        when (session.profileId) {
            null -> session
            else -> resolveProfileOrNull(session.profileId)?.let { session }
        }

    private fun resolveProfileOrNull(profileId: ProfileId) =
        runCatching { BuiltInSiteProfiles.runtimeRegistry.profile(profileId) }.getOrNull()

    @Synchronized
    fun invalidate(sessionId: String) {
        sessions.remove(sessionId)
    }

    @Synchronized
    fun clearAll() {
        sessions.clear()
    }
}

/**
 * Root destination and certificate overlay of one Activity host. Deliberately not a retained ViewModel:
 * a recreated host must start on Certificate with the panel closed, never restore a browser.
 * Callers run their side effects (signing cancellation, WebView release) before the command.
 */
internal class AppNavigationState(
    private val browserSessions: AppBrowserSessionRegistry = AppBrowserSessionRegistry(),
) {
    private data class Route(val destination: AppDestination, val sessionId: String? = null)
    private var route by mutableStateOf(Route(AppDestination.Certificate))
    private var resolvedBrowserSessionId: String? = null
    val destination get() = route.destination
    val activeBrowserSessionId get() = route.sessionId
    var certificatePanelVisible by mutableStateOf(false)
        private set

    @Synchronized
    fun showCertificate() = replace(Route(AppDestination.Certificate))

    @Synchronized
    fun showCatalog() = replace(Route(AppDestination.Catalog))

    /** Shell commands cannot dismiss a protected overlay or displace a live portal. */
    @Synchronized
    fun showTab(tab: FirmaTab) {
        if (certificatePanelVisible || destination is AppDestination.Browser) return
        when (tab) {
            FirmaTab.Home -> showCertificate()
            FirmaTab.Portals -> showCatalog()
            FirmaTab.Documents -> replace(Route(AppDestination.Documents))
            FirmaTab.Assistant -> replace(Route(AppDestination.Assistant))
        }
    }

    @Synchronized
    fun openBrowser(profileId: ProfileId?, entryUrl: URI): String {
        val sessionId = browserSessions.create(profileId, entryUrl)
        if (browserSessions.resolve(sessionId) != null) {
            replace(Route(AppDestination.Browser(profileId, entryUrl), sessionId))
        }
        // Keep the String route contract: an unknown/inactive profile gets an unresolvable handle.
        return sessionId
    }

    private fun replace(next: Route) {
        // NavHost can recompose an outgoing entry before its DisposableEffect runs. Retire
        // authority now (the route), but leave its presentation data until that exact disposal.
        // Entries never looked up have no disposal callback and can be dropped immediately.
        route.sessionId?.takeUnless { it == resolvedBrowserSessionId }?.let(browserSessions::invalidate)
        route = next
    }

    /** Presentation lookup, including retiring routes. Only activeBrowserSessionId is current. */
    @Synchronized
    fun resolveBrowserSession(sessionId: String): AppBrowserSession? {
        val session = browserSessions.resolve(sessionId)
        if (session != null && route.sessionId == sessionId) resolvedBrowserSessionId = sessionId
        return session
    }

    @Synchronized
    fun invalidateBrowserSession(sessionId: String) {
        browserSessions.invalidate(sessionId)
        if (resolvedBrowserSessionId == sessionId) resolvedBrowserSessionId = null
        if (route.sessionId == sessionId) route = Route(AppDestination.Certificate)
    }

    @Synchronized
    fun clearBrowserSessions() {
        browserSessions.clearAll()
        resolvedBrowserSessionId = null
        if (route.sessionId != null) route = Route(AppDestination.Certificate)
    }

    fun showCertificatePanel() {
        certificatePanelVisible = true
    }

    fun hideCertificatePanel() {
        certificatePanelVisible = false
    }
}
