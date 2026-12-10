package dev.junta.firmamobile.signing

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x9.X962Parameters
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jcajce.provider.asymmetric.util.ECUtil
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SoftwareEcCadesPolicyDirectTest {
    @Test
    fun policyExposesExpectedAlgorithmIdentifiersForAllCurves() {
        val expected = mapOf(
            SoftwareEcSignatureAlgorithm.P256_SHA256 to Triple(
                "SHA-256",
                NISTObjectIdentifiers.id_sha256,
                X9ObjectIdentifiers.ecdsa_with_SHA256,
            ),
            SoftwareEcSignatureAlgorithm.P384_SHA384 to Triple(
                "SHA-384",
                NISTObjectIdentifiers.id_sha384,
                X9ObjectIdentifiers.ecdsa_with_SHA384,
            ),
            SoftwareEcSignatureAlgorithm.P521_SHA512 to Triple(
                "SHA-512",
                NISTObjectIdentifiers.id_sha512,
                X9ObjectIdentifiers.ecdsa_with_SHA512,
            ),
        )
        for (algorithm in SoftwareEcSignatureAlgorithm.entries) {
            val policy = SoftwareEcCadesPolicy(algorithm)
            val (name, digestOid, sigOid) = expected.getValue(algorithm)
            assertEquals(name, policy.digestName)
            assertEquals(AlgorithmIdentifier(digestOid), policy.digestAlgorithm)
            assertEquals(AlgorithmIdentifier(sigOid), policy.signatureAlgorithm)
        }
    }

    @Test
    fun matchesNamedKeyEnforcesExactCurveAndAlgorithmOidMatrix() {
        val curveOids = mapOf(
            SoftwareEcSignatureAlgorithm.P256_SHA256 to X9ObjectIdentifiers.prime256v1,
            SoftwareEcSignatureAlgorithm.P384_SHA384 to SECObjectIdentifiers.secp384r1,
            SoftwareEcSignatureAlgorithm.P521_SHA512 to SECObjectIdentifiers.secp521r1,
        )
        for (algorithm in SoftwareEcSignatureAlgorithm.entries) {
            for ((other, oid) in curveOids) {
                val id = AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, oid)
                assertEquals(algorithm == other, algorithm.matchesNamedKey(id))
            }
            assertFalse(
                algorithm.matchesNamedKey(
                    AlgorithmIdentifier(PKCSObjectIdentifiers.rsaEncryption, curveOids.getValue(algorithm)),
                ),
            )
            assertFalse(
                algorithm.matchesNamedKey(AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, DERNull.INSTANCE)),
            )
            assertFalse(
                algorithm.matchesNamedKey(
                    AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, SECObjectIdentifiers.secp256k1),
                ),
            )
        }
    }

    @Test
    fun certificateAcceptsValidNamedCurveCertificatesAndTracksBufferOwnership() {
        val limits = SoftwareEcCadesLimits()
        for (algorithm in SoftwareEcSignatureAlgorithm.entries) {
            val keys = SoftwareEcTestFixtures.keys(algorithm.namedCurve)
            val cert = SoftwareEcTestFixtures.certificate(keys)
            val policy = SoftwareEcCadesPolicy(algorithm)
            val result = SoftwareEcCadesBuffers().use { buffers ->
                val verified = policy.certificate(cert, algorithm, limits, buffers)
                assertArrayEquals(cert.encoded, verified.encoded)
                assertEquals(cert.publicKey, verified.snapshot.publicKey)
                assertEquals(
                    verified.holder.subjectPublicKeyInfo,
                    SubjectPublicKeyInfo.getInstance(cert.publicKey.encoded),
                )
                verified.encoded
            }
            assertTrue(result.all { it == 0.toByte() })
        }
    }

    @Test
    fun certificateRejectsMismatchedCurveRsaOversizedAndExplicitParameters() {
        val p256 = SoftwareEcTestFixtures.keys("secp256r1")
        val p384 = SoftwareEcTestFixtures.keys("secp384r1")
        val p256Cert = SoftwareEcTestFixtures.certificate(p256)
        val p384Cert = SoftwareEcTestFixtures.certificate(p384)
        val rsaKeys = KeyPairGenerator.getInstance("RSA").run { initialize(1024); generateKeyPair() }
        val rsaCert = SoftwareEcTestFixtures.certificate(rsaKeys)
        val limits = SoftwareEcCadesLimits()

        assertCertificateError(
            SoftwareEcCadesError.UNSUPPORTED_KEY, p384Cert, SoftwareEcSignatureAlgorithm.P256_SHA256, limits,
        )
        assertCertificateError(
            SoftwareEcCadesError.UNSUPPORTED_KEY, p256Cert, SoftwareEcSignatureAlgorithm.P384_SHA384, limits,
        )
        assertCertificateError(
            SoftwareEcCadesError.UNSUPPORTED_KEY, rsaCert, SoftwareEcSignatureAlgorithm.P256_SHA256, limits,
        )
        assertCertificateError(
            SoftwareEcCadesError.CERTIFICATE_TOO_LARGE,
            p256Cert,
            SoftwareEcSignatureAlgorithm.P256_SHA256,
            SoftwareEcCadesLimits(maxCertificateBytes = p256Cert.encoded.size - 1),
        )

        val explicitCert = explicitCurveCertificate()
        assertCertificateError(
            SoftwareEcCadesError.UNSUPPORTED_KEY,
            explicitCert,
            SoftwareEcSignatureAlgorithm.P256_SHA256,
            limits,
        )
    }

    @Test
    fun digestMatchesMessageDigestAndZeroesOwnedBufferOnCloseProperty() {
        val random = Random(13025)
        repeat(30) {
            val payload = ByteArray(random.nextInt(0, 2048)) { random.nextInt().toByte() }
            val original = payload.copyOf()
            val algorithm = SoftwareEcSignatureAlgorithm.entries[it % SoftwareEcSignatureAlgorithm.entries.size]
            val policy = SoftwareEcCadesPolicy(algorithm)
            val expected = MessageDigest.getInstance(policy.digestName, BundledBouncyCastle.provider).digest(payload)
            val owned = SoftwareEcCadesBuffers().use { buffers ->
                val digest = policy.digest(payload, buffers)
                assertArrayEquals(expected, digest)
                digest
            }
            assertTrue(owned.all { b -> b == 0.toByte() })
            assertArrayEquals(original, payload)
        }
    }

    private fun assertCertificateError(
        expected: SoftwareEcCadesError,
        certificate: X509Certificate,
        algorithm: SoftwareEcSignatureAlgorithm,
        limits: SoftwareEcCadesLimits,
    ) {
        val policy = SoftwareEcCadesPolicy(algorithm)
        SoftwareEcCadesBuffers().use { buffers ->
            try {
                policy.certificate(certificate, algorithm, limits, buffers)
                fail("Expected $expected")
            } catch (failure: SoftwareEcCadesFailure) {
                assertEquals(expected, failure.error)
            }
        }
    }

    private fun explicitCurveCertificate(): X509Certificate {
        val provider = BundledBouncyCastle.provider
        val kp = KeyPairGenerator.getInstance("EC", provider).run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        val originalSpki = SubjectPublicKeyInfo.getInstance(kp.public.encoded)
        val ecParams = ECUtil.getNamedCurveByOid(ASN1ObjectIdentifier(X9ObjectIdentifiers.prime256v1.id))
        val explicitParams = X962Parameters(ecParams)
        val explicitSpki = SubjectPublicKeyInfo(
            AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, explicitParams),
            originalSpki.publicKeyData.bytes,
        )
        val now = Date(1_893_456_000_000L)
        val later = Date(1_924_992_000_000L)
        val name = X500Name("CN=Explicit EC")
        val holder = JcaX509v3CertificateBuilder(name, BigInteger.ONE, now, later, name, explicitSpki)
            .build(JcaContentSignerBuilder("SHA256withECDSA").setProvider(provider).build(kp.private))
        return JcaX509CertificateConverter().setProvider(provider).getCertificate(holder)
    }
}
