package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.JcaLocalSignatureEngine
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.math.BigInteger
import java.security.InvalidKeyException
import java.security.PrivateKey
import java.security.Provider
import java.security.PublicKey
import java.security.Security
import java.security.Signature
import java.security.SignatureSpi
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECParameterSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NativeOpaqueEcIdentityTest {
    @Test
    fun providerOwnedHandlesNeverExportScalarOrEncoding() = runBlocking<Unit> {
        val provider = OpaqueEcProvider()
        assertTrue(Security.insertProviderAt(provider, 1) > 0)
        try {
            val source = syntheticEcIdentity()
            for (exposesEcInterface in listOf(false, true)) {
                val opaque = source.withPrivateKey {
                    if (exposesEcInterface) OpaqueEcInterface(it as ECPrivateKey) else OpaqueEcHandle(it)
                }
                val identity = UnlockedIdentity(opaque, source.certificate, source.chain, source.summary)
                val clock = generalClockFor(identity)
                val algorithm = SigningAlgorithm.SHA256_WITH_ECDSA
                val input = byteArrayOf(1, 2, 3)
                val raw = JcaLocalSignatureEngine().sign(input, identity, algorithm) as LocalSignatureResult.Success
                raw.signature.use { it.withBytes { signature ->
                    assertTrue(Signature.getInstance("SHA256withECDSA", BundledBouncyCastle.provider).run {
                        initVerify(identity.certificate.publicKey)
                        update(input)
                        verify(signature)
                    })
                } }
                val invocation = acceptedGeneral("sign", generalFields(input, "CAdES") + ("algorithm" to "SHA256"))
                var wire: String? = null
                NativeAfirmaOperation(invocation, AfirmaResultTransport { _, _, result ->
                    wire = result
                    AfirmaDeliveryResult.ACKNOWLEDGED
                }, clock).use { operation ->
                    assertTrue(operation.certificateCompatible(identity))
                    assertEquals("SHA256withECDSA", operation.detailsForIdentity(identity).algorithm)
                    assertEquals(AfirmaDeliveryResult.ACKNOWLEDGED, operation.execute(identity) {})
                    assertTrue(NativeCadesEngine(clock = clock).verify(
                        AfirmaIntermediateCipher.decode(checkNotNull(wire).substringAfter('|'), null),
                        input, identity.certificate, algorithm, true))
                }
                val pdf = nativePadesFixture()
                val pades = NativePadesEngine(clock)
                val signedPdf = pades.sign(pdf, identity, algorithm) as LocalSignatureResult.Success
                signedPdf.signature.use { it.withBytes { signed ->
                    assertTrue(pades.verify(signed, pdf, identity.certificate, algorithm))
                } }
                val xades = NativeXadesEngine(clock)
                val options = NativeXadesOptions(NativeXadesPackaging.ENVELOPING, "application/octet-stream", null)
                val signedXml = xades.sign(input, identity, algorithm, options) as LocalSignatureResult.Success
                signedXml.signature.use { it.withBytes { signed ->
                    assertTrue(xades.verify(signed, input, identity.certificate, algorithm, options))
                } }
                for (other in listOf(syntheticEcIdentity(), syntheticEcIdentity("secp384r1"), syntheticEcIdentity("secp224r1"))) {
                    val mismatch = UnlockedIdentity(opaque, other.certificate, other.chain, other.summary)
                    val wrongInvocation = acceptedGeneral("sign", generalFields(input, "CAdES") + ("algorithm" to "SHA256"))
                    NativeAfirmaOperation(wrongInvocation, AfirmaResultTransport { _, _, _ ->
                        error("Incompatible key must not reach transport")
                    }, generalClockFor(mismatch)).use { operation ->
                        assertFalse(operation.certificateCompatible(mismatch))
                        assertTrue(runCatching { operation.execute(mismatch) { error("No consent") } }.isFailure)
                    }
                }
            }
        } finally {
            Security.removeProvider(provider.name)
        }
    }

    interface ProviderHandle : PrivateKey {
        val delegate: PrivateKey
    }

    class OpaqueEcHandle(override val delegate: PrivateKey) : ProviderHandle {
        override fun getAlgorithm() = "EC"
        override fun getFormat(): String? = null
        override fun getEncoded(): ByteArray = throw AssertionError("Opaque key export")
    }

    class OpaqueEcInterface(override val delegate: ECPrivateKey) : ProviderHandle, ECPrivateKey {
        override fun getAlgorithm() = "EC"
        override fun getFormat(): String? = null
        override fun getEncoded(): ByteArray = throw AssertionError("Opaque key export")
        override fun getParams(): ECParameterSpec = delegate.params
        override fun getS(): BigInteger = throw AssertionError("Opaque scalar access")
    }

    @Suppress("DEPRECATION")
    class OpaqueEcProvider : Provider("FirmaMobileOpaqueTest", 1.0, "Test-only opaque ECDSA provider") {
        init {
            put("Signature.SHA256withECDSA", OpaqueEcSignature::class.java.name)
            put("Signature.SHA256withECDSA SupportedKeyClasses", ProviderHandle::class.java.name)
        }
    }

    class OpaqueEcSignature : SignatureSpi() {
        private val signature = Signature.getInstance("SHA256withECDSA", BundledBouncyCastle.provider)
        override fun engineInitSign(privateKey: PrivateKey) {
            val handle = privateKey as? ProviderHandle ?: throw InvalidKeyException("Not a provider-owned handle")
            signature.initSign(handle.delegate)
        }
        override fun engineInitVerify(publicKey: PublicKey) = signature.initVerify(publicKey)
        override fun engineUpdate(b: Byte) = signature.update(b)
        override fun engineUpdate(b: ByteArray, off: Int, len: Int) = signature.update(b, off, len)
        override fun engineSign(): ByteArray = signature.sign()
        override fun engineVerify(sigBytes: ByteArray): Boolean = signature.verify(sigBytes)
        @Deprecated("Legacy JCA SPI")
        override fun engineSetParameter(param: String, value: Any) = throw UnsupportedOperationException()
        @Deprecated("Legacy JCA SPI")
        override fun engineGetParameter(param: String): Any = throw UnsupportedOperationException()
    }
}
