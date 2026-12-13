package dev.junta.firmamobile.signing.receipt

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private const val FALLBACK_STEM = "documento"
private const val FALLBACK_DATE = "unknown-date"
private const val MAX_STEM_LENGTH = 64
private const val ASCII_UPPER_BOUND = 128
private const val MAX_EXTENSION_LENGTH = 10

private val ISO_DATE_PREFIX = Regex("^(\\d{4}-\\d{2}-\\d{2})(?:[T\\s].*)?$")
private val RESERVED_DEVICE_NAME = Regex(
    "CON|PRN|AUX|NUL|CONIN[$]|CONOUT[$]|CLOCK[$]|COM[1-9]|LPT[1-9]",
    RegexOption.IGNORE_CASE,
)
internal val IGNORED_CHAR_TYPES = setOf(
    Character.FORMAT.toInt(),
    Character.SURROGATE.toInt(),
    Character.LINE_SEPARATOR.toInt(),
    Character.PARAGRAPH_SEPARATOR.toInt(),
)

internal fun sanitizeFileNameStem(rawName: String): String {
    val terminal = extractTerminalSegment(rawName)
    val safeChars = if (terminal.isEmpty()) {
        ""
    } else {
        val withoutExt = stripSingleExtension(terminal)
        toSafeAsciiStem(Normalizer.normalize(withoutExt, Normalizer.Form.NFKD))
    }
    return when {
        safeChars.isEmpty() -> FALLBACK_STEM
        RESERVED_DEVICE_NAME.matches(safeChars) -> "doc_$safeChars"
        else -> safeChars
    }
}

internal fun extractUtcDate(signedAtUtcIso: String): String {
    val cleaned = SigningReceiptFormatter.sanitizeSingleLine(signedAtUtcIso)
    val parsedInstantDate = cleaned.takeIf(String::isNotEmpty)?.let { text ->
        runCatching {
            Instant.parse(text).atZone(ZoneOffset.UTC).toLocalDate()
                .format(DateTimeFormatter.ISO_LOCAL_DATE)
        }.getOrNull()
    }
    return parsedInstantDate
        ?: ISO_DATE_PREFIX.matchEntire(cleaned)?.groupValues?.get(1)
        ?: FALLBACK_DATE
}

internal fun extractTerminalSegment(rawName: String): String {
    if (rawName.isBlank()) return ""
    val withoutControls = buildString(rawName.length) {
        rawName.codePoints().forEach { cp ->
            if (!Character.isISOControl(cp) && Character.getType(cp) !in IGNORED_CHAR_TYPES) {
                appendCodePoint(cp)
            }
        }
    }
    return Normalizer.normalize(withoutControls, Normalizer.Form.NFC)
        .replace('\\', '/')
        .split('/')
        .lastOrNull { segment ->
            val trimmed = segment.trim()
            trimmed.isNotEmpty() && trimmed != "." && trimmed != ".."
        }
        .orEmpty()
}

internal fun toSafeAsciiStem(decomposed: String): String = buildString(decomposed.length) {
    var lastWasUnderscore = false
    decomposed.codePoints().forEach { cp ->
        if (Character.getType(cp) != Character.NON_SPACING_MARK.toInt()) {
            val ch = if (cp < ASCII_UPPER_BOUND) cp.toChar() else '\u0000'
            val allowed = ch.isLetterOrDigit() || ch == '-'
            if (allowed) {
                append(ch)
                lastWasUnderscore = false
            } else if (!lastWasUnderscore) {
                append('_')
                lastWasUnderscore = true
            }
        }
    }
}.trim('_', '-', '.').take(MAX_STEM_LENGTH).trim('_', '-', '.')

internal fun stripSingleExtension(fileName: String): String {
    val dotIndex = fileName.lastIndexOf('.')
    val hasShortAlphaNumExt = dotIndex in 1 until fileName.lastIndex &&
        fileName.substring(dotIndex + 1).let { ext ->
            ext.length in 1..MAX_EXTENSION_LENGTH && ext.all(Char::isLetterOrDigit)
        }
    return if (hasShortAlphaNumExt) fileName.substring(0, dotIndex) else fileName
}
