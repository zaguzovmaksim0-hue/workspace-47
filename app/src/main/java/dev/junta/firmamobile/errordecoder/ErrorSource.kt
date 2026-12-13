package dev.junta.firmamobile.errordecoder

/** Set by the trusted integration, never inferred from the untrusted error message. */
internal enum class ErrorSource(val decoder: PortalDecoder) {
    AF_LEGACY(legacyDecoder),
    AF_STORAGE(storageDecoder),
    AF_RETRIEVE(retrievalDecoder),
    AF_TRIPHASE(triPhaseDecoder),
    AF_DESKTOP(desktopDecoder),
    AF_ANDROID(androidDecoder),
    CLAVE_AEAT(claveDecoder),
    SAML_STATUS(samlDecoder),
    FNMT_DOWNLOAD(fnmtDecoder),
    WEBVIEW(webViewDecoder),
    SITE_TLS(siteTlsDecoder),
}

private const val MAX_ERROR_LENGTH = 1_024

/** Accept one short wire response or extracted code, not a log, URL, assertion or page of text. */
internal fun decodePortalError(source: ErrorSource, raw: String?): Issue = source.decoder.decode(raw)

/** Protocol files expose only checked decoders. The underlying lookups remain private to those files. */
internal class PortalDecoder(private val lookup: (String) -> Issue?) {
    fun decode(raw: String?): Issue {
        if (raw == null || raw.length > MAX_ERROR_LENGTH) return Issue.UNKNOWN
        // Only ASCII spaces may surround the one optional line ending. Never trim away a second line.
        val line = raw.trimEnd(' ')
        val newline = if (line.endsWith("\r\n")) "\r\n" else "\n"
        val text = line.removeSuffix(newline).trim(' ')
        return text.takeUnless { it.isEmpty() || it.any(::invalidCharacter) }
            ?.let(lookup) ?: Issue.UNKNOWN
    }
}

private fun invalidCharacter(char: Char): Boolean = char.isISOControl() ||
    char.category == CharCategory.FORMAT || char == '\u2028' || char == '\u2029'
