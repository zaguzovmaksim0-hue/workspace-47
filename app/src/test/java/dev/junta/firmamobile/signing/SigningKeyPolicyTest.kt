package dev.junta.firmamobile.signing

import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SigningKeyPolicyTest {
    @Test
    fun opaqueRsaInterfaceUsesItsProviderWithoutKeyExport() = OpaqueRsaFixture.useFacade { fixture ->
        fixture.identity.withPrivateKey { key ->
            assertTrue(key is RSAPrivateKey)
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
    fun generatedRsaInputsDispatchToOpaqueProviderAndSoftwareKeysStayWithBundledBc() {
        val random = Random(741_112)
        val algorithms = listOf("SHA256withRSA", "SHA384withRSA", "SHA512withRSA")
        OpaqueRsaFixture.useFacade { fixture ->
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
