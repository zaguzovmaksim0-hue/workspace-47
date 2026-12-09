package dev.junta.firmamobile.network

import dev.junta.firmamobile.browser.AndroidWebCookieStore
import dev.junta.firmamobile.browser.SessionThirdPartyCookies
import dev.junta.firmamobile.browser.WebCookieStore
import dev.junta.firmamobile.profile.SiteProfile
import java.net.URI

class ProfileCookieBridge(
    profile: SiteProfile,
    private val cookieStore: WebCookieStore = AndroidWebCookieStore(),
) {
    private val endpoints = SafeNetworkUrlPolicy(profile.endpoints.values.mapTo(linkedSetOf()) { it.url })

    private fun registeredUri(url: ValidatedNetworkUrl): URI? =
        (endpoints.validateRequest(url.uri) as? NetworkUrlValidation.Allowed)?.url?.uri

    fun cookieHeaderFor(url: ValidatedNetworkUrl): String? {
        val canonical = registeredUri(url)?.toASCIIString() ?: return null
        return try {
            SessionThirdPartyCookies.nativeCookieAccess {
                cookieStore.getCookie(canonical)?.takeIf(ProfileResponseCookies::isRequestHeader)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun applySetCookie(url: ValidatedNetworkUrl, value: String): Boolean {
        val endpoint = registeredUri(url) ?: return false
        return ProfileResponseCookies.forEndpoint(endpoint, value)?.let { scoped ->
            try {
                SessionThirdPartyCookies.nativeCookieAccess {
                    cookieStore.setCookie(endpoint.toASCIIString(), scoped)
                    cookieStore.flush()
                    true
                } == true
            } catch (_: Exception) {
                false
            }
        } ?: false
    }
}

/** Native writes must remain host-only and cannot target a path unrelated to their registered endpoint. */
internal object ProfileResponseCookies {
    fun isRequestHeader(header: String): Boolean =
        isHeaderText(header, MAX_COOKIE_HEADER_CHARS)

    fun forEndpoint(endpoint: URI, header: String): String? {
        if (!isHeaderText(header, MAX_SET_COOKIE_CHARS)) return null
        val parts = header.split(';').map(String::trim)
        val pair = parts.first()
        val validPair = COOKIE_NAME.matches(pair.substringBefore('=', ""))
        val attributes = parts.drop(1)
        val domains = attributes.named("Domain")
        val paths = attributes.named("Path")
        val inScope = validPair && validDomain(domains, endpoint.host, pair) && validPath(paths, endpoint.rawPath)
        return if (inScope && domains.isNotEmpty()) {
            (listOf(pair) + attributes.filterNot { it in domains }).joinToString("; ")
        } else {
            header.takeIf { inScope }
        }
    }

    private fun List<String>.named(key: String) = filter { it.substringBefore('=').trim().equals(key, true) }

    private fun validDomain(domains: List<String>, host: String?, pair: String): Boolean = when {
        domains.isEmpty() -> true
        domains.size != 1 || pair.startsWith("__Host-", ignoreCase = true) -> false
        else -> domains.single().substringAfter('=', "").trim().removePrefix(".").equals(host, true)
    }

    // RFC 6265 path-match includes a slash boundary: /sede covers /sede/firma but not /sede2.
    private fun validPath(paths: List<String>, requestPath: String): Boolean {
        if (paths.isEmpty()) return true
        return paths.singleOrNull()?.substringAfter('=', "")?.trim()?.let { path ->
            val directory = if (path.endsWith('/')) path else "$path/"
            path.startsWith('/') && (requestPath == path || requestPath.startsWith(directory))
        } ?: false
    }

    private fun isHeaderText(value: String, limit: Int): Boolean =
        value.isNotEmpty() && value.length <= limit &&
            value.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }

    private val COOKIE_NAME = Regex("""[A-Za-z0-9!#\$%&'*+.^_`|~-]+""")
    private const val MAX_SET_COOKIE_CHARS = 8_192
    private const val MAX_COOKIE_HEADER_CHARS = 32_768
}
