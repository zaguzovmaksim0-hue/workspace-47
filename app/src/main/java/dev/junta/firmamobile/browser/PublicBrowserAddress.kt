package dev.junta.firmamobile.browser

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.text.Normalizer
import java.util.Locale

object PublicBrowserAddress {
    internal const val MAX_USER_INPUT_LENGTH = 8192
    private const val MAX_HOST_LENGTH = 253
    private const val MAX_PORT = 65535
    private const val HTTPS_PORT = 443
    private const val HTTP_PORT = 80
    private const val HTTP_PREFIX = "http://"
    private const val HTTPS_PREFIX = "https://"
    private const val PASTE_MARGINS = "\uFEFF\u200B"
    private val dnsLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
    private val numericTld = Regex("(?:[0-9]+|0x[0-9a-f]*)")

    // Existing download/auth callers use host-only credential scopes.
    fun parse(raw: String): URI? = parseCanonical(raw)?.takeIf { it.port == -1 || it.port == HTTPS_PORT }

    internal fun parseUserInput(raw: String): URI? = UserInput.inspect(raw).address

    /** Length feedback and the decision to open must come from the same draft. */
    internal class UserInput private constructor(val address: URI?, val tooLong: Boolean = false) {
        init {
            require(address == null || !tooLong)
        }

        companion object {
            fun inspect(raw: String): UserInput {
                if (raw.length > MAX_USER_INPUT_LENGTH) return UserInput(null, tooLong = true)
                val candidate = userCandidate(raw)
                val address = candidate?.let(::parseNavigation)
                // The implicit scheme and percent-encoded Unicode count toward the same request limit.
                val overBudget = (candidate?.length ?: 0) > MAX_USER_INPUT_LENGTH ||
                    (address?.toASCIIString()?.length ?: 0) > MAX_USER_INPUT_LENGTH
                return if (overBudget) UserInput(null, tooLong = true) else UserInput(address)
            }

            /** Only an explicit user draft gets margin trimming and an implicit HTTPS scheme. */
            private fun userCandidate(raw: String): String? {
                val draft = raw.trim {
                    Character.getType(it) == Character.SPACE_SEPARATOR.toInt() || it in PASTE_MARGINS
                }
                val value = if (draft.startsWith(HTTPS_PREFIX, ignoreCase = true)) {
                    draft.substring(HTTPS_PREFIX.length)
                } else draft
                val split = value.indexOfAny(charArrayOf(':', '/', '?', '#')).let { if (it < 0) value.length else it }
                val host = value.substring(0, split).removeSuffix(".")
                // Preserve ports and every byte after the authority; network/credential parsers stay strict.
                return InternationalizedAddress.encodeHost(host)?.let { ascii ->
                    HTTPS_PREFIX + ascii.lowercase(Locale.ROOT) + value.substring(split)
                }
            }
        }
    }

    internal fun parseNavigation(raw: String): URI? {
        if (!raw.startsWith(HTTPS_PREFIX, ignoreCase = true) || !hasAllowedText(raw)) return null
        val candidate = parseUri(raw)?.let { uri ->
            if (uri.host == null) InternationalizedAddress.normalize(raw, uri)?.let(::parseUri) else uri
        }
        return candidate?.takeIf {
            it.toString().length <= MAX_USER_INPUT_LENGTH && hasAllowedTransport(it) && hasAllowedAuthority(it)
        }
    }

    private fun parseCanonical(raw: String): URI? {
        if (!hasAllowedText(raw)) return null
        return parseUri(raw)?.takeIf { hasAllowedTransport(it) && hasAllowedAuthority(it) }
    }

    private fun hasAllowedText(raw: String): Boolean =
        raw.isNotEmpty() && raw.length <= MAX_USER_INPUT_LENGTH &&
            // A paste or interrupted IME edit may end halfway through a supplementary
            // character. Never hand an unmatched surrogate to URI.toASCIIString().
            raw.codePoints().noneMatch { point ->
                Character.isWhitespace(point) || Character.isSpaceChar(point) ||
                    Character.isISOControl(point) || point == '\\'.code ||
                    Character.getType(point) == Character.FORMAT.toInt() ||
                    Character.getType(point) == Character.SURROGATE.toInt()
            }

    private fun parseUri(raw: String): URI? = try {
        URI(raw)
    } catch (_: URISyntaxException) {
        null
    }

    private fun hasAllowedTransport(uri: URI): Boolean =
        !uri.isOpaque && uri.scheme.equals("https", ignoreCase = true) &&
            uri.rawUserInfo == null && (uri.port == -1 || uri.port in 1..MAX_PORT)

    private fun hasAllowedAuthority(uri: URI): Boolean {
        val host = uri.host ?: return false
        val authority = if (uri.port == -1) host else "$host:${uri.port}"
        return uri.rawAuthority == authority && hasPublicHost(host)
    }

    private fun hasPublicHost(host: String): Boolean {
        val lowerHost = host.lowercase(Locale.ROOT)
        return host.length <= MAX_HOST_LENGTH && host.contains('.') && !host.endsWith('.') &&
            !numericTld.matches(lowerHost.substringAfterLast('.')) && host.split('.').all { dnsLabel.matches(it) } &&
            localNames.none { lowerHost == it || lowerHost.endsWith(".$it") }
    }

    internal fun upgradeHttp(raw: String): URI? {
        if (!raw.startsWith(HTTP_PREFIX, ignoreCase = true)) return null
        return parseNavigation(HTTPS_PREFIX + raw.substring(HTTP_PREFIX.length))?.let { upgraded ->
            if (upgraded.port == HTTP_PORT) {
                // HTTP's explicit default port must not become an HTTPS service on port 80.
                val end = raw.indexOfAny(charArrayOf('/', '?', '#'), HTTP_PREFIX.length)
                parseNavigation(HTTPS_PREFIX + upgraded.host + if (end < 0) "" else raw.substring(end))
            } else upgraded
        }
    }

    private val localNames = setOf("local", "localhost", "home.arpa", "internal")
}

/** Convert the host only; never let IDNA compatibility folding silently select a different label. */
private object InternationalizedAddress {
    private const val LAST_ASCII = 127
    private const val SCHEME_DELIMITER = "://"

    fun normalize(raw: String, uri: URI): String? {
        val authority = uri.rawAuthority ?: return null
        val host = authority.substringBefore(':')
        return if (!isAscii(host) && '@' !in authority) {
            encodeHost(host)?.let {
                val start = raw.indexOf(SCHEME_DELIMITER) + SCHEME_DELIMITER.length
                raw.replaceRange(start, start + host.length, it)
            }
        } else null
    }

    fun encodeHost(host: String): String? {
        val encoded = host.split('.').map(::encodeLabel)
        return if (encoded.any { it == null }) null else encoded.filterNotNull().joinToString(".")
    }

    private fun encodeLabel(label: String): String? {
        val normalized = Normalizer.normalize(label, Normalizer.Form.NFC)
        val ascii = try {
            IDN.toASCII(normalized, IDN.USE_STD3_ASCII_RULES)
        } catch (_: IllegalArgumentException) {
            return null
        }
        // Already-encoded A-labels may coexist with a Unicode label in the same name.
        val roundTrips = isAscii(normalized) ||
            IDN.toUnicode(ascii).lowercase(Locale.ROOT) == normalized.lowercase(Locale.ROOT)
        return ascii.takeIf { it.isNotEmpty() && '.' !in it && roundTrips }
    }

    private fun isAscii(value: String): Boolean = value.all { it.code <= LAST_ASCII }
}
