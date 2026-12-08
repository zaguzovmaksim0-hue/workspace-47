package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.afirma.servlet.NativePdfSignatureHistory
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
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
import org.junit.Assert.*
import org.junit.Test

class OfflinePadesTimestampTest {
    @Test fun cmsDssAndTimestampVerifyIntegrityButCannotBeCosigned() {
        val signed = OfflinePadesVerifierTest.signedPdf()
        val withDss = OfflinePadesVerifierTest.appendRevision(signed, listOf(
            1 to "<< /Type /Catalog /Pages 2 0 R /DSS 8 0 R /AcroForm << /Fields [5 0 R] /SigFlags 3 >> >>",
            8 to "<< /Certs [] /OCSPs [] /CRLs [] /VRI << >> >>",
        ), "", 9)
        val pdf = timestamped(withDss)
        val result = OfflinePadesVerifier.verify(pdf)
        assertEquals(OfflineCmsStatus.VERIFIED, result.status)
        assertEquals(1, result.verifiedSigners)
        assertTrue(result.document!!.signatures.single().verified)
        assertFalse(result.document.unsignedChanges)
        PDDocument.load(pdf).use { assertNull(NativePdfSignatureHistory.inspect(pdf, it)) }
    }

    @Test fun seededMutationsOfCmsAndTimestampCoveredBytesAreInvalid() {
        val pdf = timestamped(OfflinePadesVerifierTest.signedPdf())
        val text = pdf.toString(Charsets.US_ASCII)
        val random = Random(260207)
        for (marker in listOf("synthetic", "Validation evidence")) {
            val start = text.indexOf(marker)
            assertTrue(start >= 0)
            repeat(8) {
                val mutated = pdf.copyOf()
                val at = start + random.nextInt(marker.length)
                mutated[at] = (mutated[at].toInt() xor 1).toByte()
                assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(mutated).status)
            }
        }
        val gap = text.lastIndexOf("/Contents <") + "/Contents <".length
        val corrupted = pdf.copyOf().apply { this[gap] = 'f'.code.toByte() }
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(corrupted).status)
    }

    @Test fun freshTimestampDoesNotHideAlreadyBrokenCms() {
        val broken = OfflinePadesVerifierTest.signedPdf().apply {
            this[toString(Charsets.US_ASCII).indexOf("synthetic")] = 'S'.code.toByte()
        }
        val result = OfflinePadesVerifier.verify(timestamped(broken))
        assertEquals(OfflineCmsStatus.INVALID, result.status)
        assertFalse(result.document!!.signatures.single().verified)
    }

    @Test fun unknownSubFilterDoesNotOverrideFailedSupportedCms() {
        val good = OfflinePadesVerifierTest.signedPdf()
        val unsupported = appendSignature(good, "Sig", "unsupported.profile") { byteArrayOf(1, 2, 3) }
        assertEquals(OfflineCmsStatus.UNSUPPORTED, OfflinePadesVerifier.verify(unsupported).status)
        val bad = unsupported.copyOf().apply {
            this[toString(Charsets.US_ASCII).indexOf("synthetic")] = 'S'.code.toByte()
        }
        assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(bad).status)
    }

    @Test fun rsaAndAllSupportedEcCurvesVerifyTimestampChains() {
        val cases = listOf("secp256r1" to "SHA256withECDSA", "secp384r1" to "SHA384withECDSA",
            "secp521r1" to "SHA512withECDSA")
        for ((curve, algorithm) in cases) {
            val key = KeyPairGenerator.getInstance("EC").apply {
                initialize(java.security.spec.ECGenParameterSpec(curve))
            }.generateKeyPair()
            val pdf = OfflinePadesVerifierTest.signedPdf(signingKey = key, signatureAlgorithm = algorithm)
            assertEquals(OfflineCmsStatus.VERIFIED, OfflinePadesVerifier.verify(timestamped(pdf, tsa(curve, algorithm))).status)
        }
    }

    @Test fun nonTimestampCmsCannotMasqueradeAsRfc3161() {
        val signed = OfflinePadesVerifierTest.signedPdf()
        val random = Random(260609)
        repeat(8) {
            val bad = appendSignature(signed, "DocTimeStamp", "ETSI.RFC3161") {
                val fixture = OfflineCadesFixtures()
                fixture.signed(fixture.binding())
            }
            assertEquals(OfflineCmsStatus.INVALID, OfflinePadesVerifier.verify(bad).status)
            val unknown = appendSignature(signed, "Sig", "unknown.${random.nextInt(100000)}") {
                byteArrayOf(1, 2, 3)
            }
            assertEquals(OfflineCmsStatus.UNSUPPORTED, OfflinePadesVerifier.verify(unknown).status)
        }
    }

    private fun timestamped(previous: ByteArray, generator: TimeStampTokenGenerator = tsa): ByteArray = appendSignature(
        previous, "DocTimeStamp", "ETSI.RFC3161",
    ) { content ->
        val request = TimeStampRequestGenerator().apply { setCertReq(true) }.generate(
            NISTObjectIdentifiers.id_sha256, MessageDigest.getInstance("SHA-256").digest(content),
        )
        generator.generate(request, BigInteger.ONE, Date(1_767_225_600_000L)).encoded
    }

    private fun appendSignature(
        previous: ByteArray,
        type: String,
        subFilter: String,
        encode: (ByteArray) -> ByteArray,
    ): ByteArray {
        val placeholder = "0".repeat(16_384)
        val dictionary = "<< /Type /$type /Filter /Adobe.PPKLite /SubFilter /$subFilter " +
            "/ByteRange [${"0".repeat(43)}] /Contents <$placeholder> >>"
        val pdf = OfflinePadesVerifierTest.appendRevision(previous, listOf(
            1 to "<< /Type /Catalog /Pages 2 0 R /DSS 8 0 R /AcroForm << /Fields [5 0 R 7 0 R] /SigFlags 3 >> >>",
            6 to dictionary,
            7 to "<< /Type /Annot /Subtype /Widget /FT /Sig /T (Timestamp) /V 6 0 R /Rect [0 0 0 0] >>",
            8 to "<< /Certs [] /OCSPs [] /CRLs [] /VRI << >> /Marker (Validation evidence) >>",
        ), "", 9)
        val text = pdf.toString(Charsets.US_ASCII)
        val gap = text.lastIndexOf("<$placeholder>")
        val end = gap + placeholder.length + 2
        "0 $gap $end ${pdf.size - end}".padEnd(43).toByteArray().copyInto(
            pdf, text.lastIndexOf("/ByteRange [") + 12,
        )
        val der = encode(pdf.copyOfRange(0, gap) + pdf.copyOfRange(end, pdf.size))
        der.joinToString("") { "%02x".format(it) }.padEnd(placeholder.length, '0')
            .toByteArray().copyInto(pdf, gap + 1)
        return pdf
    }

    companion object {
        private val tsa by lazy { tsa(null, "SHA256withRSA") }

        private fun tsa(curve: String?, algorithm: String): TimeStampTokenGenerator {
            val key = if (curve == null) {
                KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            } else {
                KeyPairGenerator.getInstance("EC").apply {
                    initialize(java.security.spec.ECGenParameterSpec(curve))
                }.generateKeyPair()
            }
            val name = X500Name("CN=Synthetic TSA")
            val cert = JcaX509v3CertificateBuilder(
                name, BigInteger.ONE, Date(0), Date(4_102_444_800_000L), name, key.public,
            ).addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
                .build(JcaContentSignerBuilder(algorithm).build(key.private))
            val digest = JcaDigestCalculatorProviderBuilder().build()
            val signer = JcaSignerInfoGeneratorBuilder(digest).build(
                JcaContentSignerBuilder(algorithm).build(key.private), cert,
            )
            return TimeStampTokenGenerator(
                signer, digest.get(org.bouncycastle.asn1.x509.AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
                ASN1ObjectIdentifier("1.2.3.4"),
            ).apply { addCertificates(CollectionStore(listOf(cert))) }
        }
    }
}
