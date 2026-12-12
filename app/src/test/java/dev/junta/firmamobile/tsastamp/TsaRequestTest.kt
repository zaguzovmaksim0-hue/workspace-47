package dev.junta.firmamobile.tsastamp

import java.math.BigInteger
import java.security.MessageDigest
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TsaRequestTest {
    @Test
    fun knownSha256VectorBuildsDerV1WithRequestedPolicyAndCertReq() {
        val data = "abc".toByteArray()
        val imprint = TsaImprint.of(data)
        data.fill(0)
        val request = imprint.request("1.2.3.4")
        val first = request.encoded
        val decoded = TimeStampRequest(first)
        assertEquals(1, decoded.version)
        assertEquals(NISTObjectIdentifiers.id_sha256, decoded.messageImprintAlgOID)
        assertArrayEquals(
            Hex.decode("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
            decoded.messageImprintDigest,
        )
        assertTrue(decoded.certReq)
        assertFalse(decoded.hasExtensions())
        assertEquals("1.2.3.4", decoded.reqPolicy.id)
        assertArrayEquals(first, decoded.toASN1Structure().getEncoded(ASN1Encoding.DER))
        first.fill(0)
        assertArrayEquals(decoded.encoded, request.encoded)
    }

    @Test
    fun freshPositiveNonceForEachRequestEvenForSameImprint() {
        val imprint = TsaImprint.of(byteArrayOf())
        val seen = mutableSetOf<BigInteger>()
        repeat(512) {
            val request = TimeStampRequest(imprint.request().encoded)
            assertEquals(null, request.reqPolicy)
            assertTrue(request.nonce.signum() > 0)
            assertTrue(request.nonce.bitLength() >= 128)
            assertTrue(seen.add(request.nonce))
        }
    }

    @Test
    fun seededByteAndPrehashedRequestsAgreeForAllDigestChoices() {
        val random = Random(31_610)
        val profiles = listOf(
            Triple(TsaHash.SHA256, "SHA-256", NISTObjectIdentifiers.id_sha256),
            Triple(TsaHash.SHA384, "SHA-384", NISTObjectIdentifiers.id_sha384),
            Triple(TsaHash.SHA512, "SHA-512", NISTObjectIdentifiers.id_sha512),
        )
        repeat(512) { it ->
            val (hash, jca, oid) = profiles[it % profiles.size]
            val data = random.nextBytes(random.nextInt(4096))
            val expected = MessageDigest.getInstance(jca).digest(data)
            val digest = expected.copyOf()
            val prehashed = TsaImprint.fromDigest(hash, digest)
            digest.fill(0)
            val direct = TsaImprint.of(data, hash)
            listOf(prehashed, direct).forEach { imprint ->
                val reparsed = TimeStampRequest(imprint.request().encoded)
                assertEquals(oid, reparsed.messageImprintAlgOID)
                assertArrayEquals(expected, reparsed.messageImprintDigest)
            }
        }
    }

    @Test
    fun rejectsWrongDigestLengthsAndAmbiguousPolicyIdentifiersBeforeEncoding() {
        for ((hash, size) in listOf(TsaHash.SHA256 to 32, TsaHash.SHA384 to 48, TsaHash.SHA512 to 64)) {
            for (length in listOf(0, size - 1, size + 1, 4096)) {
                assertThrows(IllegalArgumentException::class.java) { TsaImprint.fromDigest(hash, ByteArray(length)) }
            }
        }
        val imprint = TsaImprint.of(byteArrayOf())
        listOf("", " ", "1.40", "1.2.", "1.2.03", "1.2.3 ", "urn:oid:1.2", "2." + "1".repeat(512)).forEach {
            assertThrows(IllegalArgumentException::class.java) { imprint.request(it) }
        }
    }
}
