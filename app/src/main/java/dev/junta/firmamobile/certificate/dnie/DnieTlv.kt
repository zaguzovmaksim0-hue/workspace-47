package dev.junta.firmamobile.certificate.dnie

/** Strict definite length, single-tag TLVs only. Never recurses into untrusted data. */
internal class DnieTlv private constructor(private val input: ByteArray, start: Int, private val limit: Int) {
    constructor(input: ByteArray) : this(input, 0, input.size)

    var offset: Int = start
        private set

    val left: Int get() = limit - offset

    fun nextIs(tag: Int): Boolean = left > 0 && input[offset].unsigned() == tag

    fun peek(): Int {
        expectDnie(left > 0)
        return input[offset].unsigned()
    }

    /** Advance without materializing a value such as the CDF holder or certificate serial. */
    fun skip(tag: Int): Int {
        expectDnie(nextIs(tag))
        offset++
        val length = when (val first = octet()) {
            in 0 until LONG -> first
            LONG + 1 -> octet().also { expectDnie(it >= LONG) }
            LONG + 2 -> ((octet() shl Byte.SIZE_BITS) or octet()).also { expectDnie(it > MAX_BYTE) }
            else -> throw DnieFailure()
        }
        expectDnie(length <= left)
        offset += length
        return length
    }

    fun nested(tag: Int): DnieTlv {
        val length = skip(tag)
        return DnieTlv(input, offset - length, offset)
    }

    fun take(tag: Int): ByteArray {
        val length = skip(tag)
        return input.copyOfRange(offset - length, offset)
    }

    fun only(tag: Int): ByteArray = take(tag).also { expectDnie(left == 0) }

    private fun octet(): Int {
        expectDnie(left > 0)
        return input[offset++].unsigned()
    }

    companion object {
        private const val LONG = 0x80
        private const val MAX_BYTE = 0xff

        fun encode(tag: Int, value: ByteArray): ByteArray {
            expectDnie(value.size <= MAX_BYTE)
            val len = if (value.size < LONG) byteArrayOf() else byteArrayOf((LONG + 1).toByte())
            return byteArrayOf(tag.toByte()) + len + value.size.toByte() + value
        }
    }
}

private const val BYTE_MASK = 0xff
internal fun Byte.unsigned(): Int = toInt() and BYTE_MASK
