package dev.junta.firmamobile.ui

import dev.junta.firmamobile.text.visibleFileTail
import java.util.Locale

private const val DESTINATION_NAME_MAX_CHARS = 165
private const val DESTINATION_NAME_MAX_BYTES = 255
// Reserve five UTF-16 units and UTF-8 bytes for the .csig suffix added by the picker.
private const val SOURCE_NAME_MAX_CHARS = DESTINATION_NAME_MAX_CHARS - 5
private const val SOURCE_NAME_MAX_BYTES = DESTINATION_NAME_MAX_BYTES - 5

private const val RECEIPT_TAIL_LENGTH = 24
private const val SHORTENED = "…"
private val documentSuffixes = setOf(
    "pdf", "xml", "xsig", "csig", "p7m", "p7s",
    "doc", "docx", "odt", "xls", "xlsx", "ods", "csv", "txt", "png", "jpg", "jpeg",
)

internal fun sanitizeLocalSigningName(name: String?): String? =
    signingLabel(name.orEmpty(), SOURCE_NAME_MAX_CHARS, SOURCE_NAME_MAX_BYTES)

internal fun sanitizeDestinationName(name: String?): String? =
    signingLabel(name.orEmpty(), DESTINATION_NAME_MAX_CHARS, DESTINATION_NAME_MAX_BYTES)

/** These are display and picker suggestions only. A filename never selects a signing format.
 * Keep the distinguishing end of a long receipt (often a date or number) and its real suffix. */
private fun signingLabel(source: String, maxChars: Int, maxBytes: Int): String? {
    // A tail beyond an entirely blank or dotted first label must not replace the fallback.
    val bounded = fitLabel(source, maxChars, maxBytes)
    if (bounded.text.isBlank()) return null
    // Provider padding must not cost an otherwise visible name its suffix.
    val raw = source.trimStart().trimEnd { it == '.' || it.isWhitespace() }
    val prefix = if (raw.length == source.length) bounded else fitLabel(raw, maxChars, maxBytes)
    val label = if (prefix.clipped && prefix.text.isNotEmpty()) {
        val visible = visibleFileTail(raw, RECEIPT_TAIL_LENGTH) { printablePart(it).isNotEmpty() }
        val tail = fitLabel(visible, maxChars, maxBytes).text
        if (tail.substringAfterLast('.', "").lowercase(Locale.ROOT) in documentSuffixes) {
            val ending = SHORTENED + tail
            val start = fitLabel(
                prefix.text, maxChars - ending.length, maxBytes - ending.toByteArray(Charsets.UTF_8).size,
            )
            start.text + ending
        } else prefix.text
    } else prefix.text
    return label.ifBlank { null }
}

private class LabelPrefix(val text: String, val clipped: Boolean)

private fun fitLabel(raw: String, maxChars: Int, maxBytes: Int): LabelPrefix {
    val result = StringBuilder()
    var index = 0
    var bytes = 0
    while (index < raw.length && result.length < maxChars) {
        val point = raw.codePointAt(index)
        val part = printablePart(point)
        val partBytes = part.toByteArray(Charsets.UTF_8).size
        if (result.length + part.length > maxChars || bytes + partBytes > maxBytes) break
        result.append(part)
        bytes += partBytes
        index += Character.charCount(point)
    }
    val label = result.toString().trimStart().trimEnd { it == '.' || it.isWhitespace() }
    return LabelPrefix(label, index < raw.length)
}

private fun printablePart(point: Int): String = when (Character.getType(point)) {
    Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt() -> ""
    Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> " "
    else -> if (point == '/'.code || point == '\\'.code) "_" else String(Character.toChars(point))
}
