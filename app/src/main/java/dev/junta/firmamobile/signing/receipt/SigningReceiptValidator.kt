package dev.junta.firmamobile.signing.receipt

import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Locale

private const val MAX_DOMAIN_LENGTH = 253
private const val MIN_DOMAIN_LABELS = 2
private const val HEX_PREFIX_LENGTH = 2

private val HEX_PATTERN = Regex("[0-9A-F]+")
private val HOST_LABEL_PATTERN = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")

/**
 * Validates security-sensitive metadata fields on [SigningReceiptData] before
 * formatting audit/export payloads or creating PDF pages.
 */
object SigningReceiptValidator {
    fun validateReceiptData(data: SigningReceiptData): ValidatedReceiptData = ValidatedReceiptData(
        sha256Hex = SigningReceiptFormatter.normalizeSha256Hex(data.sha256Hex),
        signedAtUtcIso = validateUtcTimestamp(data.signedAtUtcIso),
        originDomain = validateOriginDomain(data.originDomain),
    )

    fun validateUtcTimestamp(raw: String): String {
        val trimmed = raw.trim()
        val cleaned = SigningReceiptFormatter.sanitizeSingleLine(raw)
        require(trimmed.isNotEmpty() && trimmed == cleaned && raw.none(Character::isISOControl)) {
            "signedAtUtcIso must be a valid ISO-8601 UTC timestamp."
        }
        val parsed = try {
            Instant.parse(trimmed)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("signedAtUtcIso must be a valid ISO-8601 UTC timestamp.", e)
        }
        return parsed.toString()
    }

    fun validateOriginDomain(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val cleaned = SigningReceiptFormatter.sanitizeSingleLine(raw)
        val hasValidChars = trimmed == cleaned && raw.none(Character::isISOControl)
        require(hasValidChars && trimmed.length <= MAX_DOMAIN_LENGTH) {
            "originDomain must be a valid host-only domain."
        }
        val normalized = trimmed.lowercase(Locale.ROOT)
        val labels = normalized.split('.')
        val validLabels = labels.size >= MIN_DOMAIN_LABELS && labels.all { HOST_LABEL_PATTERN.matches(it) }
        require(validLabels) {
            "originDomain must be a host-only domain without scheme, credentials, port, path, or query."
        }
        return normalized
    }
}

internal fun extractCompactHex(trimmed: String): String {
    val withoutPrefix = if (trimmed.startsWith("0x", ignoreCase = true)) {
        trimmed.substring(HEX_PREFIX_LENGTH)
    } else {
        trimmed
    }
    return buildString(withoutPrefix.length) {
        withoutPrefix.forEach { ch ->
            if (!ch.isWhitespace() && ch != ':' && ch != '-') {
                append(ch.uppercaseChar())
            }
        }
    }
}

internal fun compactSerialForPayload(raw: String): String {
    val cleaned = SigningReceiptFormatter.sanitizeSingleLine(raw)
    val compact = extractCompactHex(cleaned)
    return if (compact.isNotEmpty() && HEX_PATTERN.matches(compact)) compact else cleaned
}

internal fun escapePayloadValue(value: String): String = buildString(value.length) {
    value.forEach { ch ->
        when (ch) {
            '%' -> append("%25")
            '|' -> append("%7C")
            '=' -> append("%3D")
            else -> append(ch)
        }
    }
}

internal fun displayOrFallback(value: String?, fallback: String): String =
    SigningReceiptFormatter.sanitizeSingleLine(value).ifEmpty { fallback }
