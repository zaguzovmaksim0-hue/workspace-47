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

    private const val MAX_URL_LENGTH = 8192
    private const val MAX_RAW_TITLE_LENGTH = 4096
    private const val MAX_HOST_LENGTH = 253
    private const val MAX_PORT = 65535
    private const val A4_WIDTH_MILS = 8270
    private const val A4_HEIGHT_MILS = 11690
    private const val DEFAULT_DPI = 300
    private const val ISO_A4_MEDIA_SIZE_ID = "ISO_A4"

    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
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

    fun evaluateUrl(rawUrl: String?, hasBrowserError: Boolean = false): PrintEligibility {
        if (hasBrowserError) {
            return PrintEligibility.Rejected(PrintRejectionReason.ERROR_PAGE)
        }
        val candidate = rawUrl?.trim().orEmpty()
        if (candidate.isEmpty()) {
            return PrintEligibility.Rejected(PrintRejectionReason.EMPTY_URL)
        }
        if (candidate.length > MAX_URL_LENGTH || hasForbiddenUrlCharacters(candidate)) {
            return PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
        }

        val lower = candidate.lowercase(Locale.ROOT)
        if (isErrorPageUrl(lower)) {
            return PrintEligibility.Rejected(PrintRejectionReason.ERROR_PAGE)
        }
        if (!lower.startsWith("https://")) {
            val schemeEnd = lower.indexOf(':')
            return if (schemeEnd > 0) {
                PrintEligibility.Rejected(PrintRejectionReason.NON_HTTPS_SCHEME)
            } else {
                PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
            }
        }

        val uri = parseHttpsUri(candidate)
            ?: return PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)

        if (uri.isOpaque || !uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) {
            return PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
        }
        if (uri.port != -1 && uri.port !in 1..MAX_PORT) {
            return PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
        }

        val host = uri.host?.lowercase(Locale.ROOT)
            ?: return PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
        val expectedAuthority = if (uri.port == -1) host else "$host:${uri.port}"
        if (!uri.rawAuthority.equals(expectedAuthority, ignoreCase = true)) {
            return PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL)
        }
        if (!isPublicHost(host)) {
            return PrintEligibility.Rejected(PrintRejectionReason.UNTRUSTED_HOST)
        }

        return PrintEligibility.Allowed(normalizedUrl = uri, host = host)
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
            return null
        }
        if (parsed.host != null) return parsed
        val authority = parsed.rawAuthority ?: return null
        if ('@' in authority) return null
        val rawHost = authority.substringBefore(':')
        val asciiHost = encodeIdnHost(rawHost) ?: return null
        val schemePrefix = "https://"
        val replaced = raw.replaceRange(
            schemePrefix.length,
            schemePrefix.length + rawHost.length,
            asciiHost,
        )
        return try {
            URI(replaced)
        } catch (_: URISyntaxException) {
            null
        }
    }

    private fun encodeIdnHost(host: String): String? {
        if (host.isEmpty() || host.length > MAX_HOST_LENGTH) return null
        return try {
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

    private fun extractHost(url: String?): String? {
        val eligibility = evaluateUrl(url)
        return (eligibility as? PrintEligibility.Allowed)?.host
    }

    private fun sanitizeHostSegment(host: String?): String {
        if (host.isNullOrBlank()) return FALLBACK_HOST
        val cleaned = buildString {
            host.lowercase(Locale.ROOT).forEach { ch ->
                when {
                    ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' -> append(ch)
                    else -> append('_')
                }
            }
        }
            .replace(Regex("\\.{2,}"), ".")
            .replace(Regex("_+"), "_")
            .trim('.', '-', '_')
            .take(MAX_HOST_SEGMENT_LENGTH)
            .trimEnd('.', '-', '_')

        if (cleaned.isEmpty() || isReservedDeviceName(cleaned)) {
            return FALLBACK_HOST
        }
        return cleaned
    }

    internal fun sanitizeTitleSegment(rawTitle: String?): String {
        val bounded = rawTitle.orEmpty().take(MAX_RAW_TITLE_LENGTH)
        if (bounded.isBlank()) return FALLBACK_TITLE

        val withoutControls = buildString(bounded.length) {
            bounded.codePoints().forEach { cp ->
                if (!Character.isISOControl(cp) && Character.getType(cp) !in ignoredCharTypes) {
                    appendCodePoint(cp)
                }
            }
        }

        val decomposed = Normalizer.normalize(withoutControls, Normalizer.Form.NFD)
        val ascii = buildString(decomposed.length) {
            var lastWasSeparator = false
            decomposed.codePoints().forEach { cp ->
                if (Character.getType(cp) in combiningMarkTypes) {
                    return@forEach
                }
                val ch = if (cp < 128) cp.toChar() else '\u0000'
                when {
                    ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' -> {
                        append(ch)
                        lastWasSeparator = false
                    }
                    ch == '-' -> {
                        if (isNotEmpty() && !lastWasSeparator) {
                            append('-')
                            lastWasSeparator = true
                        }
                    }
                    else -> {
                        if (isNotEmpty() && !lastWasSeparator) {
                            append('_')
                            lastWasSeparator = true
                        }
                    }
                }
            }
        }

        val trimmed = ascii
            .trim('_', '-', '.')
            .take(MAX_TITLE_SEGMENT_LENGTH)
            .trimEnd('_', '-', '.')

        if (trimmed.isEmpty() || isReservedDeviceName(trimmed)) {
            return FALLBACK_TITLE
        }
        return trimmed
    }

    private fun isReservedDeviceName(segment: String): Boolean {
        val base = segment.substringBefore('.').trim()
        return reservedDeviceRegex.matches(base)
    }
}
