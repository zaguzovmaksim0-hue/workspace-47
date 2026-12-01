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
    private const val ASCII_LIMIT = 128
    private const val BASE64_WHITESPACE = " \t\n\r\u000c"

    class Result(val mimeType: String?, val receipt: BoundedDocumentCopy.Receipt)

    fun write(raw: String, output: OutputStream, limit: Long = DocumentDownloadPlan.MAX_BYTES,
        active: () -> Boolean = { true }): Result {
        require(raw.startsWith(PREFIX, ignoreCase = true))
        val comma = (PREFIX.length..minOf(MAX_HEADER_INDEX, raw.lastIndex)).firstOrNull { raw[it] == ',' }
            ?: throw IllegalArgumentException("Missing data header")
        val header = raw.substring(PREFIX.length, comma)
        val base64 = header.substringAfter(';', "").split(';').any { it.trim().equals("base64", ignoreCase = true) }
        val mime = header.substringBefore(';').trim().lowercase(Locale.ROOT).takeIf { '/' in it }
        val payload = Payload(raw, comma + 1, base64, active)
        val input = if (base64) Base64.getDecoder().wrap(payload) else payload
        val receipt = BoundedDocumentCopy.copy(input, output, limit, active = active)
        // The JDK decoder stops at the padding. Reject any additional encoded data.
        require(!base64 || payload.read() == -1)
        return Result(mime, receipt)
    }

    private class Payload(
        val raw: String, var offset: Int, val base64: Boolean, val active: () -> Boolean,
    ) : InputStream() {
        private var encoded = ByteArray(0)
        private var nextByte = 0
        private var nextCheck = offset

        override fun read(): Int {
            var byte = nextDecodedByte()
            while (base64 && byte >= 0 && byte.toChar() in BASE64_WHITESPACE) byte = nextDecodedByte()
            return byte
        }

        private fun nextDecodedByte(): Int {
            if (nextByte < encoded.size) return encoded[nextByte++].toUByte().toInt()
            return if (offset >= raw.length || raw[offset] == '#') -1 else decodeCharacter()
        }

        private fun decodeCharacter(): Int {
            if (offset >= nextCheck) {
                if (!active()) throw IOException("Document cancelled")
                nextCheck = offset + CANCEL_CHECK_INTERVAL
            }
            val c = raw[offset++]
            return when {
                c == '%' && offset + 1 < raw.length -> percentByte()
                c.code < ASCII_LIMIT -> c.code
                else -> unicodeByte()
            }
        }

        private fun percentByte(): Int {
            val high = raw[offset].digitToIntOrNull(HEX_RADIX)
            val low = raw[offset + 1].digitToIntOrNull(HEX_RADIX)
            if (high == null || low == null) return '%'.code
            offset += 2
            return high * HEX_RADIX + low
        }

        private fun unicodeByte(): Int {
            val codePoint = raw.codePointAt(offset - 1)
            offset += Character.charCount(codePoint) - 1
            encoded = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8)
            nextByte = 1
            return encoded.first().toUByte().toInt()
        }
    }
}
