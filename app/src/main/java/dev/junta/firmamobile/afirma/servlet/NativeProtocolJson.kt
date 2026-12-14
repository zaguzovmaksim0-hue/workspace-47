package dev.junta.firmamobile.afirma.servlet

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Duplicate-rejecting bounded JSON, avoiding platform-version differences in
 * JSONObject's duplicate-name behavior. Only protocol data, never evaluation. */
internal object NativeProtocolJson {
    private const val DEFAULT_BYTES = 2_097_152
    private const val DEFAULT_STRING_CHARS = 1_048_576
    private const val HEX_DIGITS = 4
    private const val HEX_LETTER_OFFSET = 10
    private const val SURROGATE_ESCAPE_LEN = 6
    private const val HIGH_SURROGATE_START = 0xD800
    private const val HIGH_SURROGATE_END = 0xDBFF
    private const val LOW_SURROGATE_START = 0xDC00
    private const val LOW_SURROGATE_END = 0xDFFF

    fun parseBatchDescriptor(bytes: ByteArray): Map<String, Any?> =
        parse(bytes, NativeAfirmaLimits.BATCH_DESCRIPTOR_BYTES, NativeAfirmaLimits.DOCUMENT_BASE64_CHARS)

    fun parseBatchResult(bytes: ByteArray): Map<String, Any?> =
        parse(bytes, NativeAfirmaLimits.BATCH_RESULT_BYTES, NativeAfirmaLimits.BATCH_SIGNATURE_CHARS)

    fun parse(
        bytes: ByteArray,
        maxBytes: Int = DEFAULT_BYTES,
        maxStringChars: Int = DEFAULT_STRING_CHARS,
    ): Map<String, Any?> {
        require(bytes.size in 2..maxBytes)
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        return Reader(text, maxStringChars).read()
    }
    fun encodeBatchDescriptor(value: Any?): ByteArray =
        encode(value, NativeAfirmaLimits.BATCH_DESCRIPTOR_BYTES, NativeAfirmaLimits.DOCUMENT_BASE64_CHARS)

    fun encodeBatchResult(value: Any?): ByteArray =
        encode(value, NativeAfirmaLimits.BATCH_RESULT_BYTES, NativeAfirmaLimits.BATCH_SIGNATURE_CHARS)

    fun encode(
        value: Any?,
        maxBytes: Int = DEFAULT_BYTES,
        maxStringChars: Int = DEFAULT_STRING_CHARS,
    ): ByteArray {
        var count = 0
        fun write(v: Any?, depth: Int): String {
            require(depth <= 16 && ++count <= 10_000)
            return when (v) {
                null -> "null"
                is Boolean, is Long, is Int -> v.toString()
                is String -> quote(v, maxStringChars)
                is Map<*, *> -> { require(v.size <= 128); v.entries.joinToString(",", "{", "}") { (k, item) -> require(k is String); write(k, depth + 1) + ":" + write(item, depth + 1) } }
                is List<*> -> { require(v.size <= 128); v.joinToString(",", "[", "]") { write(it, depth + 1) } }
                else -> error("Unsupported JSON value")
            }
        }
        val encoded = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(write(value, 0)))
        val out = ByteArray(encoded.remaining())
        encoded.get(out)
        require(out.size <= maxBytes)
        return out
    }
    private fun quote(v: String, maxStringChars: Int): String = buildString {
        require(v.length <= maxStringChars)
        append('"')
        for (c in v) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\")
            '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c.code < 32) append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    private class Reader(private val text: String, private val maxStringChars: Int) {
        private var at = 0
        private var nodes = 0
        fun read(): Map<String, Any?> {
            val value = value(0); whitespace(); require(at == text.length)
            @Suppress("UNCHECKED_CAST")
            return value as? Map<String, Any?> ?: error("Expected object")
        }
        private fun value(depth: Int): Any? {
            whitespace(); require(depth <= 16 && ++nodes <= 10_000 && at < text.length)
            return when (text[at]) {
                '{' -> {
                    at++; val result = linkedMapOf<String, Any?>(); whitespace()
                    if (take('}')) result else {
                        do {
                            whitespace(); val name = string(); require(!result.containsKey(name) && result.size < 128)
                            whitespace(); require(take(':')); result[name] = value(depth + 1); whitespace()
                        } while (take(','))
                        require(take('}')); result
                    }
                }
                '[' -> {
                    at++; val result = mutableListOf<Any?>(); whitespace()
                    if (take(']')) result else {
                        do { require(result.size < 128); result += value(depth + 1); whitespace() } while (take(','))
                        require(take(']')); result
                    }
                }
                '"' -> string()
                't' -> { literal("true"); true }
                'f' -> { literal("false"); false }
                'n' -> { literal("null"); null }
                else -> {
                    val start = at
                    if (take('-')) require(at < text.length)
                    if (take('0')) require(at == text.length || !text[at].isDigit())
                    else { require(at < text.length && text[at] in '1'..'9'); while (at < text.length && text[at].isDigit()) at++ }
                    text.substring(start, at).toLong()
                }
            }
        }
        private fun string(): String {
            require(take('"'))
            val result = StringBuilder()
            while (at < text.length) {
                val c = text[at++]
                if (c == '"') return result.toString()
                require(c.code >= 32 && result.length < maxStringChars)
                if (c != '\\') result.append(c) else appendEscape(result)
            }
            error("Unclosed string")
        }
        private fun appendEscape(result: StringBuilder) {
            require(at < text.length)
            when (val escape = text[at++]) {
                '"', '\\', '/' -> result.append(escape)
                'b' -> result.append('\b')
                'f' -> result.append('\u000c')
                'n' -> result.append('\n')
                'r' -> result.append('\r')
                't' -> result.append('\t')
                'u' -> appendUnicodeEscape(result)
                else -> error("Invalid escape")
            }
        }
        private fun appendUnicodeEscape(result: StringBuilder) {
            val codeUnit = parseHex4()
            if (codeUnit in HIGH_SURROGATE_START..HIGH_SURROGATE_END) {
                require(at + SURROGATE_ESCAPE_LEN <= text.length && text[at] == '\\' && text[at + 1] == 'u')
                at += 2
                val low = parseHex4()
                require(low in LOW_SURROGATE_START..LOW_SURROGATE_END && result.length + 1 < maxStringChars)
                result.append(codeUnit.toChar()).append(low.toChar())
            } else {
                require(codeUnit !in LOW_SURROGATE_START..LOW_SURROGATE_END)
                result.append(codeUnit.toChar())
            }
        }
        private fun parseHex4(): Int {
            require(at + HEX_DIGITS <= text.length)
            var value = 0
            for (i in 0 until HEX_DIGITS) {
                val digit = when (val ch = text[at + i]) {
                    in '0'..'9' -> ch - '0'
                    in 'a'..'f' -> ch - 'a' + HEX_LETTER_OFFSET
                    in 'A'..'F' -> ch - 'A' + HEX_LETTER_OFFSET
                    else -> throw IllegalArgumentException("Invalid unicode escape")
                }
                value = (value shl HEX_DIGITS) or digit
            }
            at += HEX_DIGITS
            return value
        }
        private fun take(c: Char): Boolean = if (at < text.length && text[at] == c) { at++; true } else false
        private fun literal(word: String) { require(text.startsWith(word, at)); at += word.length }
        private fun whitespace() { while (at < text.length && text[at] in " \r\n\t") at++ }
    }
}
