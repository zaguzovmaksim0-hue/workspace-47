package dev.junta.firmamobile.certificate.dnie

/** Strict definite length, single-tag TLVs only. Never recurses into untrusted data. */
internal class DnieTlv(private val input: ByteArray) {
    var offset: Int = 0
        private set

    val left: Int get() = input.size - offset

    fun nextIs(tag: Int): Boolean = left > 0 && input[offset].unsigned() == tag

    fun take(tag: Int): ByteArray {
        expectDnie(nextIs(tag))
        offset++
        val length = when (val first = octet()) {
            in 0 until LONG -> first
            LONG + 1 -> octet().also { expectDnie(it >= LONG) }
            LONG + 2 -> ((octet() shl Byte.SIZE_BITS) or octet()).also { expectDnie(it > MAX_BYTE) }
            else -> throw DnieFailure()
        }
        expectDnie(length <= left)
        return input.copyOfRange(offset, offset + length).also { offset += length }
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
