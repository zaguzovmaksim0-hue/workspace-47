package dev.junta.firmamobile.certificate

import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.bouncycastle.asn1.pkcs.EncryptedData
import org.bouncycastle.asn1.pkcs.PBES2Parameters
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.pkcs.PKCS12PfxPdu
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only synthetic containers; fixtures identify their actual wire encryption, not the file extension. */
class Pkcs12ContainerCompatibilityTest {
    private val loader = Pkcs12Loader(clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC))
    private val bc = BouncyCastleProvider()

    @Test fun modernAndLegacyEnvelopeEncodingsPreserveTheSelectedLeafAndRejectWrongPasswords() = runBlocking {
        val rng = Random(860512)
        val encodings = listOf("platform" to "2.16.840.1.101.3.4.1.42",
            "PKCS12-3DES-40RC2" to "1.2.840.113549.1.12.1.6", "PKCS12-3DES-3DES" to "1.2.840.113549.1.12.1.3")
        val sources = listOf(TestCertificateFactory.validRsa()) +
            listOf("secp256r1", "secp384r1", "secp521r1").map(TestCertificateFactory::ecIdentity)
        try {
            for (source in sources.shuffled(rng)) {
                for ((variant, expectedOid) in encodings.shuffled(rng)) {
                    checkEnvelope(source, variant, expectedOid)
                }
            }
        } finally {
            sources.forEach { it.fill(0) }
        }
    }

    private suspend fun checkEnvelope(source: ByteArray, variant: String, expectedOid: String) {
        val password = TestCertificateFactory.password()
        val invalidPassword = "synthetic-wrong-password".toCharArray()
        var bytes: ByteArray? = null
        try {
            val original = KeyStore.getInstance("PKCS12").apply { load(source.inputStream(), password) }
            val alias = original.aliases().toList().single { original.isKeyEntry(it) }
            val store = if (variant == "platform") KeyStore.getInstance("PKCS12") else KeyStore.getInstance(variant, bc)
            store.load(null, password)
            store.setKeyEntry("synthetic", original.getKey(alias, password), password, original.getCertificateChain(alias))
            val encoded = ByteArrayOutputStream().use { out -> store.store(out, password); out.toByteArray() }
            bytes = encoded
            assertEquals(expectedOid, certificateEncryption(encoded))
            val ok = loader.load(encoded.inputStream(), encoded.size.toLong(), password) as CertificateLoadResult.Success
            assertArrayEquals(original.getCertificate(alias).encoded, ok.identity.certificate.encoded)
            val bad = loader.load(encoded.inputStream(), encoded.size.toLong(), invalidPassword)
            assertTrue(bad is CertificateLoadResult.Failure)
        } finally {
            bytes?.fill(0)
            password.fill('\u0000')
            invalidPassword.fill('\u0000')
        }
    }

    private fun certificateEncryption(bytes: ByteArray): String {
        val encrypted = PKCS12PfxPdu(bytes).contentInfos.single { it.contentType == PKCSObjectIdentifiers.encryptedData }
        val identifier = EncryptedData.getInstance(encrypted.content).encryptionAlgorithm
        return if (identifier.algorithm == PKCSObjectIdentifiers.id_PBES2) {
            PBES2Parameters.getInstance(identifier.parameters).encryptionScheme.algorithm.id
        } else identifier.algorithm.id
    }
}
