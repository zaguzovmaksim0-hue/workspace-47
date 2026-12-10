package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.SoftwareEcCurvePolicy
import dev.junta.firmamobile.signing.ecAlgorithm
import java.math.BigInteger
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeXmlEcdsaEncodingPropertyTest {
    @Test
    fun rsaAlgorithmsPassThroughUnchanged() {
        val random = Random(13038)
        val rsaAlgorithms = listOf(
            SigningAlgorithm.SHA1_WITH_RSA,
            SigningAlgorithm.SHA256_WITH_RSA,
            SigningAlgorithm.SHA384_WITH_RSA,
            SigningAlgorithm.SHA512_WITH_RSA,
        )
        for (algorithm in rsaAlgorithms) {
            for (length in listOf(0, 1, 17, 64, 128, 256)) {
                val payload = random.nextBytes(length)
                assertArrayEquals(payload, NativeXmlEcdsaEncoding.toXml(payload, algorithm))
                assertArrayEquals(payload, NativeXmlEcdsaEncoding.toDer(payload, algorithm))
            }
        }
    }

    @Test
    fun ecdsaDerAndXmlRoundTripAcrossAllNamedCurves() {
        val random = Random(13038)
        val expectedWidths = mapOf(
            SigningAlgorithm.SHA256_WITH_ECDSA to 32,
            SigningAlgorithm.SHA384_WITH_ECDSA to 48,
            SigningAlgorithm.SHA512_WITH_ECDSA to 66,
        )
        for ((algorithm, width) in expectedWidths) {
            val order = SoftwareEcCurvePolicy.parameters(requireNotNull(algorithm.ecAlgorithm())).order
            repeat(60) {
                val r = randomScalar(random, order)
                val s = randomScalar(random, order)
                val der = DERSequence(arrayOf(ASN1Integer(r), ASN1Integer(s))).getEncoded("DER")
                val xml = NativeXmlEcdsaEncoding.toXml(der, algorithm)
                assertEquals(width * 2, xml.size)
                assertEquals(r, BigInteger(1, xml.copyOfRange(0, width)))
                assertEquals(s, BigInteger(1, xml.copyOfRange(width, width * 2)))
                assertArrayEquals(der, NativeXmlEcdsaEncoding.toDer(xml, algorithm))
            }
        }
    }

    @Test
    fun ecdsaBoundaryScalarsRoundTripWithExactZeroPaddingAndSignByteHandling() {
        val algorithms = listOf(
            SigningAlgorithm.SHA256_WITH_ECDSA,
            SigningAlgorithm.SHA384_WITH_ECDSA,
            SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        for (algorithm in algorithms) {
            val order = SoftwareEcCurvePolicy.parameters(requireNotNull(algorithm.ecAlgorithm())).order
            val width = (order.bitLength() + 7) / 8
            val maxScalar = order.subtract(BigInteger.ONE)
            val highBitScalar = BigInteger.ONE.shiftLeft((width - 1) * 8)
            val pairs = listOf(
                BigInteger.ONE to BigInteger.ONE,
                BigInteger.ONE to maxScalar,
                maxScalar to BigInteger.ONE,
                maxScalar to maxScalar,
                BigInteger.valueOf(255) to highBitScalar,
            )
            for ((r, s) in pairs) {
                val der = DERSequence(arrayOf(ASN1Integer(r), ASN1Integer(s))).getEncoded("DER")
                val xml = NativeXmlEcdsaEncoding.toXml(der, algorithm)
                assertEquals(width * 2, xml.size)
                assertEquals(r, BigInteger(1, xml.copyOfRange(0, width)))
                assertEquals(s, BigInteger(1, xml.copyOfRange(width, width * 2)))
                assertArrayEquals(der, NativeXmlEcdsaEncoding.toDer(xml, algorithm))
            }
        }
    }

    @Test
    fun toXmlRejectsOutOfRangeScalarsAndNonCanonicalDer() {
        val algorithms = listOf(
            SigningAlgorithm.SHA256_WITH_ECDSA,
            SigningAlgorithm.SHA384_WITH_ECDSA,
            SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        for (algorithm in algorithms) {
            val order = SoftwareEcCurvePolicy.parameters(requireNotNull(algorithm.ecAlgorithm())).order
            val badPairs = listOf(
                BigInteger.ZERO to BigInteger.ONE,
                BigInteger.ONE to BigInteger.ZERO,
                BigInteger.valueOf(-1) to BigInteger.ONE,
                BigInteger.ONE to BigInteger.valueOf(-1),
                order to BigInteger.ONE,
                BigInteger.ONE to order,
                order.add(BigInteger.ONE) to BigInteger.ONE,
            )
            for ((r, s) in badPairs) {
                val der = DERSequence(arrayOf(ASN1Integer(r), ASN1Integer(s))).getEncoded("DER")
                assertThrows(IllegalArgumentException::class.java) {
                    NativeXmlEcdsaEncoding.toXml(der, algorithm)
                }
            }
            val valid = DERSequence(arrayOf(ASN1Integer(1L), ASN1Integer(2L))).getEncoded("DER")
            val invalidStructures = listOf(
                valid + byteArrayOf(0x00),
                valid.copyOf(valid.size - 1),
                DERSequence(arrayOf(ASN1Integer(1L))).getEncoded("DER"),
                DERSequence(arrayOf(ASN1Integer(1L), ASN1Integer(2L), ASN1Integer(3L))).getEncoded("DER"),
                byteArrayOf(),
            )
            for (malformed in invalidStructures) {
                assertThrows(IllegalArgumentException::class.java) {
                    NativeXmlEcdsaEncoding.toXml(malformed, algorithm)
                }
            }
        }
    }

    @Test
    fun toDerRejectsInvalidLengthsAndOutOfRangeScalars() {
        val algorithms = listOf(
            SigningAlgorithm.SHA256_WITH_ECDSA,
            SigningAlgorithm.SHA384_WITH_ECDSA,
            SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        for (algorithm in algorithms) {
            val order = SoftwareEcCurvePolicy.parameters(requireNotNull(algorithm.ecAlgorithm())).order
            val width = (order.bitLength() + 7) / 8
            val one = encodeUnsigned(BigInteger.ONE, width)
            val zero = ByteArray(width)
            val orderBytes = encodeUnsigned(order, width)
            val invalidPayloads = listOf(
                ByteArray(0),
                ByteArray(width * 2 - 1) { 1 },
                ByteArray(width * 2 + 1) { 1 },
                zero + one,
                one + zero,
                orderBytes + one,
                one + orderBytes,
            )
            for (payload in invalidPayloads) {
                assertThrows(IllegalArgumentException::class.java) {
                    NativeXmlEcdsaEncoding.toDer(payload, algorithm)
                }
            }
        }
    }

    @Test
    fun seededFuzzInvalidXmlLengthsAreRejected() {
        val random = Random(13038)
        val algorithms = listOf(
            SigningAlgorithm.SHA256_WITH_ECDSA,
            SigningAlgorithm.SHA384_WITH_ECDSA,
            SigningAlgorithm.SHA512_WITH_ECDSA,
        )
        for (algorithm in algorithms) {
            val order = SoftwareEcCurvePolicy.parameters(requireNotNull(algorithm.ecAlgorithm())).order
            val expectedLength = ((order.bitLength() + 7) / 8) * 2
            repeat(60) {
                val length = random.nextInt(0, 180)
                if (length != expectedLength) {
                    assertThrows(IllegalArgumentException::class.java) {
                        NativeXmlEcdsaEncoding.toDer(random.nextBytes(length), algorithm)
                    }
                }
            }
        }
    }

    private fun randomScalar(random: Random, order: BigInteger): BigInteger {
        val width = (order.bitLength() + 7) / 8
        val raw = BigInteger(1, random.nextBytes(width))
        val bounded = raw.mod(order.subtract(BigInteger.ONE))
        return bounded.add(BigInteger.ONE)
    }

    private fun encodeUnsigned(value: BigInteger, width: Int): ByteArray {
        val result = ByteArray(width)
        val raw = value.toByteArray()
        val count = minOf(width, raw.size)
        raw.copyInto(result, width - count, raw.size - count)
        return result
    }
}
