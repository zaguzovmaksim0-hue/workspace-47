package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.ClientCertPreferenceClearResult
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.browser.SiteClearResult
import java.util.Locale

private const val DEFAULT_DISPLAY_HTTPS_PORT = 443

/**
 * Automatic pre-entry cleanup only surfaces actual failures when no manual notice is active,
 * and never overwrites an existing manual clear notice or flashes expected cookie limitations.
 */
internal fun mergeAutomaticSessionClearNotice(
    currentNotice: SiteClearResult?,
    automaticResult: SiteClearResult,
): SiteClearResult? = when {
    currentNotice != null -> currentNotice
    automaticResult == SiteClearResult.FAILED -> SiteClearResult.FAILED
    else -> null
}

/**
 * Keep manual site-clear notices across the clear-triggered reload (including same-origin redirects),
 * then dismiss non-fatal notices on onward navigation. Failed notices stay while suppression is active.
 */
internal fun retainSiteClearNoticeOnNavigation(
    currentNotice: SiteClearResult?,
    nextUrl: String,
    entryUrl: String,
    suppressEntryAfterFailedSiteClear: Boolean,
    retainingClearReload: Boolean = false,
): SiteClearResult? = when {
    currentNotice == null -> null
    suppressEntryAfterFailedSiteClear -> currentNotice
    retainingClearReload && sameCanonicalHttpsOrigin(nextUrl, entryUrl) -> currentNotice
    else -> null
}

internal fun retainGlobalClearNoticeOnNavigation(
    currentNotice: Boolean?,
    nextUrl: String,
    entryUrl: String,
    retainingClearReload: Boolean = false,
): Boolean? = when {
    currentNotice == null -> null
    !currentNotice && retainingClearReload -> false
    retainingClearReload && sameCanonicalHttpsOrigin(nextUrl, entryUrl) -> currentNotice
    else -> null
}

internal enum class InPlaceClientAuthNavigationAction {
    NONE,
    CONTINUE_AUTH_FLOW,
    RETIRE_PRESERVING_WEBVIEW,
    ABANDON,
}

internal fun inPlaceClientAuthNavigationAction(
    hasHandler: Boolean,
    hasProceeded: Boolean,
    isAuthFlowUrl: Boolean,
): InPlaceClientAuthNavigationAction = when {
    !hasHandler -> InPlaceClientAuthNavigationAction.NONE
    hasProceeded && isAuthFlowUrl -> InPlaceClientAuthNavigationAction.CONTINUE_AUTH_FLOW
    hasProceeded -> InPlaceClientAuthNavigationAction.RETIRE_PRESERVING_WEBVIEW
    else -> InPlaceClientAuthNavigationAction.ABANDON
}

/**
 * A superseded preference-clear callback means a newer clear generation is already running.
 * Keep the live WebView preserved until the active barrier settles (CLEARED or FAILED).
 */
internal fun shouldReleasePreservedWebViewAfterClear(
    result: ClientCertPreferenceClearResult,
    barrierState: ClientCertPreferenceBarrierState,
): Boolean = result != ClientCertPreferenceClearResult.SUPERSEDED ||
    barrierState != ClientCertPreferenceBarrierState.CLEARING

/**
 * A manual reload owns its redirect chain until the first accepted page finish.
 * A new document start after settlement is onward navigation even for POSTs
 * and scripts that never generate a gestured override callback.
 */
internal enum class ClearReloadRetentionState {
    IDLE,
    AWAITING_RELOAD_FINISH,
    SETTLED_ON_RELOAD_PAGE;

    fun onNavigationStarted(url: String, entryUrl: String): ClearReloadRetentionState =
        if (this == AWAITING_RELOAD_FINISH && sameCanonicalHttpsOrigin(url, entryUrl)) this else IDLE

    fun onAdmittedRedirect(url: String, entryUrl: String): ClearReloadRetentionState =
        if (this != IDLE && sameCanonicalHttpsOrigin(url, entryUrl)) AWAITING_RELOAD_FINISH else this

    fun onPageFinished(url: String, entryUrl: String): ClearReloadRetentionState = when {
        this == IDLE || !sameCanonicalHttpsOrigin(url, entryUrl) -> IDLE
        else -> SETTLED_ON_RELOAD_PAGE
    }
}

/** The notice payload and its reload phase transition together, even for a same-URL POST. */
internal data class ClearReloadNotices(
    val phase: ClearReloadRetentionState,
    val site: SiteClearResult?,
    val global: Boolean?,
) {
    fun onNavigationStarted(url: String, entryUrl: String, suppress: Boolean): ClearReloadNotices {
        val next = phase.onNavigationStarted(url, entryUrl)
        val settled = phase == ClearReloadRetentionState.SETTLED_ON_RELOAD_PAGE
        val retain = next == ClearReloadRetentionState.AWAITING_RELOAD_FINISH
        val nextSite = if (settled && !suppress) null else
            retainSiteClearNoticeOnNavigation(site, url, entryUrl, suppress, retain)
        val nextGlobal = if (settled) null else retainGlobalClearNoticeOnNavigation(global, url, entryUrl, retain)
        return ClearReloadNotices(next, nextSite, nextGlobal)
    }

    fun onExplicitNavigation(suppress: Boolean): ClearReloadNotices =
        ClearReloadNotices(ClearReloadRetentionState.IDLE, site.takeIf { suppress }, null)
}

internal fun retainClearReloadOnNavigation(
    retaining: Boolean,
    nextUrl: String,
    entryUrl: String,
): Boolean = retaining && sameCanonicalHttpsOrigin(nextUrl, entryUrl)

private fun sameCanonicalHttpsOrigin(firstUrl: String, secondUrl: String): Boolean {
    val first = canonicalHttpsOrigin(firstUrl)
    val second = canonicalHttpsOrigin(secondUrl)
    return first != null && first == second
}

private fun canonicalHttpsOrigin(rawUrl: String): String? =
    PublicBrowserAddress.parseNavigation(rawUrl)?.let { parsed ->
        val host = parsed.host?.lowercase(Locale.ROOT)
        val port = if (parsed.port == -1) DEFAULT_DISPLAY_HTTPS_PORT else parsed.port
        host?.let { "https://$it:$port" }
    }
