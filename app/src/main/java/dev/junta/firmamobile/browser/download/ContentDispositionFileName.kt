package dev.junta.firmamobile.browser.download

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** RFC 6266 parameters and RFC 8187 ext-value. Invalid extended values may use a legacy filename. */
internal object ContentDispositionFileName {
    private const val TOKEN_CHARS = "-!#$%&'*+.^_`|~0-9A-Za-z"
    private const val TOKEN = "[$TOKEN_CHARS]++"
    private const val OWS = """[ \t]*+"""
    private const val END_OF_PARAMETER = """(?=;|\z)"""
    private const val MAX_HEADER_LENGTH = 16_384
    private const val VALUE_GROUP = 3
    private const val PERCENT_TRIPLET_LENGTH = 3
    private const val HEX_RADIX = 16
    private val disposition = Regex("$OWS$TOKEN$OWS")
    private val parameter = Regex(
        """;$OWS($TOKEN)$OWS=$OWS("(?:[^"\\\p{Cntrl}]|\t|\\(?:[^\p{Cntrl}]|\t))*+"|$TOKEN)$OWS$END_OF_PARAMETER""",
    )
    // A few portals send an unquoted display name. Do not relax other parameter values
    // or treat delimiters, tabs inside a word, or an incomplete match as part of a name.
    private val bareFilename = Regex(
        """;$OWS((?i:filename))$OWS=$OWS([$TOKEN_CHARS\p{L}\p{M}\p{Nd}· ]++)$OWS$END_OF_PARAMETER""",
    )
    private val escaped = Regex("""\\(.)""")
    private val extended = Regex("""(?i)(UTF-8|ISO-8859-1)'([a-z0-9-]*)'((?:[a-z0-9!#$&+.^_`|~-]|%[0-9a-f]{2})*+)""")

    fun parse(header: String?): String? =
        header?.takeIf(::validHeader)?.trimEnd(' ', '\t')?.removeSuffix(";")?.let { value ->
            disposition.matchAt(value, 0)?.let { parameters(value, it.range.last + 1) }
        }?.let { params ->
            params["filename*"]?.let(::decodeExtended)?.takeIf(String::isNotBlank)
                ?: params["filename"]?.let(::decodeLegacy)?.takeIf(String::isNotBlank)
        }

    private fun validHeader(header: String): Boolean =
        header.isNotBlank() && header.length <= MAX_HEADER_LENGTH && header.none(::invalidHeaderCharacter)

    private fun invalidHeaderCharacter(char: Char): Boolean = char.isISOControl() && char != '\t'

    private fun parameters(header: String, start: Int): Map<String, String>? {
        var offset = start
        val params = mutableMapOf<String, String>()
        var valid = true
        while (offset < header.length && valid) {
            val match = parameter.matchAt(header, offset) ?: bareFilename.matchAt(header, offset)
            if (match == null) {
                valid = false
            } else {
                val key = match.groupValues[1].lowercase(Locale.ROOT)
                if (params.put(key, match.groupValues[2]) != null) {
                    valid = false
                } else {
                    offset = match.range.last + 1
                }
            }
        }
        return if (valid) params else null
    }

    private fun decodeLegacy(value: String): String =
        if (value.startsWith('"')) {
            // HTAB is legal in HTTP quoted-string, but not a display filename character.
            escaped.replace(value.substring(1, value.lastIndex)) { it.groupValues[1] }.replace('\t', ' ')
        } else value.trimEnd(' ')

    private fun decodeExtended(value: String): String? {
        // Accept a portal's quoted, percent-encoded ext-value, not an arbitrary quoted
        // filename. Malformed encodings still fall back to the plain filename, if any.
        val extValue = if (value.startsWith('"') && '%' in value) value.removeSurrounding("\"") else value
        val match = extended.matchEntire(extValue) ?: return null
        val charset = if (match.groupValues[1].equals("UTF-8", ignoreCase = true)) {
            Charsets.UTF_8
        } else Charsets.ISO_8859_1
        return runCatching {
            charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(percentBytes(match.groupValues[VALUE_GROUP]))).toString()
        }.getOrNull()
    }

    // Only validated ASCII attr-chars and percent triplets reach this function; '+' is literal.
    private fun percentBytes(value: String): ByteArray {
        val bytes = ByteArray(value.length)
        var source = 0
        var target = 0
        while (source < value.length) {
            if (value[source] == '%') {
                bytes[target++] = value.substring(source + 1, source + PERCENT_TRIPLET_LENGTH).toInt(HEX_RADIX).toByte()
                source += PERCENT_TRIPLET_LENGTH
            } else {
                bytes[target++] = value[source++].code.toByte()
            }
        }
        return bytes.copyOf(target)
    }
}
