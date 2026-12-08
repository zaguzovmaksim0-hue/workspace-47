package dev.junta.firmamobile.ui.offlineverification

/** Bounded routing only; XML parsing and signature checks belong to XsigVerifier. */
internal object OfflineXmlPrefix {
    private const val MAX_PREFIX = 4096
    private const val XML_TAB = 9
    private const val XML_LINE_FEED = 10
    private const val XML_CARRIAGE_RETURN = 13
    private const val XML_SPACE = 32
    private val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun matches(bytes: ByteArray): Boolean {
        var index = if (bytes.size >= utf8Bom.size && utf8Bom.indices.all { bytes[it] == utf8Bom[it] }) {
            utf8Bom.size
        } else {
            0
        }
        val end = minOf(bytes.size, MAX_PREFIX)
        while (index < end && isXmlWhitespace(bytes[index])) index++
        return index < end && bytes[index] == '<'.code.toByte()
    }

    private fun isXmlWhitespace(value: Byte): Boolean = when (value.toInt()) {
        XML_TAB, XML_LINE_FEED, XML_CARRIAGE_RETURN, XML_SPACE -> true
        else -> false
    }
}
