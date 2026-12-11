package dev.junta.firmamobile.browser.print

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class PrintRejectionReason {
    EMPTY_URL,
    ERROR_PAGE,
    NON_HTTPS_SCHEME,
    INVALID_URL,
    UNTRUSTED_HOST,
}

sealed interface PrintEligibility {
    data class Allowed(
        val normalizedUrl: URI,
        val host: String,
    ) : PrintEligibility

    data class Rejected(
        val reason: PrintRejectionReason,
    ) : PrintEligibility
}

enum class PrintOrientation {
    PORTRAIT,
    LANDSCAPE,
}

enum class PrintColorMode {
    COLOR,
    MONOCHROME,
}

data class BrowserPrintAttributesSpec(
    val mediaSizeId: String,
    val widthMils: Int,
    val heightMils: Int,
    val orientation: PrintOrientation,
    val colorMode: PrintColorMode,
    val horizontalDpi: Int,
    val verticalDpi: Int,
    val minMarginsMils: Int,
)

private const val MAX_URL_LENGTH = 8192
private const val MAX_RAW_TITLE_LENGTH = 4096
private const val MAX_HOST_LENGTH = 253
private const val MAX_PORT = 65535
private const val ASCII_UPPER_BOUND = 128
private const val A4_WIDTH_MILS = 8270
private const val A4_HEIGHT_MILS = 11690
private const val DEFAULT_DPI = 300
private const val ISO_A4_MEDIA_SIZE_ID = "ISO_A4"

private val dnsLabelRegex = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val numericTldRegex = Regex("(?:[0-9]+|0x[0-9a-f]*)")
private val reservedDeviceRegex = Regex(
    "CON|PRN|AUX|NUL|CONIN[$]|CONOUT[$]|CLOCK[$]|COM[1-9]|LPT[1-9]",
    RegexOption.IGNORE_CASE,
)
private val localHostSuffixes = setOf("local", "localhost", "home.arpa", "internal")
private val ignoredCharTypes = setOf(
    Character.FORMAT.toInt(),
    Character.SURROGATE.toInt(),
    Character.LINE_SEPARATOR.toInt(),
    Character.PARAGRAPH_SEPARATOR.toInt(),
)
private val combiningMarkTypes = setOf(
    Character.NON_SPACING_MARK.toInt(),
    Character.COMBINING_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt(),
)

/**
 * Pure Kotlin policy for browser receipt PDF export:
 * - Restricts printing to valid `https://` pages (rejecting blank, local, HTTP, and error pages).
 * - Builds bounded, ASCII-safe PDF job names `<date>_<host>_<title>.pdf`.
 * - Provides sensible ISO A4 print attributes for Spanish e-government receipts.
 */
object BrowserPrintPolicy {
    const val MAX_JOB_NAME_LENGTH = 120
    const val MAX_HOST_SEGMENT_LENGTH = 48
    const val MAX_TITLE_SEGMENT_LENGTH = 56
    const val FALLBACK_HOST = "pagina"
    const val FALLBACK_TITLE = "justificante"
    const val PDF_EXTENSION = ".pdf"

    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun evaluateUrl(rawUrl: String?, hasBrowserError: Boolean = false): PrintEligibility {
        val candidate = rawUrl?.trim().orEmpty()
        val preCheckRejection = preCheckUrlRejection(candidate, hasBrowserError)
        return if (preCheckRejection != null) {
            PrintEligibility.Rejected(preCheckRejection)
        } else {
            evaluateParsedHttpsUri(parseHttpsUri(candidate))
        }
    }

    fun isPrintableUrl(rawUrl: String?, hasBrowserError: Boolean = false): Boolean =
        evaluateUrl(rawUrl, hasBrowserError) is PrintEligibility.Allowed

    fun buildJobName(
        url: String?,
        pageTitle: String?,
        date: LocalDate = LocalDate.now(),
    ): String {
        val dateSegment = dateFormatter.format(date)
        val hostSegment = sanitizeHostSegment(extractHost(url))
        val titleSegment = sanitizeTitleSegment(pageTitle)

        val fixedPrefix = "${dateSegment}_${hostSegment}_"
        val availableTitleRoom = (MAX_JOB_NAME_LENGTH - fixedPrefix.length - PDF_EXTENSION.length)
            .coerceAtLeast(1)
        val boundedTitle = titleSegment
            .take(availableTitleRoom)
            .trimEnd('_', '-', '.')
            .ifEmpty { FALLBACK_TITLE.take(availableTitleRoom) }

        return "${fixedPrefix}${boundedTitle}${PDF_EXTENSION}"
    }

    fun defaultPrintAttributes(
        orientation: PrintOrientation = PrintOrientation.PORTRAIT,
        colorMode: PrintColorMode = PrintColorMode.COLOR,
    ): BrowserPrintAttributesSpec {
        val (widthMils, heightMils) = when (orientation) {
            PrintOrientation.PORTRAIT -> A4_WIDTH_MILS to A4_HEIGHT_MILS
            PrintOrientation.LANDSCAPE -> A4_HEIGHT_MILS to A4_WIDTH_MILS
        }
        return BrowserPrintAttributesSpec(
            mediaSizeId = ISO_A4_MEDIA_SIZE_ID,
            widthMils = widthMils,
            heightMils = heightMils,
            orientation = orientation,
            colorMode = colorMode,
            horizontalDpi = DEFAULT_DPI,
            verticalDpi = DEFAULT_DPI,
            minMarginsMils = 0,
        )
    }

    private fun extractHost(url: String?): String? =
        (evaluateUrl(url) as? PrintEligibility.Allowed)?.host

    private fun sanitizeHostSegment(host: String?): String {
        val cleaned = host
            ?.takeIf(String::isNotBlank)
            ?.lowercase(Locale.ROOT)
            ?.replace(Regex("[^a-z0-9.-]"), "_")
            ?.replace(Regex("\\.{2,}"), ".")
            ?.replace(Regex("_+"), "_")
            ?.trim('.', '-', '_')
            ?.take(MAX_HOST_SEGMENT_LENGTH)
            ?.trimEnd('.', '-', '_')
            .orEmpty()

        val isReserved = reservedDeviceRegex.matches(cleaned.substringBefore('.').trim())
        return if (cleaned.isEmpty() || isReserved) FALLBACK_HOST else cleaned
    }

    internal fun sanitizeTitleSegment(rawTitle: String?): String {
        val bounded = rawTitle.orEmpty().take(MAX_RAW_TITLE_LENGTH)
        val trimmed = if (bounded.isBlank()) {
            ""
        } else {
            val withoutControls = stripIgnoredCodePoints(bounded)
            toAsciiFilenameSegment(Normalizer.normalize(withoutControls, Normalizer.Form.NFD))
                .trim('_', '-', '.')
                .take(MAX_TITLE_SEGMENT_LENGTH)
                .trimEnd('_', '-', '.')
        }
        val isReserved = reservedDeviceRegex.matches(trimmed.substringBefore('.').trim())
        return if (trimmed.isEmpty() || isReserved) FALLBACK_TITLE else trimmed
    }
}

private fun preCheckUrlRejection(candidate: String, hasBrowserError: Boolean): PrintRejectionReason? {
    val lower = candidate.lowercase(Locale.ROOT)
    return when {
        hasBrowserError -> PrintRejectionReason.ERROR_PAGE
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

private fun evaluateParsedHttpsUri(uri: URI?): PrintEligibility {
    val host = uri?.host?.lowercase(Locale.ROOT)
    val expectedAuthority = if (uri != null && host != null) {
        if (uri.port == -1) host else "$host:${uri.port}"
    } else {
        null
    }
    val hasValidStructure = uri != null &&
        host != null &&
        !uri.isOpaque &&
        uri.scheme.equals("https", ignoreCase = true) &&
        uri.rawUserInfo == null &&
        (uri.port == -1 || uri.port in 1..MAX_PORT) &&
        uri.rawAuthority.equals(expectedAuthority, ignoreCase = true)

    return when {
        !hasValidStructure -> PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
        !isPublicHost(host!!) -> PrintEligibility.Rejected(PrintRejectionReason.UNTRUSTED_HOST)
        else -> PrintEligibility.Allowed(normalizedUrl = uri!!, host = host)
    }
}

private fun isErrorPageUrl(lowerUrl: String): Boolean =
    lowerUrl.startsWith("chrome-error://") ||
        lowerUrl.startsWith("about:neterror") ||
        lowerUrl.startsWith("about:certerror") ||
        lowerUrl.startsWith("data:text/html")

private fun hasForbiddenUrlCharacters(raw: String): Boolean = raw.any { ch ->
    ch.isWhitespace() ||
        Character.isISOControl(ch) ||
        ch == '\\' ||
        Character.getType(ch) in ignoredCharTypes
}

private fun parseHttpsUri(raw: String): URI? {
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

private fun isPublicHost(host: String): Boolean =
    host.length <= MAX_HOST_LENGTH &&
        '.' in host &&
        !host.endsWith('.') &&
        !numericTldRegex.matches(host.substringAfterLast('.')) &&
        host.split('.').all { dnsLabelRegex.matches(it) } &&
        localHostSuffixes.none { host == it || host.endsWith(".$it") }

private fun stripIgnoredCodePoints(text: String): String = buildString(text.length) {
    text.codePoints().forEach { cp ->
        if (!Character.isISOControl(cp) && Character.getType(cp) !in ignoredCharTypes) {
            appendCodePoint(cp)
        }
    }
}

private fun toAsciiFilenameSegment(decomposed: String): String = buildString(decomposed.length) {
    var lastWasSeparator = false
    decomposed.codePoints().forEach { cp ->
        if (Character.getType(cp) !in combiningMarkTypes) {
            val ch = if (cp < ASCII_UPPER_BOUND) cp.toChar() else '\u0000'
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9') {
                append(ch)
                lastWasSeparator = false
            } else if (isNotEmpty() && !lastWasSeparator) {
                append(if (ch == '-') '-' else '_')
                lastWasSeparator = true
            }
        }
    }
}
