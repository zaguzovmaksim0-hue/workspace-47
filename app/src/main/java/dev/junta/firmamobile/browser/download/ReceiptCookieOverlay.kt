package dev.junta.firmamobile.browser.download

import okhttp3.Cookie
import okhttp3.HttpUrl

/**
 * Per-transfer Set-Cookie overlay. Never writes to WebView. Once an exact issuer has
 * changed a cookie, WebView's old name/value cannot reappear for that path, even if
 * the replacement expires or a redirect leaves and later returns to the issuer.
 */
internal class ReceiptCookieOverlay {
    private data class Scope(val name: String, val domain: String, val path: String) {
        fun includes(requestPath: String) =
            requestPath == path || requestPath.startsWith(if (path.endsWith('/')) path else "$path/")
    }

    private class Issuer {
        val scopes = linkedMapOf<Scope, Cookie?>()
        var overBudget = false

        fun leave() {
            // Retain only the scopes that mask stale WebView cookies. Never restore a response value on re-entry.
            scopes.entries.forEach { it.setValue(null) }
        }

        fun discard() {
            scopes.clear()
            overBudget = true
        }

        fun remember(cookie: Cookie, now: Long) {
            val scope = Scope(cookie.name, cookie.domain, cookie.path)
            if (scope !in scopes && scopes.size >= MAX_SCOPES) {
                discard()
            } else {
                scopes[scope] = cookie.takeIf { it.expiresAt > now }
            }
        }

        fun header(url: HttpUrl, browser: String?): String? {
            if (overBudget) return null
            val matching = scopes.filterKeys { it.includes(url.encodedPath) }
            val now = System.currentTimeMillis()
            val live = matching.values.filterNotNull().filter { it.expiresAt > now && it.matches(url) }
                .sortedByDescending { it.path.length }
            return DocumentDownloadTransport.cookieHeader(browser, live, matching.keys.map { it.name }.toSet())
        }
    }

    // A transport visits at most MAX_REDIRECTS + 1 origins; each has a bounded set of scopes.
    private val issuers = mutableMapOf<String, Issuer>()
    private var current: String? = null

    @Synchronized fun save(url: HttpUrl, headers: List<String>) {
        val issuer = issuer(url)
        // Never parse past the per-response budget or silently ignore a later revocation.
        if (headers.size > MAX_SCOPES) issuer.discard()
        val now = System.currentTimeMillis()
        for (header in headers) {
            if (issuer.overBudget) break
            Cookie.parse(url, header)?.let { issuer.remember(it, now) }
        }
    }

    @Synchronized fun header(url: HttpUrl, browser: String?): String? = issuer(url).header(url, browser)

    private fun issuer(url: HttpUrl): Issuer {
        val next = "${url.scheme}://${url.host}:${url.port}"
        if (next != current) {
            current?.let { issuers[it]?.leave() }
            current = next
        }
        return issuers.getOrPut(next, ::Issuer)
    }

    private companion object { const val MAX_SCOPES = 64 }
}
