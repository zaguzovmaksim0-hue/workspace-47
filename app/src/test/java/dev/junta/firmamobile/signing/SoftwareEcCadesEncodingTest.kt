package dev.junta.firmamobile.signing

import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class SoftwareEcCadesEncodingTest {
    @Test
    fun failureCarriesExactSoftwareEcCadesErrorForEveryEnumEntry() {
        SoftwareEcCadesError.entries.forEach { expected ->
            val failure = SoftwareEcCadesFailure(expected)
            assertEquals(expected, failure.error)
        }
    }

    @Test
    fun ownTracksBuffersAndCloseZerosRemainingOwnedArraysOnce() {
        val buffers = SoftwareEcCadesBuffers()
        val first = byteArrayOf(1, 2, 3, 4)
        val second = byteArrayOf(9, 8, 7)

        assertSame(first, buffers.own(first))
        assertSame(second, buffers.own(second))

        buffers.close()
        assertArrayEquals(ByteArray(4), first)
        assertArrayEquals(ByteArray(3), second)

        first.fill(5)
        buffers.close()
        assertArrayEquals(byteArrayOf(5, 5, 5, 5), first)
    }

    @Test
    fun releasePreservesReleasedArrayAndRejectsUnownedCopyOrDoubleRelease() {
        val kept = byteArrayOf(11, 22, 33)
        val released = byteArrayOf(44, 55, 66)
        val identicalCopy = released.copyOf()

        SoftwareEcCadesBuffers().use { buffers ->
            buffers.own(kept)
            buffers.own(released)

            assertThrows(IllegalStateException::class.java) {
                buffers.release(identicalCopy)
            }
            assertSame(released, buffers.release(released))
            assertThrows(IllegalStateException::class.java) {
                buffers.release(released)
            }
        }

        assertArrayEquals(ByteArray(3), kept)
        assertArrayEquals(byteArrayOf(44, 55, 66), released)
        assertArrayEquals(byteArrayOf(44, 55, 66), identicalCopy)
    }

    @Test
    fun encodeMatchesDerAtExactLimitAndOwnsReturnedBuffer() {
        val asn1 = DERSequence(
            arrayOf<ASN1Encodable>(
                ASN1Integer(42L),
                DEROctetString(byteArrayOf(10, 20, 30, 40)),
            ),
        )
        val expectedDer = asn1.getEncoded(ASN1Encoding.DER)

        lateinit var ownedEncoded: ByteArray
        lateinit var releasedEncoded: ByteArray
        SoftwareEcCadesBuffers().use { buffers ->
            ownedEncoded = buffers.encode(asn1, expectedDer.size, SoftwareEcCadesError.OUTPUT_TOO_LARGE)
            assertArrayEquals(expectedDer, ownedEncoded)

            releasedEncoded = buffers.release(
                buffers.encode(asn1, expectedDer.size + 16, SoftwareEcCadesError.OUTPUT_TOO_LARGE),
            )
            assertArrayEquals(expectedDer, releasedEncoded)
        }

        assertArrayEquals(ByteArray(expectedDer.size), ownedEncoded)
        assertArrayEquals(expectedDer, releasedEncoded)
    }

    @Test
    fun encodeThrowsConfiguredFailureOnOverflowWhileKeepingPriorOwnedBuffersZeroedOnClose() {
        val payload = DEROctetString(ByteArray(12) { (it + 1).toByte() })
        val exactSize = payload.getEncoded(ASN1Encoding.DER).size
        val priorOwned = byteArrayOf(7, 7, 7, 7)

        val caught = assertThrows(SoftwareEcCadesFailure::class.java) {
            SoftwareEcCadesBuffers().use { buffers ->
                buffers.own(priorOwned)
                buffers.encode(payload, exactSize - 1, SoftwareEcCadesError.SIGNED_ATTRIBUTES_TOO_LARGE)
            }
        }
        assertEquals(SoftwareEcCadesError.SIGNED_ATTRIBUTES_TOO_LARGE, caught.error)
        assertArrayEquals(ByteArray(4), priorOwned)

        val zeroLimitFailure = assertThrows(SoftwareEcCadesFailure::class.java) {
            SoftwareEcCadesBuffers().use { buffers ->
                buffers.encode(payload, 0, SoftwareEcCadesError.CERTIFICATE_TOO_LARGE)
            }
        }
        assertEquals(SoftwareEcCadesError.CERTIFICATE_TOO_LARGE, zeroLimitFailure.error)
    }

    @Test
    fun seededPropertyVerifiesDerBoundsAndOwnershipZeroingInvariants() {
        val random = Random(13028)
        val errors = SoftwareEcCadesError.entries

        repeat(50) { trial ->
            val asn1 = randomAsn1(random)
            val expectedDer = asn1.toASN1Primitive().getEncoded(ASN1Encoding.DER)
            val error = errors[trial % errors.size]
            val keptBuffers = mutableListOf<ByteArray>()
            val releasedPairs = mutableListOf<Pair<ByteArray, ByteArray>>()

            SoftwareEcCadesBuffers().use { buffers ->
                val encoded = buffers.encode(asn1, expectedDer.size, error)
                assertArrayEquals(expectedDer, encoded)
                if (random.nextBoolean()) {
                    buffers.release(encoded)
                    releasedPairs += encoded to expectedDer.copyOf()
                } else {
                    keptBuffers += encoded
                }

                val overflowLimit = random.nextInt(0, expectedDer.size)
                val failure = assertThrows(SoftwareEcCadesFailure::class.java) {
                    buffers.encode(asn1, overflowLimit, error)
                }
                assertEquals(error, failure.error)

                val extraCount = random.nextInt(1, 6)
                repeat(extraCount) {
                    val raw = ByteArray(random.nextInt(1, 24)) { (random.nextInt(1, 255)).toByte() }
                    val snapshot = raw.copyOf()
                    buffers.own(raw)
                    if (random.nextBoolean()) {
                        buffers.release(raw)
                        releasedPairs += raw to snapshot
                    } else {
                        keptBuffers += raw
                    }
                }
            }

            keptBuffers.forEach { buffer ->
                assertArrayEquals(ByteArray(buffer.size), buffer)
            }
            releasedPairs.forEach { (buffer, snapshot) ->
                assertArrayEquals(snapshot, buffer)
            }
        }
    }

    private fun randomAsn1(random: Random): ASN1Encodable = when (random.nextInt(3)) {
        0 -> DEROctetString(ByteArray(random.nextInt(0, 40)) { random.nextInt(256).toByte() })
        1 -> ASN1Integer(random.nextLong(0L, 1_000_000L))
        else -> {
            val items = Array<ASN1Encodable>(random.nextInt(1, 5)) { idx ->
                if (idx % 2 == 0) {
                    ASN1Integer(random.nextLong(0L, 10_000L))
                } else {
                    DEROctetString(ByteArray(random.nextInt(0, 16)) { random.nextInt(256).toByte() })
                }
            }
            DERSequence(items)
        }
    }
}
