package dev.junta.firmamobile.verification

import kotlin.random.Random
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCmsPrefixTest {
    @Test
    fun rejectsEmptyShortAndNonSequencePrefixes() {
        assertFalse(OfflineCmsPrefix.isSignedData(ByteArray(0)))
        assertFalse(OfflineCmsPrefix.isSignedData(byteArrayOf(SEQUENCE)))
        assertFalse(OfflineCmsPrefix.isSignedData(byteArrayOf(0x31, 0x0b) + SIGNED_DATA_OID))
        assertFalse(OfflineCmsPrefix.isSignedData("%PDF-1.7\n".toByteArray(Charsets.US_ASCII)))
        assertFalse(OfflineCmsPrefix.isSignedData(byteArrayOf(SEQUENCE, 0x0b) + SIGNED_DATA_OID.dropLast(1)))
    }

    @Test
    fun acceptsShortIndefiniteAndBoundedLongLengthHeaders() {
        assertTrue(OfflineCmsPrefix.isSignedData(byteArrayOf(SEQUENCE, 0x0b) + SIGNED_DATA_OID))
        assertTrue(OfflineCmsPrefix.isSignedData(byteArrayOf(SEQUENCE, 0x7f) + SIGNED_DATA_OID))
        assertTrue(OfflineCmsPrefix.isSignedData(byteArrayOf(SEQUENCE, INDEFINITE_LENGTH) + SIGNED_DATA_OID))
        for (lengthBytes in 1..MAX_LENGTH_BYTES) {
            val header = byteArrayOf(SEQUENCE, (0x80 + lengthBytes).toByte()) + ByteArray(lengthBytes) { 0x10 }
            assertTrue(OfflineCmsPrefix.isSignedData(header + SIGNED_DATA_OID))
            assertFalse(OfflineCmsPrefix.isSignedData(header + SIGNED_DATA_OID.dropLast(1)))
        }
    }

    @Test
    fun rejectsExcessiveLengthOctetCountsAndBitFlippedOid() {
        for (lengthBytes in listOf(5, 6, 126, 127)) {
            val header = byteArrayOf(SEQUENCE, (0x80 + lengthBytes).toByte()) + ByteArray(lengthBytes) { 0x01 }
            assertFalse(OfflineCmsPrefix.isSignedData(header + SIGNED_DATA_OID))
        }
        for (index in SIGNED_DATA_OID.indices) {
            val mutated = SIGNED_DATA_OID.copyOf()
            mutated[index] = (mutated[index].toInt() xor 0x01).toByte()
            assertFalse(OfflineCmsPrefix.isSignedData(byteArrayOf(SEQUENCE, 0x82.toByte(), 0x01, 0x00) + mutated))
        }
    }

    @Test
    fun recognizesAttachedCmsContainingEmbeddedPdfMagicInPrefix() {
        val pdfTail = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".toByteArray(Charsets.US_ASCII)
        val cmsPrefix = byteArrayOf(SEQUENCE, 0x82.toByte(), 0x02, 0x40) + SIGNED_DATA_OID + pdfTail
        assertTrue(OfflineCmsPrefix.isSignedData(cmsPrefix))
        assertFalse(OfflineCmsPrefix.isSignedData(pdfTail + SIGNED_DATA_OID))
    }

    @Test
    fun seededPropertyMatchesReferenceAcrossLengthFormsAndMutations() {
        val random = Random(SEED)
        repeat(SAMPLES) {
            val firstByte = if (random.nextInt(5) == 0) random.nextInt(256).toByte() else SEQUENCE
            val secondByte = when (random.nextInt(5)) {
                0 -> random.nextInt(0x00, 0x80).toByte()
                1 -> INDEFINITE_LENGTH
                2 -> (0x81 + random.nextInt(MAX_LENGTH_BYTES)).toByte()
                3 -> (0x85 + random.nextInt(0x7b)).toByte()
                else -> random.nextInt(256).toByte()
            }
            val lengthOctet = secondByte.toInt() and BYTE_MASK
            val declaredLengthBytes = if (lengthOctet <= 0x80) 0 else lengthOctet - 0x80
            val lengthPayload = random.nextBytes(declaredLengthBytes.coerceAtMost(8))
            val oidPayload = when (random.nextInt(4)) {
                0 -> SIGNED_DATA_OID
                1 -> SIGNED_DATA_OID.copyOf(random.nextInt(SIGNED_DATA_OID.size))
                2 -> SIGNED_DATA_OID.copyOf().also { copy ->
                    val pos = random.nextInt(copy.size)
                    copy[pos] = (copy[pos].toInt() xor (1 shl random.nextInt(Byte.SIZE_BITS))).toByte()
                }
                else -> random.nextBytes(random.nextInt(0, 20))
            }
            val trailing = if (random.nextBoolean()) "%PDF-1.7".toByteArray(Charsets.US_ASCII) else random.nextBytes(6)
            val candidate = byteArrayOf(firstByte, secondByte) + lengthPayload + oidPayload + trailing
            assertEquals(referenceIsSignedData(candidate), OfflineCmsPrefix.isSignedData(candidate))
        }
    }

    private fun referenceIsSignedData(bytes: ByteArray): Boolean {
        if (bytes.size < 2 || bytes[0] != SEQUENCE) return false
        val len = bytes[1].toInt() and BYTE_MASK
        val extra = if (len <= 0x80) 0 else len - 0x80
        if (extra > MAX_LENGTH_BYTES) return false
        val offset = 2 + extra
        if (bytes.size < offset + SIGNED_DATA_OID.size) return false
        return bytes.copyOfRange(offset, offset + SIGNED_DATA_OID.size).contentEquals(SIGNED_DATA_OID)
    }

    private companion object {
        const val SEED = 13027
        const val SAMPLES = 400
        const val SEQUENCE: Byte = 0x30
        const val INDEFINITE_LENGTH: Byte = 0x80.toByte()
        const val MAX_LENGTH_BYTES = 4
        const val BYTE_MASK = 0xff
        val SIGNED_DATA_OID: ByteArray = PKCSObjectIdentifiers.signedData.encoded
    }
}
