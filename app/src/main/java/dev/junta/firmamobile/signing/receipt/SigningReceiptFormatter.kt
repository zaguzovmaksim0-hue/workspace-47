package dev.junta.firmamobile.signing.receipt

import java.text.Normalizer
import java.util.Locale

private const val PAYLOAD_PREFIX = "JFM-RECEIPT"
private const val PAYLOAD_VERSION = "v1"
private const val FILE_PREFIX = "Justificante"
private const val FILE_EXTENSION = ".pdf"
private const val SHA256_HEX_LENGTH = 64
private const val SHA256_GROUP_SIZE = 8
private const val SHA256_LINE_GROUP_COUNT = 4
private const val SHA256_TOTAL_GROUP_COUNT = 8
private const val AUDIT_SHA256_PREFIX_LENGTH = 16

private val SHA256_PATTERN = Regex("[0-9A-F]{$SHA256_HEX_LENGTH}")
private val HEX_PATTERN = Regex("[0-9A-F]+")

/**
 * Pure Kotlin deterministic formatter for electronic signing receipts.
 *
 * Produces:
 *  - structured plain-text summary for clipboard / sharing
 *  - redacted, locale-independent audit payload for diagnostics/logs
 *  - explicit full export payload when the user opts in to full metadata export
 *  - safe output PDF filenames (`Justificante_<sanitized>_<date>.pdf`)
 */
object SigningReceiptFormatter {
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
    fun formatSha256Grouped(raw: String, groupSize: Int = SHA256_GROUP_SIZE): String {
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
        val groups = normalizeSha256Hex(raw).chunked(SHA256_GROUP_SIZE)
        return listOf(
            groups.subList(0, SHA256_LINE_GROUP_COUNT).joinToString(separator = " "),
            groups.subList(SHA256_LINE_GROUP_COUNT, SHA256_TOTAL_GROUP_COUNT).joinToString(separator = " "),
        )
    }

    /**
     * Normalizes a certificate serial number hex string into uppercase colon-separated pairs
     * when valid hex, or returns a sanitized single-line representation otherwise.
     */
    fun formatCertificateSerial(raw: String): String {
        val trimmed = sanitizeSingleLine(raw)
        val compact = extractCompactHex(trimmed)
        return when {
            trimmed.isEmpty() -> ""
            compact.isEmpty() || !HEX_PATTERN.matches(compact) -> trimmed
            else -> {
                val padded = if (compact.length % 2 == 1) "0$compact" else compact
                padded.chunked(2).joinToString(separator = ":")
            }
        }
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
        val validated = SigningReceiptValidator.validateReceiptData(data)
        val labels = SigningReceiptStrings.forLocale(locale)
        val shaLines = formatSha256Lines(validated.sha256Hex)
        val originText = validated.originDomain ?: labels.localOriginFallback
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
            appendLine("${labels.signedAtUtc}: ${validated.signedAtUtcIso}")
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
     * Builds a deterministic, locale-independent redacted diagnostic/audit payload.
     * Omits PII (`signerIdentifier`, `certificateSerialHex`, `originDomain`, `signerCommonName`, `documentName`)
     * and retains only non-PII metadata: version, format, UTC timestamp, and a short SHA-256 prefix.
     */
    fun formatVerificationPayload(data: SigningReceiptData): String {
        val validated = SigningReceiptValidator.validateReceiptData(data)
        val normalizedFormat = sanitizeSingleLine(data.signatureFormat).uppercase(Locale.ROOT)
        val digestPrefix = validated.sha256Hex.take(AUDIT_SHA256_PREFIX_LENGTH)
        val fields = listOf(
            "fmt" to normalizedFormat,
            "ts" to validated.signedAtUtcIso,
            "sha256" to digestPrefix,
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
     * Builds a deterministic, locale-independent full export payload for explicit user-initiated export.
     * Includes full SHA-256 digest, certificate serial, signer identifier, and validated origin host.
     */
    fun formatFullExportPayload(data: SigningReceiptData): String {
        val validated = SigningReceiptValidator.validateReceiptData(data)
        val normalizedFormat = sanitizeSingleLine(data.signatureFormat).uppercase(Locale.ROOT)
        val normalizedSerial = compactSerialForPayload(data.certificateSerialHex)
        val normalizedIdentifier = sanitizeSingleLine(data.signerIdentifier)
        val normalizedOrigin = validated.originDomain.orEmpty()
        val fields = listOf(
            "fmt" to normalizedFormat,
            "ts" to validated.signedAtUtcIso,
            "sha256" to validated.sha256Hex,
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
}
