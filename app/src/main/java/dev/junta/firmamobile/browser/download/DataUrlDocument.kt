package dev.junta.firmamobile.browser.download

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.Locale

/** Decodes directly into bounded staging, without copying the URL or allocating the whole document. */
internal object DataUrlDocument {
    private const val PREFIX = "data:"
    private const val MAX_HEADER_INDEX = 1024
    private const val CANCEL_CHECK_INTERVAL = 4096
    private const val HEX_RADIX = 16
    private const val DECIMAL_DIGITS = 10
    private const val ASCII_LIMIT = 128
    private const val BASE64_WHITESPACE = " \t\n\r\u000c"

    private const val BASE64_QUANTUM = 4L
    private const val BASE64_BYTES = 3L
    private const val MAX_UTF8_BYTES_PER_UNIT = 3L

    class Result(val mimeType: String?, val receipt: BoundedDocumentCopy.Receipt)

    fun write(raw: String, output: OutputStream, limit: Long = DocumentDownloadPlan.MAX_BYTES,
        active: () -> Boolean = { true }): Result {
        require(raw.startsWith(PREFIX, ignoreCase = true))
        val comma = (PREFIX.length..minOf(MAX_HEADER_INDEX, raw.lastIndex)).firstOrNull { raw[it] == ',' }
            ?: throw IllegalArgumentException("Missing data header")
        val header = raw.substring(PREFIX.length, comma)
        val base64 = header.substringAfter(';', "").split(';').any { it.trim().equals("base64", ignoreCase = true) }
        val mime = header.substringBefore(';').trim().lowercase(Locale.ROOT).takeIf { '/' in it }
        requireFits(raw, comma + 1, base64, limit, active)
        val payload = Payload(raw, comma + 1, base64, active)
        val input = if (base64) Base64.getDecoder().wrap(payload) else payload
        val receipt = BoundedDocumentCopy.copy(input, output, limit, active = active)
        // The JDK decoder stops at the padding. Reject any additional encoded data.
        require(!base64 || payload.read() == -1)
        return Result(mime, receipt)
    }

    /** Reject oversized receipts before touching the destination, without a document-sized temporary.
     * Common small inputs need no scan. For ambiguous sizes count transport units, not decoded documents:
     * percent escapes occupy one octet; whitespace and padding contribute no Base64 sextets. */
    private fun requireFits(raw: String, start: Int, base64: Boolean, limit: Long, active: () -> Boolean) {
        require(limit >= 0)
        val units = (raw.length - start).toLong()
        val upper = if (base64) units * BASE64_BYTES / BASE64_QUANTUM else units * MAX_UTF8_BYTES_PER_UNIT
        if (upper <= limit) return
        val probe = Payload(raw, start, base64, active)
        var count = 0L
        var next = probe.read()
        while (next >= 0) {
            if (!base64 || next != '='.code) count++
            val bytes = if (base64) count * BASE64_BYTES / BASE64_QUANTUM else count
            if (bytes > limit) throw IOException("Document exceeds size limit")
            next = probe.read()
        }
    }

    private class Payload(
        val raw: String, var offset: Int, val base64: Boolean, val active: () -> Boolean,
    ) : InputStream() {
        private var codePoint = 0
        private var continuationBytes = 0
        private var nextCheck = offset

        override fun read(): Int {
            var byte = nextDecodedByte()
            while (base64 && byte >= 0 && byte.toChar() in BASE64_WHITESPACE) byte = nextDecodedByte()
            return byte
        }

        private fun nextDecodedByte(): Int {
            if (continuationBytes > 0) {
                continuationBytes--
                return ASCII_LIMIT or ((codePoint ushr (continuationBytes * BITS_PER_CONTINUATION)) and LOW_SIX_BITS)
            }
            return if (offset >= raw.length || raw[offset] == '#') -1 else decodeCharacter()
        }

        private fun decodeCharacter(): Int {
            if (offset >= nextCheck) {
                if (!active()) throw IOException("Document cancelled")
                nextCheck = offset + CANCEL_CHECK_INTERVAL
            }
            val c = raw[offset++]
            return when {
                c == '%' && raw.length - offset >= 2 -> percentByte()
                c.code < ASCII_LIMIT -> c.code
                else -> unicodeByte()
            }
        }

        private fun percentByte(): Int {
            val high = hex(raw[offset])
            val low = hex(raw[offset + 1])
            if (high == null || low == null) return '%'.code
            offset += 2
            return high * HEX_RADIX + low
        }

        // URI escape syntax is ASCII; non-ASCII digits remain literal UTF-8 data.
        private fun hex(c: Char): Int? = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + DECIMAL_DIGITS
            in 'A'..'F' -> c - 'A' + DECIMAL_DIGITS
            else -> null
        }

        private fun unicodeByte(): Int {
            codePoint = raw.codePointAt(offset - 1)
            offset += Character.charCount(codePoint) - 1
            if (codePoint in Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code) return '?'.code
            continuationBytes = when {
                codePoint <= TWO_BYTE_MAX -> 1
                Character.isBmpCodePoint(codePoint) -> 2
                else -> LEADERS.lastIndex
            }
            return LEADERS[continuationBytes] or (codePoint ushr (continuationBytes * BITS_PER_CONTINUATION))
        }

        private companion object {
            const val TWO_BYTE_MAX = 0x7ff
            const val LOW_SIX_BITS = 0x3f
            const val BITS_PER_CONTINUATION = 6
            val LEADERS = intArrayOf(0, 0xc0, 0xe0, 0xf0)
        }
    }
}
