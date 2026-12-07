package dev.junta.firmamobile

import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import dev.junta.firmamobile.afirma.servlet.NativeCadesEngine
import dev.junta.firmamobile.afirma.servlet.NativePadesEngine
import dev.junta.firmamobile.afirma.servlet.NativeXadesEngine
import dev.junta.firmamobile.afirma.servlet.NativeXadesOptions
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.certificate.CertificateErrorCode
import dev.junta.firmamobile.certificate.CertificateLoadResult
import dev.junta.firmamobile.certificate.Pkcs12Loader
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.BouncyCastleCadesSigner
import dev.junta.firmamobile.signing.JcaLocalSignatureEngine
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SoftwareEcSignatureAlgorithm
import dev.junta.firmamobile.signing.SoftwareEcSignatureEngine
import dev.junta.firmamobile.signing.SoftwareEcSignatureRequest
import dev.junta.firmamobile.signing.SoftwareEcSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.XsigCertificateTrust
import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import java.util.Random
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.runBlocking
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Local integrity round trips, not trust-chain validation or a live portal test.
 * Only fixture payloads are seeded; ephemeral RSA and EC keys are generated normally.
 * In default QA these are functional tests. Only the explicit release lane checks
 * the installed APK digest against the artifact built with release minification.
 */
@RunWith(AndroidJUnit4::class)
class ReleaseCryptoSmokeInstrumentedTest {
    private val now = Instant.parse("2030-01-02T03:04:05Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val identity by lazy { loadIdentity(syntheticPkcs12()) }
    private val sha2 = listOf(SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA384_WITH_RSA,
        SigningAlgorithm.SHA512_WITH_RSA)

    @Before
    fun checkTargetWhenReleaseEvidenceIsRequested() {
        val expected = InstrumentationRegistry.getArguments().getString("releaseApkSha256") ?: return
        assertTrue("Expected a complete release APK SHA-256", expected.matches(Regex("[0-9a-f]{64}")))
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("dev.junta.firmamobile", target.packageName)
        assertFalse("A debuggable APK is not release evidence",
            (target.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        val digest = MessageDigest.getInstance("SHA-256")
        File(target.applicationInfo.sourceDir).inputStream().use { input ->
            val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                digest.update(chunk, 0, count)
            }
        }
        assertEquals(expected, digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) })
    }

    @Test
    fun detachedCadesAcceptsOnlyTheOriginalPayload() {
        val signer = BouncyCastleCadesSigner(clock = clock)
        sha2.forEachIndexed { index, algorithm ->
            val payload = fixture(index)
            val signature = bytes(signer.signDetached(payload, identity, algorithm))
            val valid = OfflineCmsVerifier.verify(signature, payload)
            assertEquals(algorithm.name, OfflineCmsStatus.VERIFIED, valid.status)
            assertEquals(1, valid.verifiedSigners)
            assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(signature, changed(payload)).status)
        }
    }

    @Test
    fun padesPreservesThePdfPrefixAndDetectsAChangedSignedByte() {
        val original = syntheticPdf()
        val signer = NativePadesEngine(clock = clock)
        for (algorithm in sha2) {
            val signed = bytes(signer.sign(original, identity, algorithm))
            assertArrayEquals(original, signed.copyOf(original.size))
            val valid = OfflinePadesVerifier.verify(signed)
            assertEquals(algorithm.name, OfflineCmsStatus.VERIFIED, valid.status)
            assertEquals(1, valid.verifiedSigners)
            // Change the PDF header minor version, preserving length, xref and signature ranges.
            assertTrue(original.copyOfRange(0, 7).contentEquals("%PDF-1.".toByteArray(Charsets.US_ASCII)))
            val changed = signed.copyOf().apply { this[7] = if (this[7] == '4'.code.toByte()) '5'.code.toByte() else '4'.code.toByte() }
            assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(changed).status)
        }
    }

    @Test
    fun externallyDetachedXadesRequiresTheMatchingOriginalWithoutNetwork() {
        val signer = NativeXadesEngine(clock)
        val format = NativeXadesOptions(NativeXadesPackaging.EXTERNALLY_DETACHED, "application/octet-stream", null)
        sha2.forEachIndexed { index, algorithm ->
            val payload = fixture(index)
            val signature = bytes(signer.sign(payload, identity, algorithm, format))
            val valid = XsigVerifier.verify(signature, payload)
            assertEquals(algorithm.name, XsigCryptographicStatus.VERIFIED, valid.cryptographicStatus)
            assertEquals(XsigCertificateTrust.NOT_EVALUATED, valid.certificateTrust)
            assertEquals(XsigCryptographicStatus.ORIGINAL_REQUIRED, XsigVerifier.verify(signature, null).cryptographicStatus)
            assertEquals(XsigCryptographicStatus.INVALID, XsigVerifier.verify(signature, changed(payload)).cryptographicStatus)
        }
    }

    @Test
    fun pkcs12ImportRejectsWrongPasswordAndMalformedBytes() {
        val encoded = syntheticPkcs12()
        try {
            val wrong = load(encoded, "incorrect".toCharArray())
            assertTrue(wrong is CertificateLoadResult.Failure)
            val malformed = load(byteArrayOf(1, 2, 3), password())
            assertEquals(CertificateLoadResult.Failure(CertificateErrorCode.INVALID_PKCS12_FILE), malformed)
            // Fixed-seed corrupt envelopes must never yield a private-key identity.
            repeat(8) { index ->
                val corrupt = fixture(index).apply { this[0] = 0 }
                assertTrue(load(corrupt, password()) is CertificateLoadResult.Failure)
            }
        } finally {
            encoded.fill(0)
        }
    }

    @Test
    fun importedEcKeysSignDerButRsaAdaptersRejectThem() {
        val engine = SoftwareEcSignatureEngine()
        for (algorithm in SoftwareEcSignatureAlgorithm.entries) {
            val ec = loadIdentity(syntheticPkcs12(algorithm))
            repeat(3) { index ->
                val payload = fixture(index)
                val result = ec.withPrivateKey {
                    engine.sign(payload, SoftwareEcSignatureRequest(it, ec.certificate, algorithm))
                }
                assertTrue(result is SoftwareEcSignatureResult.Success)
                val der = (result as SoftwareEcSignatureResult.Success).derSignature
                assertTrue(engine.verify(payload, der, ec.certificate, algorithm))
                assertFalse(engine.verify(changed(payload), der, ec.certificate, algorithm))
                assertRsaAdaptersReject(ec, payload, sha2[index])
            }
        }
    }

    private fun assertRsaAdaptersReject(ec: UnlockedIdentity, payload: ByteArray, algorithm: SigningAlgorithm) {
        val format = NativeXadesOptions(NativeXadesPackaging.EXTERNALLY_DETACHED, "application/octet-stream", null)
        assertTrue(JcaLocalSignatureEngine().sign(payload, ec, algorithm) is LocalSignatureResult.Failure)
        assertTrue(BouncyCastleCadesSigner(clock = clock).signDetached(payload, ec, algorithm) is LocalSignatureResult.Failure)
        assertTrue(
            NativeCadesEngine(clock = clock).sign(payload, ec, algorithm, detached = true) is LocalSignatureResult.Failure,
        )
        assertTrue(NativePadesEngine(clock = clock).sign(syntheticPdf(), ec, algorithm) is LocalSignatureResult.Failure)
        assertTrue(NativeXadesEngine(clock).sign(payload, ec, algorithm, format) is LocalSignatureResult.Failure)
    }

    private fun syntheticPdf() = ByteArrayOutputStream().use { out ->
        PDDocument().use { pdf -> pdf.addPage(PDPage()); pdf.save(out) }
        out.toByteArray()
    }

    private fun password() = "synthetic-smoke-only".toCharArray()

    private fun load(encoded: ByteArray, password: CharArray): CertificateLoadResult = try {
        runBlocking { Pkcs12Loader(clock = clock).load(encoded.inputStream(), encoded.size.toLong(), password) }
    } finally {
        password.fill('\u0000')
    }

    private fun loadIdentity(encoded: ByteArray): UnlockedIdentity = try {
        val result = load(encoded, password())
        assertTrue("Synthetic PKCS12 import failed: $result", result is CertificateLoadResult.Success)
        (result as CertificateLoadResult.Success).identity
    } finally {
        encoded.fill(0)
    }

    private fun fixture(index: Int) = ByteArray(768 + index).also { Random(4736L + index).nextBytes(it) }

    private fun changed(bytes: ByteArray) = bytes.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }

    private fun bytes(result: LocalSignatureResult): ByteArray {
        assertTrue("Synthetic signing failed: $result", result is LocalSignatureResult.Success)
        return (result as LocalSignatureResult.Success).signature.use { it.withBytes { value -> value.copyOf() } }
    }

    private fun syntheticPkcs12(ec: SoftwareEcSignatureAlgorithm? = null): ByteArray {
        val provider = BouncyCastleProvider()
        val pair = if (ec == null) {
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        } else {
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(ec.namedCurve)) }.generateKeyPair()
        }
        val name = X500Principal("CN=Firma Mobile synthetic smoke")
        val from = now.minusSeconds(3600)
        val until = now.plusSeconds(3600)
        val signed = JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date.from(from), Date.from(until), name,
            pair.public).build(JcaContentSignerBuilder(ec?.jcaName ?: "SHA256withRSA").setProvider(provider).build(pair.private))
        val certificate = JcaX509CertificateConverter().setProvider(provider).getCertificate(signed)
        val password = password()
        return try {
            val store = KeyStore.getInstance("PKCS12").apply {
                load(null, password)
                setKeyEntry("smoke", pair.private, password, arrayOf(certificate))
            }
            ByteArrayOutputStream().use { output -> store.store(output, password); output.toByteArray() }
        } finally {
            password.fill('\u0000')
        }
    }
}
