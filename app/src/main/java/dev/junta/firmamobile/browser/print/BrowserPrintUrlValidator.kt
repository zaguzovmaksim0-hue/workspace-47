package dev.junta.firmamobile.browser.print

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

private const val MAX_URL_LENGTH = 8192
private const val MAX_HOST_LENGTH = 253
private const val MAX_PORT = 65535

private val dnsLabelRegex = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val numericTldRegex = Regex("(?:[0-9]+|0x[0-9a-f]*)")
private val localHostSuffixes = setOf("local", "localhost", "home.arpa", "internal")
private val errorUrlPrefixes = listOf(
    "chrome-error://",
    "about:neterror",
    "about:certerror",
    "data:text/html",
)
private val ignoredCharTypes = setOf(
    Character.FORMAT.toInt(),
    Character.SURROGATE.toInt(),
    Character.LINE_SEPARATOR.toInt(),
    Character.PARAGRAPH_SEPARATOR.toInt(),
)

internal fun preCheckPageRejection(
    snapshot: PrintPageSnapshot,
    candidate: String,
    externalPrintServiceConsentGranted: Boolean,
): PrintRejectionReason? {
    val lower = candidate.lowercase(Locale.ROOT)
    return when {
        !externalPrintServiceConsentGranted -> PrintRejectionReason.EXTERNAL_PRINT_CONSENT_REQUIRED
        !snapshot.isMainFrameCommitted || snapshot.navigationGeneration < 0L ->
            PrintRejectionReason.UNCOMMITTED_NAVIGATION
        snapshot.hasTlsError -> PrintRejectionReason.TLS_ERROR
        snapshot.hasBrowserError -> PrintRejectionReason.ERROR_PAGE
        candidate.isEmpty() -> PrintRejectionReason.EMPTY_URL
        candidate.length > MAX_URL_LENGTH || hasForbiddenUrlCharacters(candidate) ->
            PrintRejectionReason.INVALID_URL
        isErrorPageUrl(lower) -> PrintRejectionReason.ERROR_PAGE
        !lower.startsWith("https://") -> if (lower.indexOf(':') > 0) {
            PrintRejectionReason.NON_HTTPS_SCHEME
        } else {
            PrintRejectionReason.INVALID_URL
        }
        else -> null
    }
}

internal fun evaluateParsedHttpsUri(uri: URI?, navigationGeneration: Long): PrintEligibility {
    val host = uri?.host?.lowercase(Locale.ROOT)
    val expectedAuthority = if (uri != null && host != null) {
        if (uri.port == -1) host else "$host:${uri.port}"
    } else {
        null
    }
    val hasValidBase = uri != null && host != null && !uri.isOpaque
    val hasValidAuth = uri?.scheme.equals("https", ignoreCase = true) &&
        uri?.rawUserInfo == null &&
        uri?.rawAuthority.equals(expectedAuthority, ignoreCase = true)
    val hasValidPort = uri != null && (uri.port == -1 || uri.port in 1..MAX_PORT)

    return when {
        !hasValidBase || !hasValidAuth || !hasValidPort ->
            PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
        !hasAllowedPublicHostSyntax(host!!) ->
            PrintEligibility.Rejected(PrintRejectionReason.DISALLOWED_HOST_SYNTAX)
        else -> PrintEligibility.Allowed(
            normalizedUrl = uri!!,
            host = host,
            navigationGeneration = navigationGeneration,
        )
    }
}

internal fun parseHttpsUri(raw: String): URI? {
    val parsed = try {
        URI(raw)
    } catch (_: URISyntaxException) {
        null
    }
    return when {
        parsed == null -> null
        parsed.host != null -> parsed
        else -> {
            val rawHost = parsed.rawAuthority?.takeUnless { '@' in it }?.substringBefore(':')
            val asciiHost = rawHost?.let(::encodeIdnHost)
            asciiHost?.let { host ->
                val schemePrefix = "https://"
                val replaced = raw.replaceRange(
                    schemePrefix.length,
                    schemePrefix.length + rawHost.length,
                    host,
                )
                try {
                    URI(replaced)
                } catch (_: URISyntaxException) {
                    null
                }
            }
        }
    }
}

private fun isErrorPageUrl(lowerUrl: String): Boolean =
    errorUrlPrefixes.any(lowerUrl::startsWith)

private fun hasForbiddenUrlCharacters(raw: String): Boolean = raw.any { ch ->
    val isControlOrSpace = ch.isWhitespace() || Character.isISOControl(ch)
    isControlOrSpace || ch == '\\' || Character.getType(ch) in ignoredCharTypes
}

private fun encodeIdnHost(host: String): String? =
    if (host.isEmpty() || host.length > MAX_HOST_LENGTH) {
        null
    } else {
        try {
            IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

/**
 * Syntactic DNS-style hostname check only: rejects IP literals, single-label hosts,
 * and reserved local suffixes. Does NOT resolve DNS or prove TLS trust or public routing.
 */
private fun hasAllowedPublicHostSyntax(host: String): Boolean {
    val hasValidBounds = host.length <= MAX_HOST_LENGTH && '.' in host && !host.endsWith('.')
    val hasValidLabels = !numericTldRegex.matches(host.substringAfterLast('.')) &&
        host.split('.').all { dnsLabelRegex.matches(it) }
    val isNonLocal = localHostSuffixes.none { host == it || host.endsWith(".$it") }
    return hasValidBounds && hasValidLabels && isNonLocal
}
