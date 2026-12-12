package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.hasParameterControl
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.invalid
import dev.junta.firmamobile.certificate.BoundedClearingAccumulator
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Percent-decode once; unlike a form decoder, preserve literal + in Base64 carriers. */
internal object AfirmaUriComponent {
    private const val MIN_ASCII = 0x20
    private const val MAX_ASCII = 0x7e
    private const val MAX_UTF8_PER_CHAR = 3
    private const val HEX_RADIX = 16
    private const val PERCENT_ESCAPE_CHARS = 3

    fun decodeComponent(value: String, name: String = "", allowControls: Boolean = false): String {
        if (value.none { it == '%' || it.code !in MIN_ASCII..MAX_ASCII }) return value
        val content = percentDecodedBytes(value)
        return try {
            val decoded = decodeUtf8(content)
            if (!allowControls && hasParameterControl(name, decoded)) invalid("parameter_control")
            decoded
        } finally { content.fill(0) }
    }

    private fun percentDecodedBytes(value: String): ByteArray {
        val bytes = BoundedClearingAccumulator(Math.multiplyExact(value.length, MAX_UTF8_PER_CHAR))
        val single = ByteArray(1)
        var index = 0
        return try {
            while (index < value.length) {
                if (value[index] == '%') {
                    single[0] = percentByte(value, index).toByte()
                    bytes.write(single, 0, 1)
                    index += PERCENT_ESCAPE_CHARS
                } else {
                    val end = nextPercent(value, index)
                    appendUtf8(bytes, value.substring(index, end))
                    index = end
                }
            }
            bytes.toByteArray()
        } finally {
            single.fill(0)
            bytes.clear()
        }
    }

    private fun appendUtf8(bytes: BoundedClearingAccumulator, text: String) {
        val chunk = text.toByteArray(Charsets.UTF_8)
        try { bytes.write(chunk, 0, chunk.size) } finally { chunk.fill(0) }
    }

    private fun nextPercent(value: String, index: Int): Int {
        val next = value.indexOf('%', index)
        return if (next < 0) value.length else next
    }

    private fun percentByte(value: String, index: Int): Int {
        if (index + 2 >= value.length) invalid("malformed_percent")
        val first = value[index + 1].digitToIntOrNull(HEX_RADIX) ?: invalid("malformed_percent")
        val second = value[index + 2].digitToIntOrNull(HEX_RADIX) ?: invalid("malformed_percent")
        return first * HEX_RADIX + second
    }

    fun decodeUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
}
