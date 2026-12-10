package dev.junta.firmamobile.signing

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SigningKeyPolicyTest {
    @Test
    fun opaqueRsaHandleUsesItsProviderWithoutKeyExport() = OpaqueRsaFixture.use { fixture ->
        fixture.identity.withPrivateKey { key ->
            assertFalse(key is RSAPrivateKey)
            val signature = signingSignature(key, "SHA256withRSA")
            signature.initSign(key)
            assertTrue(signature.provider.name.startsWith("FirmaOpaqueTest-"))
            signature.update(byteArrayOf(1, 2, 3))
            val signed = signature.sign()
            assertTrue(Signature.getInstance("SHA256withRSA").run {
                initVerify(fixture.identity.certificate.publicKey)
                update(byteArrayOf(1, 2, 3))
                verify(signed)
            })
        }
        assertEquals(1, fixture.initializations.get())
        assertEquals(1, fixture.signatures.get())
        assertEquals(0, fixture.encodingReads.get())
    }

    @Test
    fun nonExportableSoftwareRsaKeySignsWithBundledBcWithoutReadingEncoded() {
        val nonExportable = nonExportableSyntheticIdentity()
        val algorithms = listOf("SHA256withRSA", "SHA384withRSA", "SHA512withRSA")
        nonExportable.identity.withPrivateKey { key ->
            assertTrue(key is RSAPrivateKey)
            assertNull(key.format)
            for (algorithm in algorithms) {
                val signature = signingSignature(key, algorithm)
                assertSame(BundledBouncyCastle.provider, signature.provider)
                signature.initSign(key)
                signature.update(byteArrayOf(4, 5, 6))
                val signed = signature.sign()
                assertTrue(Signature.getInstance(algorithm).run {
                    initVerify(nonExportable.identity.certificate.publicKey)
                    update(byteArrayOf(4, 5, 6))
                    verify(signed)
                })
            }
        }
        assertEquals(0, nonExportable.encodedReads.get())
    }

    @Test
    fun generatedRsaInputsDispatchToOpaqueProviderAndSoftwareKeysStayWithBundledBc() {
        val random = Random(741_112)
        val algorithms = listOf("SHA256withRSA", "SHA384withRSA", "SHA512withRSA")
        OpaqueRsaFixture.use { fixture ->
            fixture.identity.withPrivateKey { key ->
                repeat(24) {
                    val algorithm = algorithms.random(random)
                    val content = random.nextBytes(random.nextInt(1, 257))
                    val signed = signingSignature(key, algorithm).run {
                        initSign(key)
                        assertTrue(provider.name.startsWith("FirmaOpaqueTest-"))
                        update(content)
                        sign()
                    }
                    assertTrue(Signature.getInstance(algorithm).run {
                        initVerify(fixture.identity.certificate.publicKey)
                        update(content)
                        verify(signed)
                    })
                }
            }
            assertEquals(24, fixture.initializations.get())
            assertEquals(24, fixture.signatures.get())
            assertEquals(0, fixture.encodingReads.get())
        }
        syntheticIdentity().withPrivateKey { key ->
            assertTrue(key is RSAPrivateKey)
            assertSame(BundledBouncyCastle.provider, signingSignature(key, algorithms.first()).provider)
        }
    }

    @Test
    fun weakRsa1024CertificateAndPrivateKeyAreRejectedWhile2048AndOpaqueHandlePass() {
        val rsaAlgorithms = listOf(
            SigningAlgorithm.SHA1_WITH_RSA,
            SigningAlgorithm.SHA256_WITH_RSA,
            SigningAlgorithm.SHA384_WITH_RSA,
            SigningAlgorithm.SHA512_WITH_RSA,
        )
        val weakPair = KeyPairGenerator.getInstance("RSA").run { initialize(1024); generateKeyPair() }
        val weakCert = SoftwareEcTestFixtures.certificate(weakPair)
        val strongIdentity = syntheticIdentity()
        for (algorithm in rsaAlgorithms) {
            assertFalse("$algorithm cert 1024", algorithm.acceptsCertificate(weakCert))
            assertFalse("$algorithm key 1024", algorithm.acceptsPrivateKey(weakPair.private))
            assertTrue("$algorithm cert 2048", algorithm.acceptsCertificate(strongIdentity.certificate))
            strongIdentity.withPrivateKey { key ->
                assertTrue("$algorithm key 2048", algorithm.acceptsPrivateKey(key))
            }
        }
        OpaqueRsaFixture.use { fixture ->
            for (algorithm in rsaAlgorithms) {
                assertTrue("$algorithm opaque cert", algorithm.acceptsCertificate(fixture.identity.certificate))
                fixture.identity.withPrivateKey { key ->
                    assertTrue("$algorithm opaque handle", algorithm.acceptsPrivateKey(key))
                }
            }
        }
    }

    @Test
    fun seededRsaModulusBitLengthBoundariesAreEnforcedForCertificatesAndPrivateKeys() {
        val random = Random(741_113)
        val rsaAlgorithms = listOf(
            SigningAlgorithm.SHA1_WITH_RSA,
            SigningAlgorithm.SHA256_WITH_RSA,
            SigningAlgorithm.SHA384_WITH_RSA,
            SigningAlgorithm.SHA512_WITH_RSA,
        )
        val cases = mutableListOf(512, 1024, 1536, 2047, 2048, 3072, 4096, 8192, 8193, 16_384)
        repeat(8) { cases.add(random.nextInt(512, 2048)) }
        repeat(8) { cases.add(random.nextInt(2048, 8193)) }
        repeat(6) { cases.add(random.nextInt(8193, 12_289)) }
        for (bits in cases.shuffled(random)) {
            val expected = bits in 2048..8192
            val cert = rsaCertificateWithBits(bits)
            val key = syntheticRsaPrivateKey(bits)
            for (algorithm in rsaAlgorithms) {
                assertEquals("$algorithm cert bits=$bits", expected, algorithm.acceptsCertificate(cert))
                assertEquals("$algorithm key bits=$bits", expected, algorithm.acceptsPrivateKey(key))
            }
        }
        val spoofedCert = SoftwareEcCertificateView(
            syntheticIdentity().certificate,
            object : PublicKey {
                override fun getAlgorithm(): String = "RSA"
                override fun getFormat(): String? = null
                override fun getEncoded(): ByteArray? = null
            },
        )
        for (algorithm in rsaAlgorithms) {
            assertFalse("$algorithm non-RSAPublicKey", algorithm.acceptsCertificate(spoofedCert))
        }
    }

    private fun rsaCertificateWithBits(bits: Int): X509Certificate {
        val modulus = BigInteger.ONE.shiftLeft(bits - 1).setBit(0)
        val publicKey = object : RSAPublicKey {
            override fun getAlgorithm(): String = "RSA"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
            override fun getModulus(): BigInteger = modulus
            override fun getPublicExponent(): BigInteger = BigInteger.valueOf(65_537L)
        }
        return SoftwareEcCertificateView(syntheticIdentity().certificate, publicKey)
    }

    private fun syntheticRsaPrivateKey(bits: Int): RSAPrivateKey {
        val modulus = BigInteger.ONE.shiftLeft(bits - 1).setBit(0)
        return object : RSAPrivateKey {
            override fun getAlgorithm(): String = "RSA"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
            override fun getModulus(): BigInteger = modulus
            override fun getPrivateExponent(): BigInteger = BigInteger.valueOf(65_537L)
        }
    }
}
