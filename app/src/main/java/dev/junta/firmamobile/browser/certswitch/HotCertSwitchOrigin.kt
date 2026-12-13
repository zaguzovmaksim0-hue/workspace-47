package dev.junta.firmamobile.browser.certswitch

import java.net.URI
import java.util.Locale

/**
 * Parses and sanitizes HTTPS URLs for hot certificate switching.
 *
 * Strips query parameters and fragments from normalized cleaning URIs and formats state/event
 * strings strictly as origin-only (`scheme://host[:port]`).
 */
internal object HotCertSwitchOrigin {
    private const val HTTPS_SCHEME = "https"
    private const val NO_PORT = -1
    private const val DEFAULT_HTTPS_PORT = 443
    private const val MIN_PORT = 1
    private const val MAX_PORT = 65535

    internal fun parseValidHttpsUri(rawUrl: String?): URI? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
            ?: return null
        return runCatching { normalizeHttpsUri(URI(trimmed)) }.getOrNull()
    }

    internal fun formatOrigin(uri: URI): String {
        val normalizedHost = uri.host.lowercase(Locale.ROOT)
        val port = uri.port
        return if (port == NO_PORT || port == DEFAULT_HTTPS_PORT) {
            "$HTTPS_SCHEME://$normalizedHost"
        } else {
            "$HTTPS_SCHEME://$normalizedHost:$port"
        }
    }

    private fun normalizeHttpsUri(parsed: URI): URI? {
        val host = parsed.host?.takeIf(String::isNotBlank) ?: return null
        val port = parsed.port
        val validOrigin = isValidHttpsScheme(parsed) && isValidPort(port)
        val expectedAuthority = if (port == NO_PORT) host else "$host:$port"
        val rawPath = parsed.rawPath?.takeIf(String::isNotEmpty) ?: "/"
        val validStructure = validOrigin && parsed.rawAuthority == expectedAuthority && rawPath.startsWith('/')
        return if (validStructure) {
            val normalizedHost = host.lowercase(Locale.ROOT)
            val authority = if (port == NO_PORT) normalizedHost else "$normalizedHost:$port"
            URI("$HTTPS_SCHEME://$authority$rawPath")
        } else {
            null
        }
    }

    private fun isValidHttpsScheme(parsed: URI): Boolean {
        val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        return !parsed.isOpaque && parsed.userInfo == null && scheme == HTTPS_SCHEME
    }

    private fun isValidPort(port: Int): Boolean = port == NO_PORT || port in MIN_PORT..MAX_PORT
}
