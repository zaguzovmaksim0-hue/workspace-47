package dev.junta.firmamobile.signing.share

internal object ShareSignContentSniffer {
    private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)
    private val XML_DOCTYPE = "<!doctype".toByteArray(Charsets.US_ASCII)
    private val XML_ENTITY = "<!entity".toByteArray(Charsets.US_ASCII)
    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val ASCII_WHITESPACE = setOf(
        ' '.code.toByte(),
        '\t'.code.toByte(),
        '\r'.code.toByte(),
        '\n'.code.toByte(),
    )
    private const val BYTE_LT = '<'.code.toByte()
    private const val BYTE_NUL = 0.toByte()
    private const val ASCII_UPPER_A = 'A'.code
    private const val ASCII_UPPER_Z = 'Z'.code
    private const val ASCII_CASE_DELTA = 32

    fun sniff(bytes: ByteArray, declaredMimeType: String?): ShareSignContentFormat? {
        val normalized = ShareSignPolicy.normalizeMimeType(declaredMimeType)
        return when {
            normalized == ShareSignPolicy.MIME_PDF && isPdfMagic(bytes) -> ShareSignContentFormat.PDF
            normalized in ShareSignPolicy.XML_MIME_TYPES && isSafeXml(bytes) -> ShareSignContentFormat.XML
            else -> null
        }
    }

    fun isPdfMagic(bytes: ByteArray): Boolean =
        bytes.size >= PDF_MAGIC.size && PDF_MAGIC.indices.all { bytes[it] == PDF_MAGIC[it] }

    fun isSafeXml(bytes: ByteArray): Boolean {
        val start = skipBomAndWhitespace(bytes)
        val hasOpeningTag = start < bytes.size - 1 && bytes[start] == BYTE_LT
        val hasNoNull = bytes.none { it == BYTE_NUL }
        val hasNoExternalDecl = !containsAsciiIgnoreCase(bytes, XML_DOCTYPE) &&
            !containsAsciiIgnoreCase(bytes, XML_ENTITY)
        return hasOpeningTag && hasNoNull && hasNoExternalDecl
    }

    private fun skipBomAndWhitespace(bytes: ByteArray): Int {
        val hasBom = bytes.size >= UTF8_BOM.size && UTF8_BOM.indices.all { bytes[it] == UTF8_BOM[it] }
        var index = if (hasBom) UTF8_BOM.size else 0
        while (index < bytes.size && bytes[index] in ASCII_WHITESPACE) {
            index += 1
        }
        return index
    }

    private fun containsAsciiIgnoreCase(haystack: ByteArray, needle: ByteArray): Boolean {
        val limit = haystack.size - needle.size
        var offset = 0
        while (offset <= limit) {
            if (matchesAsciiIgnoreCase(haystack, offset, needle)) return true
            offset += 1
        }
        return false
    }

    private fun matchesAsciiIgnoreCase(haystack: ByteArray, offset: Int, needle: ByteArray): Boolean {
        for (idx in needle.indices) {
            val raw = haystack[offset + idx].toInt()
            val folded = if (raw in ASCII_UPPER_A..ASCII_UPPER_Z) raw + ASCII_CASE_DELTA else raw
            if (folded != needle[idx].toInt()) return false
        }
        return true
    }
}
