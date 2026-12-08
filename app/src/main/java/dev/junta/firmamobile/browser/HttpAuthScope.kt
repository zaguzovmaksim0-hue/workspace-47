package dev.junta.firmamobile.browser

import java.util.Locale

/** WebView supplies a bare challenge host, not a request URL or port. Bind the
 * prompt to the visible default HTTPS origin; a subrequest port is not observable. */
internal data class HttpAuthScope(val server: String, val pageOrigin: String, val realm: String, val port: Int) {
    companion object {
        private const val HTTPS_PORT = 443
        private const val MAX_HOST_LENGTH = 253
        private const val MAX_REALM_LENGTH = 256

        fun from(pageUrl: String, host: String, realm: String): HttpAuthScope? {
            val page = PublicBrowserAddress.parseNavigation(pageUrl)?.takeIf { it.port == -1 || it.port == HTTPS_PORT }
                ?: return null
            if (host.length !in 1..MAX_HOST_LENGTH || host.any { !validHostCharacter(it) }) return null
            val challenge = PublicBrowserAddress.parseNavigation("https://$host") ?: return null
            if (!challenge.host.equals(page.host, ignoreCase = true)) return null
            if (realm.length > MAX_REALM_LENGTH || realm.any(::unsafeRealmCharacter)) return null
            val server = challenge.host.lowercase(Locale.ROOT)
            return HttpAuthScope(server, "https://$server", realm, HTTPS_PORT)
        }

        private fun validHostCharacter(char: Char) = char.isLetterOrDigit() || char == '.' || char == '-' ||
            Character.getType(char) == Character.NON_SPACING_MARK.toInt()

        private fun unsafeRealmCharacter(char: Char): Boolean = when (char) {
            '\u061c', '\u200e', '\u200f', '\u2028', '\u2029', in '\u202a'..'\u202e', in '\u2066'..'\u2069' -> true
            else -> Character.isISOControl(char)
        }
    }
}
