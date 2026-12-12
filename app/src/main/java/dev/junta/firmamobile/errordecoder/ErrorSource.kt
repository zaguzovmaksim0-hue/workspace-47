package dev.junta.firmamobile.errordecoder

/** Set by the trusted integration, never inferred from the untrusted error message. */
internal enum class ErrorSource {
    AF_LEGACY, AF_STORAGE, AF_RETRIEVE, AF_TRIPHASE, AF_DESKTOP, AF_ANDROID,
    CLAVE_AEAT, SAML_STATUS, FNMT_DOWNLOAD, WEBVIEW, SITE_TLS,
}

private const val MAX_ERROR_LENGTH = 1_024

/** Accept one short wire response or extracted code, not a log, URL, assertion or page of text. */
internal fun decodePortalError(source: ErrorSource, raw: String?): Issue {
    if (raw == null || raw.length > MAX_ERROR_LENGTH) return Issue.UNKNOWN
    val newline = if (raw.endsWith("\r\n")) "\r\n" else "\n"
    val text = raw.removeSuffix(newline).trim(' ')
    return text.takeUnless { it.isEmpty() || it.any(::invalidCharacter) }
        ?.let { source.lookup(it) } ?: Issue.UNKNOWN
}

private fun ErrorSource.lookup(text: String): Issue? = when (this) {
    ErrorSource.AF_LEGACY -> legacyIssue(text)
    ErrorSource.AF_STORAGE -> relayIssue(text, storage = true)
    ErrorSource.AF_RETRIEVE -> relayIssue(text, storage = false)
    ErrorSource.AF_TRIPHASE -> triPhaseIssue(text)
    ErrorSource.AF_DESKTOP -> desktopIssue(text)
    ErrorSource.AF_ANDROID -> androidIssue(text)
    ErrorSource.CLAVE_AEAT -> claveIssue(text)
    ErrorSource.SAML_STATUS -> samlIssue(text)
    ErrorSource.FNMT_DOWNLOAD -> fnmtIssue(text)
    ErrorSource.WEBVIEW -> webViewIssue(text)
    ErrorSource.SITE_TLS -> siteTlsIssue(text)
}

private fun invalidCharacter(char: Char): Boolean = char.isISOControl() ||
    char.category == CharCategory.FORMAT || char == '\u2028' || char == '\u2029'
