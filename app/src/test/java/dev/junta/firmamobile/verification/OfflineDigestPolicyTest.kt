package dev.junta.firmamobile.verification

import dev.junta.firmamobile.afirma.servlet.NativePdfSignerAlgorithms
import dev.junta.firmamobile.afirma.servlet.NativePdfTimestampIntegrity
import dev.junta.firmamobile.signing.SigningAlgorithm
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic unit and seeded property tests for offline digest-strength policy. */
class OfflineDigestPolicyTest {
    @Test
    fun acceptsSha2DigestIdentifiersAndRejectsWeakOrLegacyOids() {
        for (oid in STRONG_OIDS) {
            for (identifier in listOf(AlgorithmIdentifier(oid), AlgorithmIdentifier(oid, DERNull.INSTANCE))) {
                assertTrue(OfflineCmsAlgorithmPolicy.isSupportedDigestIdentifier(identifier))
                assertTrue(NativePdfTimestampIntegrity.isSupportedDigestIdentifier(identifier))
                OfflineCmsAlgorithmPolicy.validateDigestIdentifier(identifier)
            }
        }
        for (oid in REJECTED_OIDS) {
            for (identifier in listOf(AlgorithmIdentifier(oid), AlgorithmIdentifier(oid, DERNull.INSTANCE))) {
                assertFalse(OfflineCmsAlgorithmPolicy.isSupportedDigestIdentifier(identifier))
                assertFalse(NativePdfTimestampIntegrity.isSupportedDigestIdentifier(identifier))
                assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                    OfflineCmsAlgorithmPolicy.validateDigestIdentifier(identifier)
                }
            }
        }
    }

    @Test
    fun seededRandomUnknownOidsAndNonNullParametersAreRejected() {
        val random = Random(SEED)
        repeat(SAMPLES) {
            val unknownOid = ASN1ObjectIdentifier(
                "1.3.6.1.4.1.99999.${random.nextInt(1, OID_ARC_BOUND)}.${random.nextInt(1, OID_ARC_BOUND)}",
            )
            val unknown = if (random.nextBoolean()) {
                AlgorithmIdentifier(unknownOid)
            } else {
                AlgorithmIdentifier(unknownOid, DERNull.INSTANCE)
            }
            assertFalse(OfflineCmsAlgorithmPolicy.isSupportedDigestIdentifier(unknown))
            assertFalse(NativePdfTimestampIntegrity.isSupportedDigestIdentifier(unknown))
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validateDigestIdentifier(unknown)
            }

            val strongOid = STRONG_OIDS[random.nextInt(STRONG_OIDS.size)]
            val param = ASN1Integer(BigInteger.valueOf(random.nextLong(1L, PARAM_MAX)))
            val nonNull = AlgorithmIdentifier(strongOid, param)
            assertFalse(OfflineCmsAlgorithmPolicy.isSupportedDigestIdentifier(nonNull))
            assertFalse(NativePdfTimestampIntegrity.isSupportedDigestIdentifier(nonNull))
            assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
                OfflineCmsAlgorithmPolicy.validateDigestIdentifier(nonNull)
            }
        }
    }

    @Test
    fun padesEnforcesSha2PolicyWhileLegacySigningMappingRemainsIntact() {
        assertEquals(
            SigningAlgorithm.SHA1_WITH_RSA,
            NativePdfSignerAlgorithms.fromOids(SHA1_OID, SHA1_WITH_RSA_OID, allowSha1 = true),
        )
        for (algorithm in listOf("SHA256withRSA", "SHA384withRSA", "SHA512withRSA")) {
            val result = OfflinePadesVerifier.verify(OfflinePadesVerifierTest.signedPdf(signatureAlgorithm = algorithm))
            assertEquals(algorithm, OfflineCmsStatus.VERIFIED, result.status)
            assertEquals(1, result.verifiedSigners)
        }

        val sha1Result = OfflinePadesVerifier.verify(
            OfflinePadesVerifierTest.signedPdf(signatureAlgorithm = "SHA1withRSA"),
        )
        assertEquals(OfflineCmsStatus.UNSUPPORTED, sha1Result.status)
        assertEquals(0, sha1Result.verifiedSigners)
        assertFalse(sha1Result.document!!.signatures.single().verified)

        val md5Result = OfflinePadesVerifier.verify(
            OfflinePadesVerifierTest.signedPdf(signatureAlgorithm = "MD5withRSA"),
        )
        assertEquals(OfflineCmsStatus.INVALID, md5Result.status)
        assertEquals(0, md5Result.verifiedSigners)
    }

    @Test
    fun timestampIntegrityAcceptsSha2ImprintsAndRejectsWeakOrLegacyDigests() {
        val revision = "synthetic-pdf-revision".toByteArray(Charsets.UTF_8)
        val strongTsa = tsa("SHA256withRSA")
        for ((oid, digestName) in listOf(
            NISTObjectIdentifiers.id_sha256 to "SHA-256",
            NISTObjectIdentifiers.id_sha384 to "SHA-384",
            NISTObjectIdentifiers.id_sha512 to "SHA-512",
        )) {
            val encoded = token(strongTsa, oid, digestName, revision)
            assertTrue(digestName, NativePdfTimestampIntegrity.verify(encoded, revision))
        }

        val sha1Imprint = token(strongTsa, ASN1ObjectIdentifier(SHA1_OID), "SHA-1", revision)
        val md5Imprint = token(strongTsa, ASN1ObjectIdentifier(MD5_OID), "MD5", revision)
        assertFalse("SHA-1 imprint rejected offline", NativePdfTimestampIntegrity.verify(sha1Imprint, revision))
        assertFalse("MD5 imprint rejected offline", NativePdfTimestampIntegrity.verify(md5Imprint, revision))
        assertTrue(
            "SHA-1 imprint allowed for legacy history",
            NativePdfTimestampIntegrity.verify(sha1Imprint, revision, allowLegacySha1 = true),
        )
        assertFalse(
            "MD5 imprint still rejected in legacy history",
            NativePdfTimestampIntegrity.verify(md5Imprint, revision, allowLegacySha1 = true),
        )

        val legacyTsa = tsa("SHA1withRSA")
        val legacySigned = token(legacyTsa, NISTObjectIdentifiers.id_sha256, "SHA-256", revision)
        assertFalse(NativePdfTimestampIntegrity.verify(legacySigned, revision))
        assertTrue(NativePdfTimestampIntegrity.verify(legacySigned, revision, allowLegacySha1 = true))
    }

    private fun token(
        generator: TimeStampTokenGenerator,
        digestOid: ASN1ObjectIdentifier,
        digestName: String,
        revision: ByteArray,
    ): ByteArray {
        val request = TimeStampRequestGenerator().apply { setCertReq(true) }.generate(
            digestOid,
            MessageDigest.getInstance(digestName).digest(revision),
        )
        return generator.generate(request, BigInteger.ONE, Date(TOKEN_TIME_MS)).encoded
    }

    private fun tsa(signatureAlgorithm: String): TimeStampTokenGenerator {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(RSA_KEY_BITS) }.generateKeyPair()
        val name = X500Name("CN=Synthetic Digest Policy TSA")
        val cert = JcaX509v3CertificateBuilder(
            name,
            BigInteger.ONE,
            Date(0),
            Date(CERT_NOT_AFTER_MS),
            name,
            key.public,
        ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder(signatureAlgorithm).build(key.private))
        val digests = JcaDigestCalculatorProviderBuilder().build()
        val signer = JcaSignerInfoGeneratorBuilder(digests).build(
            JcaContentSignerBuilder(signatureAlgorithm).build(key.private),
            cert,
        )
        return TimeStampTokenGenerator(
            signer,
            digests.get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
            ASN1ObjectIdentifier(TSA_POLICY_OID),
        ).apply { addCertificates(CollectionStore(listOf(cert))) }
    }

    private companion object {
        const val SEED = 13008
        const val SAMPLES = 32
        const val OID_ARC_BOUND = 100_000
        const val PARAM_MAX = 1_000_000L
        const val RSA_KEY_BITS = 2048
        const val TOKEN_TIME_MS = 1_767_225_600_000L
        const val CERT_NOT_AFTER_MS = 4_102_444_800_000L
        const val TSA_POLICY_OID = "1.2.3.4"
        const val SHA1_OID = "1.3.14.3.2.26"
        const val SHA1_WITH_RSA_OID = "1.2.840.113549.1.1.5"
        const val MD5_OID = "1.2.840.113549.2.5"
        val STRONG_OIDS = listOf(
            NISTObjectIdentifiers.id_sha256,
            NISTObjectIdentifiers.id_sha384,
            NISTObjectIdentifiers.id_sha512,
        )
        val REJECTED_OIDS = listOf(
            ASN1ObjectIdentifier(MD5_OID),
            ASN1ObjectIdentifier(SHA1_OID),
            ASN1ObjectIdentifier("2.16.840.1.101.3.4.2.4"),
            ASN1ObjectIdentifier("1.3.36.3.2.1"),
            ASN1ObjectIdentifier("1.2.840.113549.2.2"),
        )
    }
}
