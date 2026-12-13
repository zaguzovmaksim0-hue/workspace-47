package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.afirma.servlet.NativePdfSignatureHistory
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationOutcome
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationPresentation
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationState
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationWorker
import dev.junta.firmamobile.ui.offlineverification.SyntheticOfflineDocument
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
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
        assertTrue(result.document.verifiedTrailingTimestampCoverage)
        assertTrue(result.document.signatures.single().laterChanges)
        val presentation = OfflineVerificationPresentation.from(OfflineVerificationState(
            outcome = OfflineVerificationOutcome.VERIFIED,
            verifiedSigners = result.verifiedSigners,
            document = result.document,
        ))!!
        assertEquals(OfflineVerificationOutcome.VERIFIED, presentation.nextStep)
        assertTrue(presentation.positive)
        PDDocument.load(pdf).use { assertNull(NativePdfSignatureHistory.inspect(pdf, it)) }
    }

    @Test fun workerAndPresentationKeepVerifiedTimestampCoverageSeparateFromSignerRevision() = runTest {
        val rsa = timestamped(OfflinePadesVerifierTest.signedPdf())
        val key = KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val ec = timestamped(
            OfflinePadesVerifierTest.signedPdf(signingKey = key, signatureAlgorithm = "SHA256withECDSA"),
            tsa("secp256r1", "SHA256withECDSA"),
        )
        for (pdf in listOf(rsa, ec)) {
            val state = workerState(pdf)
            assertEquals(OfflineVerificationOutcome.VERIFIED, state.outcome)
            assertEquals(1, state.verifiedSigners)
            val document = checkNotNull(state.document)
            assertTrue(document.verifiedTrailingTimestampCoverage)
            assertTrue(document.signatures.single().laterChanges)
            val presentation = checkNotNull(OfflineVerificationPresentation.from(state))
            assertEquals(OfflineVerificationOutcome.VERIFIED, presentation.nextStep)
            assertTrue(presentation.positive)
        }
    }

    @Test fun workerAndPresentationRejectSeededTrailingChangesAndTamperedTimestamp() = runTest {
        val pdf = timestamped(OfflinePadesVerifierTest.signedPdf())
        val text = pdf.toString(Charsets.US_ASCII)
        val gap = text.lastIndexOf("/Contents <") + "/Contents <".length
        val marker = "Validation evidence"
        val coveredOffset = text.lastIndexOf(marker)
        assertTrue(coveredOffset >= 0)
        val random = Random(260608)
        repeat(8) {
            val trailing = pdf + "\n% unsigned ${random.nextInt()}\n".toByteArray()
            assertInvalidWorkerPresentation(trailing)
            val tampered = pdf.copyOf().apply {
                // Corrupt the DER header, leaving the PDF byte range and covered content unchanged.
                this[gap] = 'f'.code.toByte()
                this[gap + 1] = "0123456789abcdef"[random.nextInt(16)].code.toByte()
            }
            assertInvalidWorkerPresentation(tampered)
            val brokenImprint = pdf.copyOf().apply {
                val at = coveredOffset + random.nextInt(marker.length)
                this[at] = (this[at].toInt() xor 1).toByte()
            }
            assertInvalidWorkerPresentation(brokenImprint)
        }
        val unsignedRevision = OfflinePadesVerifierTest.appendRevision(
            pdf, listOf(9 to "<< /Title (Unsigned later revision) >>"), "/Info 9 0 R", 10,
        )
        assertInvalidWorkerPresentation(unsignedRevision)
    }

    private suspend fun assertInvalidWorkerPresentation(pdf: ByteArray) {
        val state = workerState(pdf)
        assertEquals(OfflineVerificationOutcome.INVALID, state.outcome)
        assertFalse(state.document?.verifiedTrailingTimestampCoverage == true)
        val presentation = checkNotNull(OfflineVerificationPresentation.from(state))
        assertEquals(OfflineVerificationOutcome.INVALID, presentation.nextStep)
        assertFalse(presentation.positive)
    }

    private suspend fun workerState(pdf: ByteArray): OfflineVerificationState {
        val completion = OfflineVerificationWorker.verify(SyntheticOfflineDocument(pdf), null) { _, _ ->
            error("PDF must not reach the CMS worker")
        }
        return OfflineVerificationState(
            outcome = completion.outcome, verifiedSigners = completion.verifiedSigners, document = completion.document,
        )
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
        assertFalse(result.document.verifiedTrailingTimestampCoverage)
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

    internal fun timestamped(
        previous: ByteArray,
        generator: TimeStampTokenGenerator = tsa,
        evidence: List<Pair<Int, String>> = emptyList(),
    ): ByteArray = appendSignature(
        previous, "DocTimeStamp", "ETSI.RFC3161", evidence,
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
        evidence: List<Pair<Int, String>> = emptyList(),
        encode: (ByteArray) -> ByteArray,
    ): ByteArray {
        val placeholder = "0".repeat(16_384)
        val dictionary = "<< /Type /$type /Filter /Adobe.PPKLite /SubFilter /$subFilter " +
            "/ByteRange [${"0".repeat(43)}] /Contents <$placeholder> >>"
        val fields = PDDocument.load(previous).use { it.signatureDictionaries.size }
        val sig = 4 + 2 * fields
        val widget = sig + 1
        val dss = sig + 2
        val refs = (0..fields).joinToString(" ") { "${5 + 2 * it} 0 R" }
        val validation = evidence.ifEmpty {
            listOf(dss to "<< /Certs [] /OCSPs [] /CRLs [] /VRI << >> /Marker (Validation evidence) >>")
        }
        val revision = listOf(
            1 to "<< /Type /Catalog /Pages 2 0 R /DSS $dss 0 R /AcroForm << /Fields [$refs] /SigFlags 3 >> >>",
            sig to dictionary,
            widget to "<< /Type /Annot /Subtype /Widget /FT /Sig /T (Timestamp) /V $sig 0 R /Rect [0 0 0 0] >>",
        ) + validation
        val pdf = OfflinePadesVerifierTest.appendRevision(previous, revision, "", revision.maxOf { it.first } + 1)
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
