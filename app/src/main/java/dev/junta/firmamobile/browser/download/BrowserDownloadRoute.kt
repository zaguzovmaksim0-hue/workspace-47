package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.browser.PublicBrowserAddress

internal enum class BrowserDownloadRoute { DATA, BLOB, POST, GET, UNSUPPORTED }

/** Chooses capture only; URL validation and document handling belong to the selected path. */
internal fun selectBrowserDownloadRoute(url: String, method: ObservedMethod?): BrowserDownloadRoute = when {
    url.regionMatches(0, "data:", 0, 5, ignoreCase = true) -> BrowserDownloadRoute.DATA
    url.regionMatches(0, "blob:", 0, 5, ignoreCase = true) -> BrowserDownloadRoute.BLOB
    else -> when (method) {
        ObservedMethod.GET -> BrowserDownloadRoute.GET
        ObservedMethod.POST -> BrowserDownloadRoute.POST
        ObservedMethod.OTHER, null -> BrowserDownloadRoute.UNSUPPORTED
    }
}

/** Pure capture decision shared by the listener and JVM regression tests. */
internal class BrowserDownloadSource(val page: String, val method: ObservedMethod?, val fromPopup: Boolean = false) {
    // The fallback knows only the opener origin, never an authenticated child page.
    fun allowsBrowserCookiesAt(url: String): Boolean =
        !fromPopup || PopupDownloadProvenance.exactOrigin(url) == page
}

internal fun resolveBrowserDownloadSource(
    page: String?,
    method: ObservedMethod?,
    consumePopup: () -> String?,
): BrowserDownloadSource? {
    return when {
        page != null && PublicBrowserAddress.parseNavigation(page.substringBefore('#')) != null ->
            BrowserDownloadSource(page, method)
        page != null && page.substringBefore('#') != "about:blank" -> null
        else -> consumePopup()
            ?.takeIf { method != ObservedMethod.POST && method != ObservedMethod.OTHER }
            ?.let { BrowserDownloadSource(it, ObservedMethod.GET, fromPopup = true) }
    }
}
