package dev.junta.firmamobile.l10nparity

import org.xml.sax.Attributes

internal class MessageShape(
    val arguments: Map<Placeholder, Int>,
    val groups: Map<Pair<String, String>, Int>,
    val controls: Map<Char, Int>,
    val length: Int,
)

/** Preserve protected segments, not arbitrary attributes like the translator's example.
 * https://developer.android.com/guide/topics/resources/localization
 */
internal class StyledText {
    private val content = StringBuilder()
    private val groups = mutableMapOf<Pair<String, String>, Int>()
    private var groupId: String? = null
    private var groupStart = 0

    fun startSpan(uri: String, name: String, attrs: Attributes) {
        if (uri == XLIFF && name == "g") {
            val id = attrs.getValue("", "id")
            enforce(groupId == null && !id.isNullOrBlank() && id.length <= MAX_ID, Issue.XLIFF)
            groupId = id
            groupStart = content.length
        } else {
            enforce(uri.isEmpty() && name !in RESERVED, Issue.INVALID_RESOURCE)
        }
    }

    fun endSpan(uri: String, name: String) {
        if (uri == XLIFF && name == "g") {
            val group = checkNotNull(groupId) to content.substring(groupStart)
            enforce(group.second.isNotEmpty(), Issue.XLIFF)
            groups[group] = groups.getOrDefault(group, 0) + 1
            groupId = null
        }
    }

    fun append(chars: CharArray, start: Int, length: Int) {
        enforce(content.length + length <= MAX_TEXT, Issue.LIMIT)
        content.append(chars, start, length)
    }

    fun shape(formatted: Boolean): MessageShape {
        val text = AndroidText(content.toString().trim()).decode()
        val format = FormatShape(text)
        if (formatted) format.scan()
        val controls = text.filter { it in "\r\n\t" }.groupingBy { it }.eachCount()
        return MessageShape(format.arguments, groups, controls, format.length)
    }

    private companion object {
        const val MAX_TEXT = 16_384
        const val MAX_ID = 160
        const val XLIFF = "urn:oasis:names:tc:xliff:document:1.2"
        val RESERVED = setOf("item", "resources", "string", "string-array", "plurals", "g")
    }
}

/** XML decoding precedes Android escaping. Double quotes protect spaces and literal apostrophes. */
private class AndroidText(private val source: String) {
    private val result = StringBuilder()
    private var position = 0
    private var inQuotes = false
    private var space = false

    fun decode(): String {
        enforce(source.isNotEmpty() && source[0] !in "@?", Issue.INVALID_RESOURCE)
        while (position < source.length) {
            val current = source[position++]
            when {
                current == '"' -> inQuotes = !inQuotes
                current == '\\' -> append(escape())
                current == '\'' && !inQuotes -> throw RejectedInput(Issue.ESCAPING)
                current.isWhitespace() && !inQuotes -> space = true
                else -> append(current)
            }
        }
        enforce(!inQuotes && result.isNotBlank(), Issue.ESCAPING)
        validateCodePoints()
        return result.toString()
    }

    private fun append(value: Char) {
        if (space) result.append(' ')
        space = false
        result.append(value)
    }

    private fun escape(): Char {
        enforce(position < source.length, Issue.ESCAPING)
        return when (val instruction = source[position++]) {
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            '\\', '"', '\'', '@', '?' -> instruction
            'u' -> unicode()
            else -> throw RejectedInput(Issue.ESCAPING)
        }
    }

    private fun unicode(): Char {
        val end = position + HEX_DIGITS
        enforce(end <= source.length, Issue.ESCAPING)
        val hex = source.substring(position, end)
        enforce(hex.all { it in HEX }, Issue.ESCAPING)
        position = end
        return hex.toInt(HEX_RADIX).toChar()
    }

    private fun validateCodePoints() {
        var offset = 0
        while (offset < result.length) {
            val unit = result[offset]
            val size = Character.charCount(Character.codePointAt(result, offset))
            enforce(!unit.isSurrogate() || size > 1, Issue.ESCAPING)
            enforce(!unit.isISOControl() || unit in "\t\r\n", Issue.ESCAPING)
            enforce(unit !in BIDI && unit !in '\u202a'..'\u202e' && unit !in '\u2066'..'\u2069', Issue.ESCAPING)
            offset += size
        }
    }

    private companion object {
        const val HEX_DIGITS = 4
        const val HEX_RADIX = 16
        const val HEX = "0123456789ABCDEFabcdef"
        const val BIDI = "\u061c\u200e\u200f"
    }
}
