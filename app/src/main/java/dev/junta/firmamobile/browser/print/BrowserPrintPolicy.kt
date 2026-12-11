package dev.junta.firmamobile.browser.print

import java.net.URI
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class PrintRejectionReason {
    EXTERNAL_PRINT_CONSENT_REQUIRED,
    UNCOMMITTED_NAVIGATION,
    TLS_ERROR,
    EMPTY_URL,
    ERROR_PAGE,
    NON_HTTPS_SCHEME,
    INVALID_URL,
    DISALLOWED_HOST_SYNTAX,
}

/**
 * Main-frame page state snapshot captured by the browser before invoking Android's print service.
 * Callers must populate [isMainFrameCommitted], [hasTlsError], [hasBrowserError], and
 * [navigationGeneration] from live WebView/WebViewClient state rather than relying on URL syntax alone.
 */
data class PrintPageSnapshot(
    val url: String?,
    val isMainFrameCommitted: Boolean = true,
    val hasTlsError: Boolean = false,
    val hasBrowserError: Boolean = false,
    val navigationGeneration: Long = 0L,
)

sealed interface PrintEligibility {
    data class Allowed(
        val normalizedUrl: URI,
        val host: String,
        val navigationGeneration: Long = 0L,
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

private const val A4_WIDTH_MILS = 8270
private const val A4_HEIGHT_MILS = 11690
private const val DEFAULT_DPI = 300
private const val ISO_A4_MEDIA_SIZE_ID = "ISO_A4"

private val reservedDeviceRegex = Regex(
    "CON|PRN|AUX|NUL|CONIN[$]|CONOUT[$]|CLOCK[$]|COM[1-9]|LPT[1-9]",
    RegexOption.IGNORE_CASE,
)

private val nonJobNameCharRegex = Regex("[^A-Za-z0-9_-]")
private val multipleUnderscoresRegex = Regex("_+")

/**
 * Pure Kotlin policy for browser receipt PDF export:
 * - Gates external Android PrintManager handoff on explicit user consent.
 * - Blocks export when main-frame navigation is uncommitted or a TLS/browser error is present.
 * - Restricts printing to syntactically valid public-style `https://` URLs (syntax check only;
 *   TLS trust must be reported via [PrintPageSnapshot.hasTlsError]).
 * - Sanitizes generic ASCII job name overrides (`[A-Za-z0-9_-]`, bounded length, fallback
 *   `FirmaMobile_Document`) so page titles and URLs are never leaked into Android PrintManager.
 * - Provides sensible ISO A4 print attributes for Spanish e-government receipts.
 */
object BrowserPrintPolicy {
    const val MAX_JOB_NAME_LENGTH = 120
    const val MAX_JOB_NAME_OVERRIDE_LENGTH = 64
    const val MAX_HOST_SEGMENT_LENGTH = 48
    const val JOB_NAME_PREFIX = "FirmaMobile"
    const val FALLBACK_DOCUMENT_LABEL = "Document"
    const val DEFAULT_GENERIC_JOB_NAME = "${JOB_NAME_PREFIX}_${FALLBACK_DOCUMENT_LABEL}"
    const val PDF_EXTENSION = ".pdf"

    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun evaluatePage(
        snapshot: PrintPageSnapshot,
        externalPrintServiceConsentGranted: Boolean = false,
    ): PrintEligibility {
        val candidate = snapshot.url?.trim().orEmpty()
        val preCheckRejection = preCheckPageRejection(
            snapshot = snapshot,
            candidate = candidate,
            externalPrintServiceConsentGranted = externalPrintServiceConsentGranted,
        )
        return if (preCheckRejection != null) {
            PrintEligibility.Rejected(preCheckRejection)
        } else {
            evaluateParsedHttpsUri(
                uri = parseHttpsUri(candidate),
                navigationGeneration = snapshot.navigationGeneration,
            )
        }
    }

    fun isPrintablePage(
        snapshot: PrintPageSnapshot,
        externalPrintServiceConsentGranted: Boolean = false,
    ): Boolean = evaluatePage(snapshot, externalPrintServiceConsentGranted) is PrintEligibility.Allowed

    fun evaluateUrl(
        rawUrl: String?,
        hasBrowserError: Boolean = false,
        externalPrintServiceConsentGranted: Boolean = true,
    ): PrintEligibility = evaluatePage(
        snapshot = PrintPageSnapshot(
            url = rawUrl,
            hasBrowserError = hasBrowserError,
        ),
        externalPrintServiceConsentGranted = externalPrintServiceConsentGranted,
    )

    fun isPrintableUrl(
        rawUrl: String?,
        hasBrowserError: Boolean = false,
        externalPrintServiceConsentGranted: Boolean = true,
    ): Boolean = evaluateUrl(rawUrl, hasBrowserError, externalPrintServiceConsentGranted) is PrintEligibility.Allowed

    /**
     * Strictly sanitizes a caller-provided print job name override to ASCII alphanumeric,
     * underscore, and dash characters within [MAX_JOB_NAME_OVERRIDE_LENGTH], falling back to
     * [DEFAULT_GENERIC_JOB_NAME] (`FirmaMobile_Document`) if blank, empty after sanitization,
     * or matching a reserved device name.
     */
    fun sanitizeJobNameOverride(rawOverride: String?): String {
        val cleaned = rawOverride
            ?.takeIf(String::isNotBlank)
            ?.replace(nonJobNameCharRegex, "_")
            ?.replace(multipleUnderscoresRegex, "_")
            ?.trim('_', '-')
            ?.take(MAX_JOB_NAME_OVERRIDE_LENGTH)
            ?.trimEnd('_', '-')
            .orEmpty()

        val isReserved = reservedDeviceRegex.matches(cleaned)
        return if (cleaned.isEmpty() || isReserved) DEFAULT_GENERIC_JOB_NAME else cleaned
    }

    /**
     * Builds a privacy-safe print job name (`FirmaMobile_<host>_<UTC_date>.pdf` or
     * `FirmaMobile_Document_<UTC_date>.pdf`). [pageTitle] is intentionally ignored because
     * Spanish e-government page titles frequently contain citizen names, DNI/NIE, or
     * expediente numbers that must not be leaked to external print services.
     */
    @Suppress("UNUSED_PARAMETER", "UnusedParameter")
    fun buildJobName(
        url: String? = null,
        pageTitle: String? = null,
        date: LocalDate = LocalDate.now(ZoneOffset.UTC),
    ): String {
        val dateSegment = dateFormatter.format(date)
        val hostSegment = sanitizeHostSegment(extractHost(url))
        val candidate = "${JOB_NAME_PREFIX}_${hostSegment}_${dateSegment}${PDF_EXTENSION}"
        return if (candidate.length <= MAX_JOB_NAME_LENGTH) {
            candidate
        } else {
            "${JOB_NAME_PREFIX}_${FALLBACK_DOCUMENT_LABEL}_${dateSegment}${PDF_EXTENSION}"
        }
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
        (evaluateUrl(url, externalPrintServiceConsentGranted = true) as? PrintEligibility.Allowed)?.host

    private fun sanitizeHostSegment(host: String?): String {
        val cleaned = host
            ?.takeIf(String::isNotBlank)
            ?.lowercase(Locale.ROOT)
            ?.replace(Regex("[^a-z0-9.-]"), "_")
            ?.replace(Regex("\\.{2,}"), ".")
            ?.replace(multipleUnderscoresRegex, "_")
            ?.trim('.', '-', '_')
            ?.take(MAX_HOST_SEGMENT_LENGTH)
            ?.trimEnd('.', '-', '_')
            .orEmpty()

        val isReserved = reservedDeviceRegex.matches(cleaned.substringBefore('.').trim())
        return if (cleaned.isEmpty() || isReserved) FALLBACK_DOCUMENT_LABEL else cleaned
    }
}
