package dev.junta.firmamobile.browser

import java.util.Locale

/** WebView supplies a bare challenge host, not a request URL or port. Bind the
 * prompt to the visible default HTTPS origin; challenge scheme and port are unverified. */
internal data class HttpAuthScope(val server: String, val pageOrigin: String, val realm: String, val port: Int) {
    // Legacy port field describes the visible page only, not the challenge transport.
    val challengeTransportVerified: Boolean get() = false

    companion object {
        private const val HTTPS_PORT = 443
        private const val MAX_HOST_LENGTH = 253
        private const val MAX_REALM_LENGTH = 256

        fun from(pageUrl: String?, host: String, realm: String): HttpAuthScope? {
            val page = pageUrl?.let(PublicBrowserAddress::parseNavigation)
                ?.takeIf { it.port == -1 || it.port == HTTPS_PORT } ?: return null
            val challenge = canonicalChallengeHost(host)
            val validRealm = realm.length <= MAX_REALM_LENGTH && realm.none(::unsafeRealmCharacter)
            return if (challenge != null && challenge.equals(page.host, ignoreCase = true) && validRealm) {
                val server = challenge.lowercase(Locale.ROOT)
                HttpAuthScope(server, "https://$server", realm, HTTPS_PORT)
            } else null
        }

        private fun canonicalChallengeHost(host: String): String? =
            host.takeIf { it.length in 1..MAX_HOST_LENGTH && it.all(::validHostCharacter) }
                ?.let { PublicBrowserAddress.parseNavigation("https://$it")?.host }

        private fun validHostCharacter(char: Char) = char.isLetterOrDigit() || char == '.' || char == '-' ||
            Character.getType(char) == Character.NON_SPACING_MARK.toInt()

        private fun unsafeRealmCharacter(char: Char): Boolean = when (char) {
            '\u061c', '\u200e', '\u200f', '\u2028', '\u2029', in '\u202a'..'\u202e', in '\u2066'..'\u2069' -> true
            else -> Character.isISOControl(char)
        }
    }
}
