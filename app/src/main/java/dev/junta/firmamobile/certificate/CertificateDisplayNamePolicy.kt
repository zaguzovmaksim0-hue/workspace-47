package dev.junta.firmamobile.certificate

internal object CertificateDisplayNamePolicy {
    const val DEFAULT_DISPLAY_NAME = STORED_DEFAULT_CERTIFICATE_NAME

    // Also used to validate old on-disk filenames. Do not silently invalidate existing catalogues.
    fun sanitize(displayName: String?): String {
        val sanitized = displayName
            ?.asSequence()
            ?.filter { character ->
                character >= ' ' &&
                    character != '\u007f' &&
                    !isUnicodeBidiControl(character)
            }
            ?.take(MAX_DISPLAY_NAME_LENGTH)
            ?.joinToString("")
            ?.trim()
        return sanitized.orEmpty().ifBlank { DEFAULT_DISPLAY_NAME }
    }

    /** Render even legacy names and untrusted subject/issuer CNs as a single bounded line. A display
     * boundary must not split a Unicode code point; normal Spanish spelling and accents are preserved. */
    fun presentation(displayName: String): CertificateDisplayName {
        val safe = visibleLabel(displayName)
        return if (safe == DEFAULT_DISPLAY_NAME) CertificateDisplayName.Default else CertificateDisplayName.Named(safe)
    }

    internal fun visibleLabel(name: String): String {
        val out = StringBuilder(minOf(name.length, MAX_DISPLAY_NAME_LENGTH))
        var offset = 0
        while (offset < name.length && out.length < MAX_DISPLAY_NAME_LENGTH) {
            val code = name.codePointAt(offset)
            val width = Character.charCount(code)
            offset += width
            if (!isHiddenCodePoint(code)) {
                if (out.length + width > MAX_DISPLAY_NAME_LENGTH) break
                out.appendCodePoint(code)
            }
        }
        return out.toString().ifBlank { DEFAULT_DISPLAY_NAME }
    }

    private fun isHiddenCodePoint(code: Int): Boolean = when (Character.getType(code)) {
        Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
        Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> true
        else -> false
    }

    private fun isUnicodeBidiControl(character: Char): Boolean =
        character == '\u061c' ||
            character in '\u200e'..'\u200f' ||
            character in '\u202a'..'\u202e' ||
            character in '\u2066'..'\u2069'

    private const val MAX_DISPLAY_NAME_LENGTH = 256
}
