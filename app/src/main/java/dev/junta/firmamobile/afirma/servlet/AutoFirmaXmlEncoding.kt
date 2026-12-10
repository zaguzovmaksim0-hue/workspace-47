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
        val sniff = XmlPrefixSniffer.sniff(bytes, physical) ?: return null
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
        val declared = XmlPrefixSniffer.sniff(bytes, physical)?.let(::declaredEncoding)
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
        val requested = declaredCharset(physical, declared)
        if (physical != null && physical != requested) reject()
        if (physical == null && isUtf16(requested)) reject()
        return requested
    }

    private fun declaredCharset(physical: Charset?, declared: String): Charset =
        when (declared.uppercase(java.util.Locale.ROOT)) {
            "UTF-8" -> Charsets.UTF_8
            "ISO-8859-1" -> Charsets.ISO_8859_1
            "US-ASCII" -> Charsets.US_ASCII
            "UTF-16" -> physical?.takeIf(::isUtf16) ?: reject()
            "UTF-16LE" -> Charsets.UTF_16LE
            "UTF-16BE" -> Charsets.UTF_16BE
            else -> reject()
        }

    private const val EBCDIC_OPEN = 0x4c
    private const val EBCDIC_QUESTION = 0x6f
    private const val EBCDIC_X = 0xa7
    private const val EBCDIC_M = 0x94

    // XML 1.0 autodetection signatures for unsupported UCS-4 byte orders and EBCDIC.
    private val unsupportedSignatures = listOf(
        intArrayOf(0, 0, BOM_FE, BOM_FF), intArrayOf(BOM_FF, BOM_FE, 0, 0),
        intArrayOf(0, 0, BOM_FF, BOM_FE), intArrayOf(BOM_FE, BOM_FF, 0, 0),
        intArrayOf(0, 0, 0, XML_OPEN), intArrayOf(XML_OPEN, 0, 0, 0),
        intArrayOf(0, 0, XML_OPEN, 0), intArrayOf(0, XML_OPEN, 0, 0),
        intArrayOf(EBCDIC_OPEN, EBCDIC_QUESTION, EBCDIC_X, EBCDIC_M),
    )

    private fun physicalEncoding(bytes: ByteArray): Charset? {
        if (unsupportedSignatures.any { bytes.startsWithBytes(it) }) reject()
        return when {
            bytes.startsWithBytes(utf8Bom) -> Charsets.UTF_8
            bytes.startsWithBytes(utf16LeBom) -> Charsets.UTF_16LE
            bytes.startsWithBytes(utf16BeBom) -> Charsets.UTF_16BE
            bytes.size >= 2 && bytes[0] == 0.toByte() && xmlStart(bytes[1]) -> Charsets.UTF_16BE
            bytes.size >= 2 && bytes[1] == 0.toByte() && xmlStart(bytes[0]) -> Charsets.UTF_16LE
            else -> null
        }
    }

    private fun xmlStart(byte: Byte): Boolean = byte.toInt().toChar() in "< \t\r\n"

    private fun reject(): Nothing = throw AutoFirmaFormatResolver.Rejected(AutoFirmaFormatResolver.Failure.UNSAFE_XML)
}

private object XmlPrefixSniffer {
    private const val SNIFF_BYTES = 4_096
    private const val UTF16_HIGH_SHIFT = 8
    private const val EVEN_BYTE_MASK = -2

    fun sniff(bytes: ByteArray, physical: Charset?): String? =
        if (physical != null && isUtf16(physical)) {
            sniffUtf16(bytes, physical)
        } else {
            sniffAscii(bytes, physical)
        }

    private fun sniffUtf16(bytes: ByteArray, charset: Charset): String? {
        val littleEndian = charset == Charsets.UTF_16LE
        val bom = if (littleEndian) utf16LeBom else utf16BeBom
        var pos = if (bytes.startsWithBytes(bom)) bom.size else 0
        while (pos + 1 < bytes.size && isAsciiWhitespace(utf16Unit(bytes, pos, littleEndian))) {
            pos += 2
        }
        val available = (bytes.size - pos) and EVEN_BYTE_MASK
        return if (pos + 1 < bytes.size && utf16Unit(bytes, pos, littleEndian) == XML_OPEN) {
            String(bytes, pos, minOf(available, SNIFF_BYTES), charset)
        } else {
            null
        }
    }

    private fun sniffAscii(bytes: ByteArray, physical: Charset?): String? {
        var pos = if (physical == Charsets.UTF_8) utf8Bom.size else 0
        while (pos < bytes.size && isAsciiWhitespace(bytes[pos].toInt() and BYTE_MASK)) {
            pos++
        }
        return if (pos < bytes.size && (bytes[pos].toInt() and BYTE_MASK) == XML_OPEN) {
            String(bytes, pos, minOf(bytes.size - pos, SNIFF_BYTES), Charsets.ISO_8859_1)
        } else {
            null
        }
    }

    private fun utf16Unit(bytes: ByteArray, pos: Int, littleEndian: Boolean): Int {
        val hi = bytes[if (littleEndian) pos + 1 else pos].toInt() and BYTE_MASK
        val lo = bytes[if (littleEndian) pos else pos + 1].toInt() and BYTE_MASK
        return (hi shl UTF16_HIGH_SHIFT) or lo
    }

    private fun isAsciiWhitespace(code: Int): Boolean =
        code == ' '.code || code == '\t'.code || code == '\r'.code || code == '\n'.code
}

private const val BYTE_MASK = 0xff
private const val BOM_FE = 0xfe
private const val BOM_FF = 0xff
private const val UTF8_BOM_FIRST = 0xef
private const val UTF8_BOM_SECOND = 0xbb
private const val UTF8_BOM_THIRD = 0xbf
private const val XML_OPEN = '<'.code

private val utf8Bom = intArrayOf(UTF8_BOM_FIRST, UTF8_BOM_SECOND, UTF8_BOM_THIRD)
private val utf16LeBom = intArrayOf(BOM_FF, BOM_FE)
private val utf16BeBom = intArrayOf(BOM_FE, BOM_FF)

private fun ByteArray.startsWithBytes(prefix: IntArray): Boolean =
    size >= prefix.size && prefix.indices.all { this[it].toInt() and BYTE_MASK == prefix[it] }

private fun isUtf16(charset: Charset): Boolean =
    charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE
