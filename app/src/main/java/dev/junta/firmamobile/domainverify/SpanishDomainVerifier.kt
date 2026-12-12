package dev.junta.firmamobile.domainverify

import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.domainverify.SpanishDomainCheck.Listed
import dev.junta.firmamobile.domainverify.SpanishDomainCheck.Unverified

/** No raw address, user information, path, query, or fragment is retained. */
sealed interface SpanishDomainCheck {
    /** A directory match only. Not a trusted origin, certificate validation or permission to sign. */
    data class Listed(val host: String, val portal: SpanishPortal) : SpanishDomainCheck

    /** An unlisted or internationalized host is not necessarily fraudulent. */
    enum class Unverified : SpanishDomainCheck {
        HTTP_DOWNGRADE,
        NOT_HTTPS,
        AMBIGUOUS_ADDRESS,
        NON_STANDARD_PORT,
        INTERNATIONALIZED_HOST,
        UNLISTED_GOB_ES,
        UNKNOWN_HOST,
    }
}

/**
 * Synchronous offline inspection of a single absolute navigation URL. Check every hop independently.
 * Do not pre-normalize, repair, auto-upgrade or apply to a draft before inspecting the actual destination.
 * Does not validate the page, DNS, redirects, TLS, path permissions or profile. Never authorizes actions.
 */
object SpanishDomainVerifier {
    private const val HTTPS = "https://"
    private const val HTTPS_PORT = 443
    private const val ASCII_MAX = 127

    fun inspect(address: String): SpanishDomainCheck = when {
        address.length > PublicBrowserAddress.MAX_USER_INPUT_LENGTH -> Unverified.AMBIGUOUS_ADDRESS
        address.startsWith("http://", ignoreCase = true) -> Unverified.HTTP_DOWNGRADE
        !address.startsWith(HTTPS, ignoreCase = true) -> Unverified.NOT_HTTPS
        else -> inspectHttps(address)
    }

    private fun inspectHttps(address: String): SpanishDomainCheck {
        val end = address.indexOfAny(charArrayOf('/', '?', '#'), startIndex = HTTPS.length)
        val authority = address.substring(HTTPS.length, if (end < 0) address.length else end)
        // Check before IDNA conversion: lossy compatibility mappings must never select a directory entry.
        val warning = authorityWarning(authority)
        if (warning != null) return warning
        val uri = PublicBrowserAddress.parseNavigation(address)
        return when {
            uri == null || uri.rawAuthority != authority -> Unverified.AMBIGUOUS_ADDRESS
            uri.port != -1 && uri.port != HTTPS_PORT -> Unverified.NON_STANDARD_PORT
            else -> lookup(uri.host.lowercase())
        }
    }

    private fun authorityWarning(authority: String): Unverified? = when {
        authority.isEmpty() || '@' in authority || '%' in authority || '\\' in authority ->
            Unverified.AMBIGUOUS_ADDRESS
        authority.any { it.code > ASCII_MAX } || authority.split('.').any { it.startsWith("xn--", true) } ->
            Unverified.INTERNATIONALIZED_HOST
        else -> null
    }

    private fun lookup(host: String): SpanishDomainCheck {
        val portal = SpanishPortal.find(host)
        return when {
            portal != null -> Listed(host, portal)
            // Red.es restricts registrations in .gob.es, not every resource served by a registered party.
            host.endsWith(".gob.es") -> Unverified.UNLISTED_GOB_ES
            else -> Unverified.UNKNOWN_HOST
        }
    }
}
