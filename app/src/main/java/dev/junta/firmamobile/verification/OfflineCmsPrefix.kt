package dev.junta.firmamobile.verification

/** Routing only: an attached CMS may contain %PDF- inside the initial 1 KiB.
 * Recognize its ContentInfo header before selecting the PDF reader or budget. */
internal object OfflineCmsPrefix {
    private const val SEQUENCE = 0x30
    private const val LONG_LENGTH = 0x80
    private const val MAX_LENGTH_BYTES = 4
    private const val BYTE_MASK = 0xff
    private val signedDataOid = org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers.signedData.encoded

    fun isSignedData(bytes: ByteArray): Boolean {
        if (bytes.size < 2 || bytes[0].toInt() != SEQUENCE) return false
        val length = bytes[1].toInt() and BYTE_MASK
        val lengthBytes = if (length <= LONG_LENGTH) 0 else length - LONG_LENGTH
        if (lengthBytes > MAX_LENGTH_BYTES) return false
        val offset = 2 + lengthBytes
        return bytes.size >= offset + signedDataOid.size &&
            signedDataOid.indices.all { bytes[offset + it] == signedDataOid[it] }
    }
}
