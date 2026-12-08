package dev.junta.firmamobile.afirma.servlet

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** An XML-looking payload must not become CAdES merely because its encoding is unsupported. */
internal object AutoFirmaXmlEncoding {
    private val declaration = Regex("^<\\?xml(?=\\s|\\?>)", RegexOption.IGNORE_CASE)
    private val encoding = Regex("""\bencoding\s*=\s*(['"])([A-Za-z][A-Za-z0-9._-]*)\1""")
    private val encodingWord = Regex("""\bencoding\b""")

    fun hasDeclaration(text: String): Boolean = declaration.containsMatchIn(text.trimStart(' ', '\t', '\r', '\n'))

    fun decodeCandidate(bytes: ByteArray): String? {
        val physical = physicalEncoding(bytes)
        // Latin-1 is a lossless byte view for ASCII-compatible XML declarations.
        val sniff = String(bytes, physical ?: Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (!sniff.startsWith('<')) return null
        val declared = declaredEncoding(sniff)
        val charset = selectEncoding(physical, declared)
        return try {
            charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: CharacterCodingException) {
            reject()
        }
    }

    fun supportsLocalSigning(bytes: ByteArray): Boolean {
        val physical = physicalEncoding(bytes)
        if (physical != null && physical != Charsets.UTF_8) return false
        val sniff = String(bytes, physical ?: Charsets.ISO_8859_1)
        val declared = declaredEncoding(sniff.removePrefix("\uFEFF"))
        return declared == null || declared.equals("UTF-8", ignoreCase = true)
    }

    private fun declaredEncoding(text: String): String? {
        if (!hasDeclaration(text)) return null
        val end = text.indexOf("?>")
        if (end < 0) reject()
        val prolog = text.substring(0, end)
        val match = encoding.find(prolog)
        if (match == null && encodingWord.containsMatchIn(prolog)) reject()
        return match?.groupValues?.get(2)
    }

    private fun selectEncoding(physical: Charset?, declared: String?): Charset {
        if (declared == null) return physical ?: Charsets.UTF_8
        val requested = when (declared.uppercase(java.util.Locale.ROOT)) {
            "UTF-8" -> Charsets.UTF_8
            "ISO-8859-1" -> Charsets.ISO_8859_1
            "US-ASCII" -> Charsets.US_ASCII
            "UTF-16" -> if (physical == Charsets.UTF_16LE || physical == Charsets.UTF_16BE) physical else reject()
            "UTF-16LE" -> Charsets.UTF_16LE
            "UTF-16BE" -> Charsets.UTF_16BE
            else -> reject()
        }
        if (physical != null && physical != requested) reject()
        if (physical == null && (requested == Charsets.UTF_16LE || requested == Charsets.UTF_16BE)) reject()
        return requested
    }

    // XML 1.0 autodetection signatures for unsupported UCS-4 byte orders and EBCDIC.
    private val unsupportedSignatures = listOf(
        intArrayOf(0, 0, 0xfe, 0xff), intArrayOf(0xff, 0xfe, 0, 0),
        intArrayOf(0, 0, 0xff, 0xfe), intArrayOf(0xfe, 0xff, 0, 0),
        intArrayOf(0, 0, 0, 0x3c), intArrayOf(0x3c, 0, 0, 0),
        intArrayOf(0, 0, 0x3c, 0), intArrayOf(0, 0x3c, 0, 0),
        intArrayOf(0x4c, 0x6f, 0xa7, 0x94),
    )

    private fun physicalEncoding(bytes: ByteArray): Charset? {
        if (unsupportedSignatures.any { bytes.startsWithBytes(*it) }) reject()
        return when {
            bytes.startsWithBytes(0xef, 0xbb, 0xbf) -> Charsets.UTF_8
            bytes.startsWithBytes(0xff, 0xfe) -> Charsets.UTF_16LE
            bytes.startsWithBytes(0xfe, 0xff) -> Charsets.UTF_16BE
            bytes.size >= 2 && bytes[0] == 0.toByte() && xmlStart(bytes[1]) -> Charsets.UTF_16BE
            bytes.size >= 2 && bytes[1] == 0.toByte() && xmlStart(bytes[0]) -> Charsets.UTF_16LE
            else -> null
        }
    }

    private fun xmlStart(byte: Byte): Boolean = byte.toInt().toChar() in "< \t\r\n"

    private fun ByteArray.startsWithBytes(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { this[it].toInt() and 0xff == prefix[it] }

    private fun reject(): Nothing = throw AutoFirmaFormatResolver.Rejected(AutoFirmaFormatResolver.Failure.UNSAFE_XML)
}
