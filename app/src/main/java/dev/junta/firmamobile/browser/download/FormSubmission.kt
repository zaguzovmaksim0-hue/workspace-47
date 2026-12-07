package dev.junta.firmamobile.browser.download

import java.io.ByteArrayOutputStream
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CharsetEncoder
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal sealed interface FormEntry {
    val name: String
    class Text(override val name: String, val value: String) : FormEntry
    /** An empty file control; a control holding a selected file is never replayed. */
    class EmptyFile(override val name: String) : FormEntry
}

/** The encoded body of the POST that produced a download, rebuilt from the
 * form fields the page submitted. Never a data class: fields may hold session tokens. */
internal class FormSubmission private constructor(val contentType: String, private var bytes: ByteArray?) : AutoCloseable {
    val size: Int get() = bytes?.size ?: 0
    fun body(): ByteArray = checkNotNull(bytes) { "Form body discarded" }.copyOf()
    override fun close() { bytes?.fill(0); bytes = null }

    sealed interface Lookup {
        class Found(val submission: FormSubmission) : Lookup
        /** The page selected a file to upload; resending it is not supported. */
        object HasFiles : Lookup
        object Missing : Lookup
    }

    companion object {
        const val MAX_BODY = 2 * 1024 * 1024
        private const val MAX_ENTRIES = 4096
        private const val ASCII_LIMIT = 128
        private const val HEX_DIGITS = "0123456789ABCDEF"
        private const val HEX_SHIFT = 4
        private const val NIBBLE = 15
        private val random = SecureRandom()

        /** [json] is the page helper's description of the last submitted form. */
        fun fromPageRecord(json: String?, action: String): Lookup {
            if (json.isNullOrEmpty() || json.length > MAX_BODY * 3) return Lookup.Missing
            return try {
                val record = JSONObject(json)
                if (!DownloadRequestEvidence.sameRequest(record.getString("action"), action)) return Lookup.Missing
                if (record.optBoolean("files")) return Lookup.HasFiles
                val list = record.getJSONArray("entries")
                if (list.length() > MAX_ENTRIES) return Lookup.Missing
                val entries = (0 until list.length()).map { index ->
                    val item: JSONArray = list.getJSONArray(index)
                    if (item.optString(2) == "file") FormEntry.EmptyFile(item.getString(0))
                    else FormEntry.Text(item.getString(0), item.getString(1))
                }
                encode(record.optString("enctype"), record.optString("charset"), entries)
                    ?.let { Lookup.Found(it) } ?: Lookup.Missing
            } catch (_: Exception) { Lookup.Missing }
        }

        fun encode(enctype: String?, charsetName: String?, entries: List<FormEntry>): FormSubmission? {
            // Bound input before normalization as well as output during encoding.
            if (entries.size > MAX_ENTRIES || entries.sumOf(::sourceUnits) > MAX_BODY) return null
            val charset = charset(charsetName)
            val normalized = entries.map {
                when (it) {
                    is FormEntry.Text -> FormEntry.Text(newlines(it.name), newlines(it.value))
                    is FormEntry.EmptyFile -> FormEntry.EmptyFile(newlines(it.name))
                }
            }
            val out = BoundedOutput()
            return try {
                val type = when (enctype?.lowercase(Locale.ROOT)) {
                    "multipart/form-data" -> multipart(normalized, charset, out)
                    "text/plain" -> {
                        normalized.forEach { entry ->
                            encodeText(entry.name, charset, out::write); out.write('='.code)
                            encodeText((entry as? FormEntry.Text)?.value.orEmpty(), charset, out::write)
                            out.write("\r\n".toByteArray())
                        }
                        "text/plain;charset=" + charset.name()
                    }
                    else -> {
                        normalized.forEachIndexed { index, entry ->
                            if (index > 0) out.write("&".toByteArray())
                            urlEncode(entry.name, charset, out); out.write('='.code)
                            urlEncode((entry as? FormEntry.Text)?.value.orEmpty(), charset, out)
                        }
                        "application/x-www-form-urlencoded"
                    }
                }
                FormSubmission(type, out.toByteArray())
            } catch (_: TooLarge) {
                null
            } finally {
                out.discard()
            }
        }

        private fun sourceUnits(entry: FormEntry): Long =
            entry.name.length.toLong() + ((entry as? FormEntry.Text)?.value?.length ?: 0)

        /** Browsers submit ISO-8859-1 labelled pages as windows-1252 and never as UTF-16. */
        private fun charset(name: String?): Charset {
            val label = name?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (label.isEmpty() || label.startsWith("utf-16")) return Charsets.UTF_8
            val mapped = if (label in setOf("iso-8859-1", "iso8859-1", "latin1", "l1", "us-ascii", "ascii")) "windows-1252" else label
            return runCatching { Charset.forName(mapped) }.getOrDefault(Charsets.UTF_8)
        }

        private fun newlines(value: String) = value.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\r\n")

        /** Characters the form charset cannot represent become HTML numeric references, as in browsers. */
        private fun encodeText(value: String, charset: Charset, emit: (Int) -> Unit) {
            val encoder = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val directAscii = charset == Charsets.UTF_8 || charset.name() == "windows-1252"
            var index = 0
            while (index < value.length) {
                val point = value.codePointAt(index)
                if (directAscii && point < ASCII_LIMIT) {
                    emit(point)
                } else {
                    emitEncoded(point, encoder, emit)
                }
                index += Character.charCount(point)
            }
        }

        private fun emitEncoded(point: Int, encoder: CharsetEncoder, emit: (Int) -> Unit) {
            val chars = String(Character.toChars(point))
            if (encoder.canEncode(chars)) {
                val buffer = encoder.encode(CharBuffer.wrap(chars))
                while (buffer.hasRemaining()) emit(buffer.get().toUByte().toInt())
            } else {
                "&#$point;".forEach { emit(it.code) }
            }
        }

        private fun urlEncode(value: String, charset: Charset, out: BoundedOutput) {
            encodeText(value, charset) { byte ->
                val char = byte.toChar()
                when {
                    char == ' ' -> out.write('+'.code)
                    char in '0'..'9' || char in 'a'..'z' || char in 'A'..'Z' || char in "*-._" -> out.write(byte)
                    else -> {
                        out.write('%'.code)
                        out.write(HEX_DIGITS[byte ushr HEX_SHIFT].code)
                        out.write(HEX_DIGITS[byte and NIBBLE].code)
                    }
                }
            }
        }

        private fun multipart(entries: List<FormEntry>, charset: Charset, out: BoundedOutput): String {
            val boundary = "----FirmaMobileFormBoundary" + ByteArray(12).also(random::nextBytes).joinToString("") { "%02x".format(it) }
            fun quoted(name: String) =
                encodeText(name.replace("\r\n", "%0D%0A").replace("\"", "%22"), charset, out::write)
            for (entry in entries) {
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"".toByteArray()); quoted(entry.name)
                when (entry) {
                    is FormEntry.Text -> {
                        out.write("\"\r\n\r\n".toByteArray()); encodeText(entry.value, charset, out::write)
                    }
                    is FormEntry.EmptyFile -> out.write("\"; filename=\"\"\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
                }
                out.write("\r\n".toByteArray())
            }
            out.write("--$boundary--\r\n".toByteArray())
            return "multipart/form-data; boundary=$boundary"
        }
    }

    private class TooLarge : Exception()
    private class BoundedOutput : ByteArrayOutputStream() {
        override fun write(b: Int) {
            checkRoom(1)
            super.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            checkRoom(len)
            super.write(b, off, len)
        }

        private fun checkRoom(length: Int) {
            if (length > MAX_BODY - count) throw TooLarge()
        }

        fun discard() { buf.fill(0); reset() }
    }
}
