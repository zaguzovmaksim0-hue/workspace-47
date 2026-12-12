package dev.junta.firmamobile.certificate.dnie

/** ICAO Doc 9303-10, EF.CardAccess: SFI 1C at MF. Read exactly the declared SET, never data groups. */
internal object DnieCardAccess {
    private const val PREFIX = 4
    private const val SFI = 0x9c
    private const val READ_BINARY = 0xb0
    private const val SET = 0x31
    private const val SHORT_LIMIT = 0x80
    private const val CHUNK = 224

    fun verify(link: DnieLink) {
        val prefix = fragment(link, 0, PREFIX)
        expectDnie(prefix.first().unsigned() == SET, DnieFailure.Reason.UNSUPPORTED_PROFILE)
        val length = when (val count = prefix[1].unsigned()) {
            in 0 until SHORT_LIMIT -> 2 + count
            SHORT_LIMIT + 1 -> PREFIX - 1 + prefix[2].unsigned()
            SHORT_LIMIT + 2 -> PREFIX + (prefix[2].unsigned() shl Byte.SIZE_BITS) + prefix.last().unsigned()
            else -> throw DnieFailure()
        }
        expectDnie(length in PREFIX..DnieProfile.MAX_ACCESS_BYTES)
        val contents = prefix.copyOf(length)
        var offset = PREFIX
        while (offset < length) {
            val n = minOf(CHUNK, length - offset)
            fragment(link, offset, n).copyInto(contents, offset)
            offset += n
        }
        DnieProfile.verify(contents)
    }

    private fun fragment(link: DnieLink, offset: Int, count: Int): ByteArray {
        val p1 = if (offset == 0) SFI else offset ushr Byte.SIZE_BITS
        val request = byteArrayOf(0, READ_BINARY.toByte(), p1.toByte(), offset.toByte(), count.toByte())
        return link.exchange(request, DnieFailure.Reason.UNSUPPORTED_PROFILE).also {
            expectDnie(it.size == count)
        }
    }
}
