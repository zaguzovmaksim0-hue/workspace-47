package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.PrivateKeyAccessGate
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.io.IOException
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.SignatureException
import java.security.cert.X509Certificate
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoEnginesBoundaryPropertyTest {
    @Test
    fun seededScalarPairsMustBeCanonicalStrictlyPositiveAndBelowTheSelectedOrder() {
        val random = Random(0x71ec)
        for (curve in SoftwareEcSignatureAlgorithm.entries) {
            val n = SoftwareEcCurvePolicy.parameters(curve).order
            repeat(40) {
                val r = BigInteger(n.bitLength(), random).mod(n - BigInteger.ONE) + BigInteger.ONE
                val s = BigInteger(n.bitLength(), random).mod(n - BigInteger.ONE) + BigInteger.ONE
                assertTrue(curve.acceptsDerSignature(pair(r, s)))
                for (boundary in listOf(BigInteger.ZERO, -r, n, n + s)) {
                    assertFalse(curve.acceptsDerSignature(pair(boundary, s)))
                    assertFalse(curve.acceptsDerSignature(pair(r, boundary)))
                }
            }
            // (1, 1) with either an unnecessary sign octet or non-minimal long-form sequence length.
            assertFalse(curve.acceptsDerSignature(byteArrayOf(0x30, 7, 2, 2, 0, 1, 2, 1, 1)))
            assertFalse(curve.acceptsDerSignature(byteArrayOf(0x30, 0x81.toByte(), 6, 2, 1, 1, 2, 1, 1)))
        }
    }

    @Test
    fun onlyMatchingNamedKeyAndDigestPairsMayPublishVerifiableEcSignatures() {
        val random = Random(0x5ec)
        val engine = JcaLocalSignatureEngine()
        for (curve in SoftwareEcSignatureAlgorithm.entries) {
            val keys = SoftwareEcTestFixtures.keys(curve.namedCurve)
            val cert = SoftwareEcTestFixtures.certificate(keys)
            val owner = identity(keys.private, cert)
            val input = ByteArray(31 + random.nextInt(50)).also(random::nextBytes)
            for (algorithm in SigningAlgorithm.entries) {
                val result = engine.sign(input, owner, algorithm)
                if (curve != algorithm.ecAlgorithm()) {
                    assertEquals(LocalSignatureResult.Failure(LocalSignatureError.UNSUPPORTED_KEY), result)
                } else {
                    assertEcRoundTrip(result, curve, cert, input)
                }
            }
        }
    }

    @Test
    fun anIdentityProofMustNotValidateAnUnboundCurveDigestPair() {
        val curve = SoftwareEcSignatureAlgorithm.P256_SHA256
        val keys = SoftwareEcTestFixtures.keys(curve.namedCurve)
        val cert = SoftwareEcTestFixtures.certificate(keys)
        assertTrue(SigningAlgorithm.SHA256_WITH_ECDSA.provesEcIdentity(keys.private, cert))
        assertFalse(SigningAlgorithm.SHA384_WITH_ECDSA.provesEcIdentity(keys.private, cert))
        assertFalse(SigningAlgorithm.SHA256_WITH_RSA.provesEcIdentity(keys.private, cert))
    }

    @Test
    fun matchingEcMathWithExplicitInsteadOfNamedCertificateParametersIsNotSignable() {
        val curve = SoftwareEcSignatureAlgorithm.P256_SHA256
        val keys = SoftwareEcTestFixtures.keys(curve.namedCurve)
        val cert = explicitParametersCertificate(curve, keys)
        assertFalse(SigningAlgorithm.SHA256_WITH_ECDSA.acceptsCertificate(cert))
        assertEquals(SoftwareEcCadesResult.Failure(SoftwareEcCadesError.UNSUPPORTED_KEY),
            SoftwareEcCadesEngine().signDetached(byteArrayOf(1), SoftwareEcSignatureRequest(keys.private, cert, curve)))
    }

    @Test
    fun detachedRsaCmsRejectsAnUnrelatedCertificateWithoutRejectingTheMatchingOne() {
        val rsaGenerator = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val a = rsaGenerator.generateKeyPair()
        val b = rsaGenerator.generateKeyPair()
        val input = byteArrayOf(1, 3, 5)
        val signer = BouncyCastleCadesSigner()
        val algorithm = SigningAlgorithm.SHA256_WITH_RSA
        val success = signer.signDetached(input, identity(a.private, SoftwareEcTestFixtures.certificate(a)), algorithm)
        (success as LocalSignatureResult.Success).signature.close()
        val result = signer.signDetached(input, identity(a.private, SoftwareEcTestFixtures.certificate(b)), algorithm)
        assertEquals(LocalSignatureResult.Failure(LocalSignatureError.SIGNATURE_FAILED), result)
    }

    @Test
    fun aPreparedCmsSignerCannotOutliveTheIdentityGateOrRetryItsOneShotOperation() {
        val keys = SoftwareEcTestFixtures.keys("secp256r1")
        var unlocked = true
        val gate = object : PrivateKeyAccessGate {
            override fun <T> access(privateKey: PrivateKey, block: (PrivateKey) -> T): T {
                check(unlocked) { "Synthetic gate refusal" }
                return block(privateKey)
            }
        }
        val owner = identity(keys.private, SoftwareEcTestFixtures.certificate(keys)).gatedBy(gate)
        val signer = requireNotNull(owner.rsaContentSigner(SigningAlgorithm.SHA256_WITH_ECDSA,
            BundledBouncyCastle.provider, SecureRandom()))
        signer.outputStream.use { it.write(byteArrayOf(4, 8)) }
        unlocked = false
        val error = assertThrows(SignatureException::class.java) { signer.signature }
        assertEquals("CMS signing failed", error.message)
        assertEquals(null, error.cause)
        unlocked = true
        assertThrows(IllegalStateException::class.java) { signer.signature }
    }

    @Test
    fun signedAttributeCopiesAreClearedOnBothExitsAndOverflowCannotSignAPrefix() {
        val random = Random(0xc5a)
        repeat(24) {
            val input = ByteArray(1 + random.nextInt(512)).also(random::nextBytes)
            val buffer = CmsSigningAttributes()
            buffer.write(input)
            lateinit var borrowed: ByteArray
            val fails = it % 2 == 0
            val operation = {
                buffer.consume { exact ->
                    borrowed = exact
                    assertArrayEquals(input, exact)
                    check(!fails) { "Synthetic operation refusal" }
                }
            }
            if (fails) assertThrows(IllegalStateException::class.java) { operation() } else operation()
            assertTrue(borrowed.all { byte -> byte == 0.toByte() })
            assertThrows(IllegalStateException::class.java) { buffer.consume { } }
        }
        val over = CmsSigningAttributes()
        over.write(1)
        assertThrows(IOException::class.java) { over.write(ByteArray(16_384)) }
        assertThrows(IllegalStateException::class.java) { over.consume { } }
    }

    @Test
    fun concurrentConsumersCannotBothReceiveTheSameAttributeBuffer() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(12) {
                val buffer = CmsSigningAttributes().apply { write(3) }
                val start = CountDownLatch(1)
                val attempts = List(2) { pool.submit(consumeOnce(buffer, start)) }
                start.countDown()
                assertEquals(1, attempts.count { it.get(5, TimeUnit.SECONDS) })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun consumeOnce(buffer: CmsSigningAttributes, start: CountDownLatch) = Callable {
        check(start.await(5, TimeUnit.SECONDS))
        try {
            buffer.consume { assertArrayEquals(byteArrayOf(3), it) }
            true
        } catch (_: IllegalStateException) {
            false
        }
    }

    private fun assertEcRoundTrip(
        result: LocalSignatureResult,
        curve: SoftwareEcSignatureAlgorithm,
        cert: X509Certificate,
        input: ByteArray,
    ) {
        (result as LocalSignatureResult.Success).signature.use { signed -> signed.withBytes { der ->
            assertTrue(curve.acceptsDerSignature(der))
            assertTrue(Signature.getInstance(curve.jcaName).run {
                initVerify(cert.publicKey)
                update(input)
                verify(der)
            })
        } }
    }

    private fun pair(r: BigInteger, s: BigInteger): ByteArray =
        DERSequence(arrayOf(ASN1Integer(r), ASN1Integer(s))).encoded

    private fun identity(key: PrivateKey, cert: X509Certificate): UnlockedIdentity =
        UnlockedIdentity(key, cert, listOf(cert), CertificateSummary("Synthetic", "Synthetic",
            cert.notBefore.toInstant(), cert.notAfter.toInstant()))

    private fun explicitParametersCertificate(curve: SoftwareEcSignatureAlgorithm, keys: KeyPair): X509Certificate {
        val named = SoftwareEcTestFixtures.certificate(keys)
        val holder = X509CertificateHolder(named.encoded)
        val explicit = SubjectPublicKeyInfo(AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey,
            CustomNamedCurves.getByName(curve.namedCurve)), holder.subjectPublicKeyInfo.publicKeyData.bytes)
        val builder = X509v3CertificateBuilder(holder.issuer, holder.serialNumber, named.notBefore,
            named.notAfter, holder.subject, explicit)
        val signer = JcaContentSignerBuilder(curve.jcaName)
            .setProvider(BundledBouncyCastle.provider).build(keys.private)
        return JcaX509CertificateConverter().setProvider(BundledBouncyCastle.provider)
            .getCertificate(builder.build(signer))
    }
}
