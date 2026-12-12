package dev.junta.firmamobile.certificate.dnie

/** DNIe native SELECT FCI: optional DF name, then descriptor, file ID, size and access attributes. */
internal object DnieFci {
    private const val FCI = 0x6f
    private const val NAME = 0x84
    private const val PROPRIETARY = 0x85
    private const val DIRECTORY = 0x38
    private const val TRANSPARENT = 0x24
    private const val ATTRIBUTES = 10
    private const val SIZE_HIGH = 3
    private const val SIZE_LOW = 4

    fun size(fci: ByteArray, expected: Int, directory: Boolean): Int {
        val fields = DnieTlv(DnieTlv(fci).only(FCI))
        if (directory && fields.nextIs(NAME)) fields.take(NAME).fill(0)
        val data = fields.only(PROPRIETARY)
        expectDnie(data.size == ATTRIBUTES)
        expectDnie(data[0].unsigned() == if (directory) DIRECTORY else TRANSPARENT)
        val id = (data[1].unsigned() shl Byte.SIZE_BITS) or data[2].unsigned()
        expectDnie(id == expected)
        return (data[SIZE_HIGH].unsigned() shl Byte.SIZE_BITS) or data[SIZE_LOW].unsigned()
    }
}
