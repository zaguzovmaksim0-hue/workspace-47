package dev.junta.firmamobile.signing.receipt

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure Kotlin deterministic formatter for electronic signing receipts.
 *
 * Produces:
 *  - structured plain-text summary for clipboard / sharing
 *  - compact, locale-independent verification payload for QR / audit logs
 *  - safe output PDF filenames (`Justificante_<sanitized>_<date>.pdf`)
 */
object SigningReceiptFormatter {
    private const val PAYLOAD_PREFIX = "JFM-RECEIPT"
    private const val PAYLOAD_VERSION = "v1"
    private const val FILE_PREFIX = "Justificante"
    private const val FILE_EXTENSION = ".pdf"
    private const val FALLBACK_STEM = "documento"
    private const val FALLBACK_DATE = "unknown-date"
    private const val MAX_STEM_LENGTH = 64
    private const val SHA256_HEX_LENGTH = 64

    private val SHA256_PATTERN = Regex("[0-9A-F]{$SHA256_HEX_LENGTH}")
    private val HEX_PATTERN = Regex("[0-9A-F]+")
    private val ISO_DATE_PREFIX = Regex("^(\\d{4}-\\d{2}-\\d{2})(?:[T\\s].*)?$")
    private val RESERVED_DEVICE_NAME = Regex(
        "CON|PRN|AUX|NUL|CONIN[$]|CONOUT[$]|CLOCK[$]|COM[1-9]|LPT[1-9]",
        RegexOption.IGNORE_CASE,
    )
    private val IGNORED_CHAR_TYPES = setOf(
        Character.FORMAT.toInt(),
        Character.SURROGATE.toInt(),
        Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt(),
    )

    /**
     * Validates and normalizes a SHA-256 hex digest to 64 uppercase hexadecimal characters.
     * Accepts optional whitespace, colons, or hyphens as separators.
     */
    fun normalizeSha256Hex(raw: String): String {
        val stripped = buildString(SHA256_HEX_LENGTH) {
            raw.forEach { ch ->
                if (!ch.isWhitespace() && ch != ':' && ch != '-') {
                    append(ch.uppercaseChar())
                }
            }
        }
        require(SHA256_PATTERN.matches(stripped)) {
            "SHA-256 digest must contain exactly $SHA256_HEX_LENGTH hexadecimal characters."
        }
        return stripped
    }

    /**
     * Formats a validated SHA-256 hex digest into uppercase groups separated by spaces
     * (default: 8 groups of 8 characters).
     */
    fun formatSha256Grouped(raw: String, groupSize: Int = 8): String {
        require(groupSize > 0 && SHA256_HEX_LENGTH % groupSize == 0) {
            "groupSize must evenly divide $SHA256_HEX_LENGTH."
        }
        return normalizeSha256Hex(raw).chunked(groupSize).joinToString(separator = " ")
    }

    /**
     * Formats a validated SHA-256 hex digest into two balanced lines of 4 groups of 8 hex characters,
     * suited for monospace checksum blocks.
     */
    fun formatSha256Lines(raw: String): List<String> {
        val groups = normalizeSha256Hex(raw).chunked(8)
        return listOf(
            groups.subList(0, 4).joinToString(separator = " "),
            groups.subList(4, 8).joinToString(separator = " "),
        )
    }

    /**
     * Normalizes a certificate serial number hex string into uppercase colon-separated pairs
     * when valid hex, or returns a sanitized single-line representation otherwise.
     */
    fun formatCertificateSerial(raw: String): String {
        val trimmed = sanitizeSingleLine(raw)
        if (trimmed.isEmpty()) return ""
        val withoutPrefix = if (trimmed.startsWith("0x", ignoreCase = true)) {
            trimmed.substring(2)
        } else {
            trimmed
        }
        val compact = buildString(withoutPrefix.length) {
            withoutPrefix.forEach { ch ->
                if (!ch.isWhitespace() && ch != ':' && ch != '-') {
                    append(ch.uppercaseChar())
                }
            }
        }
        if (compact.isEmpty() || !HEX_PATTERN.matches(compact)) {
            return trimmed
        }
        val padded = if (compact.length % 2 == 1) "0$compact" else compact
        return padded.chunked(2).joinToString(separator = ":")
    }

    /**
     * Strips control, format/bidi, and line/paragraph separator characters and collapses whitespace
     * to produce a safe single-line display string.
     */
    fun sanitizeSingleLine(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        val cleaned = buildString(value.length) {
            var lastWasSpace = false
            value.codePoints().forEach { cp ->
                when {
                    Character.isISOControl(cp) || Character.getType(cp) in IGNORED_CHAR_TYPES -> {
                        if (cp == '\t'.code || cp == '\n'.code || cp == '\r'.code) {
                            if (isNotEmpty() && !lastWasSpace) {
                                append(' ')
                                lastWasSpace = true
                            }
                        }
                    }
                    Character.isWhitespace(cp) -> {
                        if (isNotEmpty() && !lastWasSpace) {
                            append(' ')
                            lastWasSpace = true
                        }
                    }
                    else -> {
                        appendCodePoint(cp)
                        lastWasSpace = false
                    }
                }
            }
        }
        return Normalizer.normalize(cleaned, Normalizer.Form.NFC).trim()
    }

    /**
     * Builds a structured, localized plain-text summary suitable for clipboard copying or sharing.
     */
    fun formatPlainText(
        data: SigningReceiptData,
        locale: SigningReceiptLocale = SigningReceiptLocale.ES,
    ): String {
        val labels = SigningReceiptStrings.forLocale(locale)
        val shaLines = formatSha256Lines(data.sha256Hex)
        val originText = sanitizeSingleLine(data.originDomain).ifEmpty { labels.localOriginFallback }
        val verificationText = sanitizeSingleLine(data.verificationSummary).ifEmpty { labels.verificationDefault }
        val serialText = formatCertificateSerial(data.certificateSerialHex).ifEmpty { labels.emptyValue }
        val payload = formatVerificationPayload(data)

        return buildString {
            appendLine(labels.title)
            appendLine(labels.subtitle)
            appendLine()
            appendLine("[${labels.sectionDocument}]")
            appendLine("${labels.documentName}: ${displayOrFallback(data.documentName, labels.emptyValue)}")
            appendLine("${labels.signedFileName}: ${displayOrFallback(data.signedFileName, labels.emptyValue)}")
            appendLine("${labels.signatureFormat}: ${displayOrFallback(data.signatureFormat, labels.emptyValue)}")
            appendLine("${labels.signedAtUtc}: ${displayOrFallback(data.signedAtUtcIso, labels.emptyValue)}")
            appendLine("${labels.originDomain}: $originText")
            appendLine()
            appendLine("[${labels.sectionSigner}]")
            appendLine("${labels.signerCommonName}: ${displayOrFallback(data.signerCommonName, labels.emptyValue)}")
            appendLine("${labels.signerIdentifier}: ${displayOrFallback(data.signerIdentifier, labels.emptyValue)}")
            appendLine("${labels.issuerName}: ${displayOrFallback(data.issuerName, labels.emptyValue)}")
            appendLine("${labels.certificateSerial}: $serialText")
            appendLine()
            appendLine("[${labels.sectionChecksum}]")
            appendLine("${labels.sha256Label}:")
            appendLine("  ${shaLines[0]}")
            appendLine("  ${shaLines[1]}")
            appendLine()
            appendLine("[${labels.sectionVerification}]")
            appendLine("${labels.verificationSummary}: $verificationText")
            appendLine("${labels.auditPayloadLabel}: $payload")
            appendLine()
            append(labels.footerNote)
        }
    }

    /**
     * Builds a deterministic, locale-independent compact verification payload string
     * suitable for QR code encoding and audit logs.
     */
    fun formatVerificationPayload(data: SigningReceiptData): String {
        val normalizedSha256 = normalizeSha256Hex(data.sha256Hex)
        val normalizedFormat = sanitizeSingleLine(data.signatureFormat).uppercase(Locale.ROOT)
        val normalizedTimestamp = sanitizeSingleLine(data.signedAtUtcIso)
        val normalizedSerial = compactSerialForPayload(data.certificateSerialHex)
        val normalizedIdentifier = sanitizeSingleLine(data.signerIdentifier)
        val normalizedOrigin = sanitizeSingleLine(data.originDomain).lowercase(Locale.ROOT)

        val fields = listOf(
            "fmt" to normalizedFormat,
            "ts" to normalizedTimestamp,
            "sha256" to normalizedSha256,
            "serial" to normalizedSerial,
            "id" to normalizedIdentifier,
            "origin" to normalizedOrigin,
        )
        return buildString {
            append(PAYLOAD_PREFIX)
            append('|')
            append(PAYLOAD_VERSION)
            for ((key, value) in fields) {
                append('|')
                append(key)
                append('=')
                append(escapePayloadValue(value))
            }
        }
    }

    /**
     * Generates a safe output PDF filename in the form `Justificante_<sanitized>_<date>.pdf`.
     * Strips path traversal sequences, control/bidi characters, unsafe punctuation, and reserved names.
     */
    fun buildSafeFileName(data: SigningReceiptData): String =
        buildSafeFileName(data.documentName, data.signedAtUtcIso)

    /**
     * Generates a safe output PDF filename in the form `Justificante_<sanitized>_<date>.pdf`.
     */
    fun buildSafeFileName(documentName: String, signedAtUtcIso: String): String {
        val sanitizedStem = sanitizeFileNameStem(documentName)
        val safeDate = extractUtcDate(signedAtUtcIso)
        return "${FILE_PREFIX}_${sanitizedStem}_${safeDate}$FILE_EXTENSION"
    }

    internal fun sanitizeFileNameStem(rawName: String): String {
        if (rawName.isBlank()) return FALLBACK_STEM
        val withoutControls = buildString(rawName.length) {
            rawName.codePoints().forEach { cp ->
                if (!Character.isISOControl(cp) && Character.getType(cp) !in IGNORED_CHAR_TYPES) {
                    appendCodePoint(cp)
                }
            }
        }
        val normalized = Normalizer.normalize(withoutControls, Normalizer.Form.NFC)
        // Extract only the terminal segment after any forward or backward path separator.
        val terminal = normalized
            .replace('\\', '/')
            .split('/')
            .lastOrNull { segment ->
                val trimmed = segment.trim()
                trimmed.isNotEmpty() && trimmed != "." && trimmed != ".."
            }
            .orEmpty()
        if (terminal.isEmpty()) return FALLBACK_STEM

        // Strip trailing file extension if present (e.g. "contrato.pdf" -> "contrato").
        val withoutExt = stripSingleExtension(terminal)

        // Transliterate diacritics where possible and keep strictly safe ASCII filename characters.
        val decomposed = Normalizer.normalize(withoutExt, Normalizer.Form.NFKD)
        val safeChars = buildString(decomposed.length) {
            var lastWasUnderscore = false
            decomposed.codePoints().forEach { cp ->
                if (Character.getType(cp) == Character.NON_SPACING_MARK.toInt()) {
                    return@forEach
                }
                val ch = if (cp < 128) cp.toChar() else '\u0000'
                val allowed = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '-'
                if (allowed) {
                    append(ch)
                    lastWasUnderscore = false
                } else if (!lastWasUnderscore) {
                    append('_')
                    lastWasUnderscore = true
                }
            }
        }.trim('_', '-', '.').take(MAX_STEM_LENGTH).trim('_', '-', '.')

        if (safeChars.isEmpty()) return FALLBACK_STEM
        return if (RESERVED_DEVICE_NAME.matches(safeChars)) {
            "doc_$safeChars"
        } else {
            safeChars
        }
    }

    internal fun extractUtcDate(signedAtUtcIso: String): String {
        val cleaned = sanitizeSingleLine(signedAtUtcIso)
        if (cleaned.isEmpty()) return FALLBACK_DATE
        runCatching {
            Instant.parse(cleaned).atZone(ZoneOffset.UTC).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        }.getOrNull()?.let { return it }

        val match = ISO_DATE_PREFIX.matchEntire(cleaned)
        return match?.groupValues?.get(1) ?: FALLBACK_DATE
    }

    private fun stripSingleExtension(fileName: String): String {
        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == fileName.lastIndex) return fileName
        val ext = fileName.substring(dotIndex + 1)
        return if (ext.length in 1..10 && ext.all { it.isLetterOrDigit() }) {
            fileName.substring(0, dotIndex)
        } else {
            fileName
        }
    }

    private fun compactSerialForPayload(raw: String): String {
        val cleaned = sanitizeSingleLine(raw)
        val withoutPrefix = if (cleaned.startsWith("0x", ignoreCase = true)) {
            cleaned.substring(2)
        } else {
            cleaned
        }
        val compact = buildString(withoutPrefix.length) {
            withoutPrefix.forEach { ch ->
                if (!ch.isWhitespace() && ch != ':' && ch != '-') {
                    append(ch.uppercaseChar())
                }
            }
        }
        return if (compact.isNotEmpty() && HEX_PATTERN.matches(compact)) compact else cleaned
    }

    private fun escapePayloadValue(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            when (ch) {
                '%' -> append("%25")
                '|' -> append("%7C")
                '=' -> append("%3D")
                else -> append(ch)
            }
        }
    }

    private fun displayOrFallback(value: String?, fallback: String): String =
        sanitizeSingleLine(value).ifEmpty { fallback }
}
