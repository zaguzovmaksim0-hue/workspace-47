package dev.junta.firmamobile.browser.download

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** RFC 6266 parameters and RFC 8187 ext-value. Invalid extended values may use a legacy filename. */
internal object ContentDispositionFileName {
    private const val TOKEN = "[!#$%&'*+.^_`|~0-9A-Za-z-]+"
    private const val MAX_HEADER_LENGTH = 16_384
    private const val VALUE_GROUP = 3
    private const val PERCENT_TRIPLET_LENGTH = 3
    private const val HEX_RADIX = 16
    private val disposition = Regex("[ \\t]*$TOKEN[ \\t]*")
    private val parameter = Regex(
        """;[ \t]*($TOKEN)[ \t]*=[ \t]*("(?:[^"\\\p{Cntrl}]|\t|\\(?:[^\p{Cntrl}]|\t))*+"|$TOKEN)[ \t]*""",
    )
    private val escaped = Regex("""\\(.)""")
    private val extended = Regex("""(?i)(UTF-8|ISO-8859-1)'([a-z0-9-]*)'((?:[a-z0-9!#$&+.^_`|~-]|%[0-9a-f]{2})*+)""")

    fun parse(header: String?): String? =
        header?.takeIf(::validHeader)?.let { value ->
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
        while (offset < header.length) {
            val match = parameter.matchAt(header, offset)
            if (match == null || params.put(match.groupValues[1].lowercase(), match.groupValues[2]) != null) return null
            offset = match.range.last + 1
        }
        return params
    }

    private fun decodeLegacy(value: String): String =
        if (value.startsWith('"')) {
            // HTAB is legal in HTTP quoted-string, but not a display filename character.
            escaped.replace(value.substring(1, value.lastIndex)) { it.groupValues[1] }.replace('\t', ' ')
        } else value

    private fun decodeExtended(value: String): String? {
        val match = extended.matchEntire(value) ?: return null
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
