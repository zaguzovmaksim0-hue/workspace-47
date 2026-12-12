package dev.junta.firmamobile.certificate.dnie

/**
 * Explicit PACEInfo only. No version guess from the card artwork, UID or ATR.
 * Profile: Spanish CTT jmulticard DnieNfc + CardAccess, ICAO Doc 9303-11 §9.5 and G.1.
 */
internal object DnieProfile {
    const val MAX_ACCESS_BYTES = 1024
    private const val SET = 0x31
    private const val SEQUENCE = 0x30
    private const val OID = 0x06
    private const val INTEGER = 0x02

    @Suppress("MagicNumber") // OID 0.4.0.127.0.7.2.2.4.2.2, without DER type or length.
    val mechanism: ByteArray get() = byteArrayOf(0x04, 0x00, 0x7f, 0x00, 0x07, 0x02, 0x02, 0x04, 0x02, 0x02)

    fun verify(cardAccess: ByteArray) {
        expectDnie(cardAccess.size <= MAX_ACCESS_BYTES)
        val infos = DnieTlv(DnieTlv(cardAccess).only(SET))
        var found = false
        while (infos.left != 0) {
            val info = DnieTlv(infos.take(SEQUENCE))
            val oid = info.take(OID)
            expectDnie(oid.isNotEmpty() && info.left > 0)
            if (oid.contentEquals(mechanism)) {
                expectDnie(!found)
                expectDnie(info.take(INTEGER).contentEquals(byteArrayOf(2)), DnieFailure.Reason.UNSUPPORTED_PROFILE)
                expectDnie(info.only(INTEGER).contentEquals(byteArrayOf(0x0d)), DnieFailure.Reason.UNSUPPORTED_PROFILE)
                found = true
            }
        }
        expectDnie(found, DnieFailure.Reason.UNSUPPORTED_PROFILE)
    }
}
