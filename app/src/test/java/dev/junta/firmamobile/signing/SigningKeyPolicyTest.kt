package dev.junta.firmamobile.signing

import java.security.Signature
import java.security.interfaces.RSAPrivateKey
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
}
