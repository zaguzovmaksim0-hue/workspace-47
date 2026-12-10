package dev.junta.firmamobile.signing

import java.io.IOException
import java.security.SecureRandom
import java.security.Signature
import java.security.SignatureException
import kotlin.random.Random
import org.bouncycastle.operator.DefaultSignatureAlgorithmIdentifierFinder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RsaContentSignerPropertyTest {
    @Test
    fun seededCmsSigningAttributesReconstructsExactBytesAndIsOneShot() {
        val random = Random(13030)
        repeat(80) {
            val attributes = CmsSigningAttributes()
            val expected = mutableListOf<Byte>()
            val total = random.nextInt(0, 2048)
            var written = 0
            while (written < total) {
                if (random.nextInt(5) == 0) {
                    val value = random.nextInt(256)
                    attributes.write(value)
                    expected.add(value.toByte())
                    written++
                } else {
                    val chunkLen = minOf(random.nextInt(1, 96), total - written)
                    val prefix = random.nextInt(0, 8)
                    val suffix = random.nextInt(0, 8)
                    val buffer = random.nextBytes(prefix + chunkLen + suffix)
                    attributes.write(buffer, prefix, chunkLen)
                    for (i in prefix until prefix + chunkLen) {
                        expected.add(buffer[i])
                    }
                    written += chunkLen
                }
            }
            val consumed = attributes.consume { it.copyOf() }
            assertArrayEquals(expected.toByteArray(), consumed)
            assertThrows(IllegalStateException::class.java) { attributes.consume { it.size } }
            assertThrows(IllegalStateException::class.java) { attributes.write(1) }
        }
    }

    @Test
    fun cmsSigningAttributesEnforcesCapacityAndSliceBoundsAndDiscardsOnFailure() {
        val exact = CmsSigningAttributes()
        val payload = ByteArray(16_384) { (it and 0xff).toByte() }
        exact.write(payload, 0, payload.size)
        assertArrayEquals(payload, exact.consume { it.copyOf() })

        val overflow = CmsSigningAttributes()
        overflow.write(payload, 0, payload.size)
        assertThrows(IOException::class.java) { overflow.write(0) }
        assertThrows(IllegalStateException::class.java) { overflow.consume { it.size } }

        val slice = byteArrayOf(1, 2, 3, 4)
        for ((offset, length) in listOf(-1 to 1, 0 to -1, 5 to 0, 2 to 3)) {
            val attributes = CmsSigningAttributes()
            assertThrows(IndexOutOfBoundsException::class.java) {
                attributes.write(slice, offset, length)
            }
            assertThrows(IllegalStateException::class.java) { attributes.consume { it.size } }
        }
    }

    @Test
    fun rsaAndEcIdentitiesGateAlgorithmsAndProduceVerifiableOneShotSignatures() {
        val random = Random(13030)
        val secureRandom = SecureRandom()
        val rsa = syntheticIdentity()
        val rsaAlgorithms = listOf(
            SigningAlgorithm.SHA1_WITH_RSA,
            SigningAlgorithm.SHA256_WITH_RSA,
            SigningAlgorithm.SHA384_WITH_RSA,
            SigningAlgorithm.SHA512_WITH_RSA,
        )
        val ecAlgorithms = listOf(
            SigningAlgorithm.SHA256_WITH_ECDSA to "secp256r1",
            SigningAlgorithm.SHA384_WITH_ECDSA to "secp384r1",
            SigningAlgorithm.SHA512_WITH_ECDSA to "secp521r1",
        )
        for ((ecAlg, _) in ecAlgorithms) {
            assertNull(rsa.rsaContentSigner(ecAlg, BundledBouncyCastle.provider, secureRandom))
        }
        for (alg in rsaAlgorithms) {
            val signer = requireNotNull(rsa.rsaContentSigner(alg, BundledBouncyCastle.provider, secureRandom))
            assertEquals(DefaultSignatureAlgorithmIdentifierFinder().find(alg.jcaName()), signer.algorithmIdentifier)
            val data = random.nextBytes(random.nextInt(16, 256))
            signer.outputStream.write(data)
            val signature = signer.signature
            assertTrue(
                Signature.getInstance(alg.jcaName()).run {
                    initVerify(rsa.certificate.publicKey)
                    update(data)
                    verify(signature)
                },
            )
            assertThrows(IllegalStateException::class.java) { signer.signature }
        }
        for ((expectedAlg, curve) in ecAlgorithms) {
            val ec = syntheticEcIdentity(curve)
            for (alg in SigningAlgorithm.entries) {
                val signer = ec.rsaContentSigner(alg, BundledBouncyCastle.provider, secureRandom)
                if (alg == expectedAlg) {
                    assertNotNull(signer)
                    val data = random.nextBytes(random.nextInt(16, 256))
                    signer!!.outputStream.write(data)
                    val signature = signer.signature
                    assertTrue(
                        Signature.getInstance(alg.jcaName()).run {
                            initVerify(ec.certificate.publicKey)
                            update(data)
                            verify(signature)
                        },
                    )
                    assertThrows(IllegalStateException::class.java) { signer.signature }
                } else {
                    assertNull(signer)
                }
            }
        }
    }

    @Test
    fun opaqueRsaSignerSignsWithoutExportAndWrapsFailuresWithoutRetry() {
        val random = Random(13030)
        val secureRandom = SecureRandom()
        OpaqueRsaFixture.use { fixture ->
            val signer = requireNotNull(
                fixture.identity.rsaContentSigner(
                    SigningAlgorithm.SHA256_WITH_RSA,
                    BundledBouncyCastle.provider,
                    secureRandom,
                ),
            )
            val data = random.nextBytes(128)
            signer.outputStream.write(data)
            val signature = signer.signature
            assertEquals(0, fixture.encodingReads.get())
            assertEquals(1, fixture.signatures.get())
            assertTrue(
                Signature.getInstance("SHA256withRSA").run {
                    initVerify(fixture.identity.certificate.publicKey)
                    update(data)
                    verify(signature)
                },
            )
        }
        OpaqueRsaFixture.use { fixture ->
            fixture.failAtSign = true
            val signer = requireNotNull(
                fixture.identity.rsaContentSigner(
                    SigningAlgorithm.SHA256_WITH_RSA,
                    BundledBouncyCastle.provider,
                    secureRandom,
                ),
            )
            signer.outputStream.write(random.nextBytes(64))
            assertThrows(SignatureException::class.java) { signer.signature }
            assertEquals(1, fixture.signatures.get())
        }
        OpaqueRsaFixture.use { fixture ->
            fixture.corruptSignature = true
            val signer = requireNotNull(
                fixture.identity.rsaContentSigner(
                    SigningAlgorithm.SHA256_WITH_RSA,
                    BundledBouncyCastle.provider,
                    secureRandom,
                ),
            )
            signer.outputStream.write(random.nextBytes(64))
            assertThrows(SignatureException::class.java) { signer.signature }
            assertEquals(1, fixture.signatures.get())
        }
    }
}
