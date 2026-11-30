package dev.junta.firmamobile.browser.download

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.Locale

/** Decodes directly into bounded staging, without copying the URL or allocating the whole document. */
internal object DataUrlDocument {
    class Result(val mimeType: String?, val receipt: BoundedDocumentCopy.Receipt)

    fun write(raw: String, output: OutputStream, limit: Long = DocumentDownloadPlan.MAX_BYTES,
        active: () -> Boolean = { true }): Result {
        require(raw.startsWith("data:", ignoreCase = true))
        val comma = (5 until minOf(1025, raw.length)).firstOrNull { raw[it] == ',' }
            ?: throw IllegalArgumentException("Missing data header")
        val header = raw.substring(5, comma).split(';').map(String::trim)
        val base64 = header.drop(1).any { it.equals("base64", ignoreCase = true) }
        val mime = header.first().lowercase(Locale.ROOT).takeIf { '/' in it }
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
            if (nextByte < encoded.size) return encoded[nextByte++].toInt() and 255
            while (offset < raw.length) {
                if (offset >= nextCheck) {
                    if (!active()) throw IOException("Document cancelled")
                    nextCheck = offset + 4096
                }
                val c = raw[offset++]
                if (c == '#') { offset = raw.length; return -1 }
                val byte = when {
                    c == '%' && offset + 1 < raw.length -> {
                        val high = raw[offset].digitToIntOrNull(16)
                        val low = raw[offset + 1].digitToIntOrNull(16)
                        if (high == null || low == null) c.code else {
                            offset += 2
                            high * 16 + low
                        }
                    }
                    c.code < 128 -> c.code
                    else -> {
                        val cp = raw.codePointAt(offset - 1)
                        offset += Character.charCount(cp) - 1
                        encoded = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
                        nextByte = 1
                        encoded[0].toInt() and 255
                    }
                }
                if (!base64 || byte !in ASCII_WHITESPACE) return byte
            }
            return -1
        }
    }

    private val ASCII_WHITESPACE = setOf(9, 10, 12, 13, 32)
}
