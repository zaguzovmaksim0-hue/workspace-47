package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.network.TrustedOrigin
import java.net.URI
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AccedaPadesAdapterTest {
    private val identity = syntheticIdentity()
    private val clock = Clock.fixed(Instant.parse("2030-01-02T03:04:05Z"), ZoneOffset.UTC)
    private val adapter = AccedaPadesAdapter(clock)

    private val samplePdf = (
        "%PDF-1.4\n" +
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n" +
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n" +
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>\nendobj\n" +
            "xref\n0 4\n0000000000 65535 f \n0000000009 00000 n \n0000000058 00000 n \n0000000115 00000 n \n" +
            "trailer\n<< /Size 4 /Root 1 0 R >>\nstartxref\n186\n%%EOF\n"
        ).toByteArray(Charsets.US_ASCII)

    private val samplePdfWithExistingAcroForm = (
        "%PDF-1.4\n" +
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R /AcroForm 4 0 R >>\nendobj\n" +
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n" +
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots [ 5 0 R ] >>\nendobj\n" +
            "4 0 obj\n<< /Fields [ 5 0 R ] /SigFlags 1 >>\nendobj\n" +
            "5 0 obj\n<< /FT /Tx /Type /Annot /Subtype /Widget /Rect [ 10 10 100 30 ] /T (ExistingTextField) >>\nendobj\n" +
            "xref\n0 6\n" +
            "0000000000 65535 f \n" +
            "0000000009 00000 n \n" +
            "0000000074 00000 n \n" +
            "0000000131 00000 n \n" +
            "0000000220 00000 n \n" +
            "0000000271 00000 n \n" +
            "trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n376\n%%EOF\n"
        ).toByteArray(Charsets.US_ASCII)

    @Test
    fun producesSha1PadesDetachedSignatureForPdfPayload() = runTest {
        val document = samplePdf.copyOf()
        val request = request(document.copyOf())
        val prepared = adapter.prepare(request, identity.chain) as ProtocolPrepareResult.Success
        val local = prepared.preSign.withBytesToSign { signedAttributes ->
            JcaLocalSignatureEngine().sign(
                signedAttributes,
                identity,
                SigningAlgorithm.SHA1_WITH_RSA,
            )
        } as LocalSignatureResult.Success

        val completed = adapter.complete(request, prepared.preSign, local.signature)
            as ProtocolCompletionResult.Success
        val result = completed.signature.withBytes { it.copyOf() }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded)

        assertTrue(result.isNotEmpty())
        assertTrue(result.size > document.size)
        assertTrue(
            PadesDetachedCodec.validate(
                signatureDocument = result,
                expectedCertificateFingerprint = fingerprint,
                signingAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
            ),
        )

        val resultText = String(result, Charsets.ISO_8859_1)
        assertTrue(resultText.contains("/AcroForm"))
        assertTrue(resultText.contains("/Fields"))
        assertTrue(resultText.contains("/SigFlags 3"))
        assertTrue(resultText.contains("/FT /Sig"))
        assertTrue(resultText.contains("/Widget"))
        assertTrue(resultText.contains("/Annots"))
        assertTrue(resultText.contains("/Type /Sig"))
        assertTrue(resultText.contains("/Filter /Adobe.PPKLite"))
        assertTrue(resultText.contains("/SubFilter /ETSI.CAdES.detached"))
        assertTrue(resultText.contains("/ByteRange [ 0 "))

        completed.signature.close()
        local.signature.close()
        prepared.preSign.close()
        request.close()
        result.fill(0)
        document.fill(0)
        fingerprint.fill(0)
    }

    @Test
    fun supportsPdfWithExistingAcroFormAndAnnots() = runTest {
        val document = samplePdfWithExistingAcroForm.copyOf()
        val request = request(document.copyOf())
        val prepared = adapter.prepare(request, identity.chain) as ProtocolPrepareResult.Success
        val local = prepared.preSign.withBytesToSign { signedAttributes ->
            JcaLocalSignatureEngine().sign(
                signedAttributes,
                identity,
                SigningAlgorithm.SHA1_WITH_RSA,
            )
        } as LocalSignatureResult.Success

        val completed = adapter.complete(request, prepared.preSign, local.signature)
            as ProtocolCompletionResult.Success
        val result = completed.signature.withBytes { it.copyOf() }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded)

        assertTrue(result.isNotEmpty())
        assertTrue(
            PadesDetachedCodec.validate(
                signatureDocument = result,
                expectedCertificateFingerprint = fingerprint,
                signingAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
            ),
        )

        val resultText = String(result, Charsets.ISO_8859_1)
        assertTrue(resultText.contains("/Fields [ 5 0 R"))
        assertTrue(resultText.contains("/Annots [ 5 0 R"))
        assertTrue(resultText.contains("/SigFlags 3"))

        completed.signature.close()
        local.signature.close()
        prepared.preSign.close()
        request.close()
        result.fill(0)
        document.fill(0)
        fingerprint.fill(0)
    }

    @Test
    fun rejectsOrphanSignatureDictionaryWithoutAcroform() {
        val orphanPdf = (
            "%PDF-1.4\n" +
                "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n" +
                "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n" +
                "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>\nendobj\n" +
                "4 0 obj\n<< /Type /Sig /Filter /Adobe.PPKLite /SubFilter /ETSI.CAdES.detached /ByteRange [ 0 0000000300 0000000400 0000000100 ] /Contents <0000> >>\nendobj\n" +
                "xref\n0 5\n0000000000 65535 f \n0000000009 00000 n \n0000000058 00000 n \n0000000115 00000 n \n0000000193 00000 n \n" +
                "trailer\n<< /Size 5 /Root 1 0 R >>\nstartxref\n340\n%%EOF\n"
            ).toByteArray(Charsets.US_ASCII)

        assertFalse(PadesDetachedCodec.validate(orphanPdf))
    }

    @Test
    fun rejectsMalformedXrefAndMissingAcroform() {
        assertFalse(PadesDetachedCodec.validate(ByteArray(0)))
        assertFalse(PadesDetachedCodec.validate("not a valid pdf".toByteArray()))

        val malformedXrefPdf = (
            "%PDF-1.4\n" +
                "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n" +
                "trailer\n<< /Size 2 /Root 1 0 R >>\nstartxref\n99999\n%%EOF\n"
            ).toByteArray(Charsets.US_ASCII)
        assertFalse(PadesDetachedCodec.validate(malformedXrefPdf))
    }

    @Test
    fun rejectsEveryContractMismatchAndInvalidPdfPayload() = runTest {
        assertFailure(request(profileId = "other-profile"), SigningErrorCode.UNSUPPORTED_PROTOCOL)
        assertFailure(request(origin = "https://sede.administracionespublicas.gob.es.evil.example"), SigningErrorCode.UNSUPPORTED_PROTOCOL)
        assertFailure(request(algorithm = SigningAlgorithm.SHA256_WITH_RSA), SigningErrorCode.UNSUPPORTED_PROTOCOL)
        assertFailure(request(algorithm = SigningAlgorithm.SHA512_WITH_RSA), SigningErrorCode.UNSUPPORTED_PROTOCOL)
        assertFailure(request(format = SigningFormat.CADES), SigningErrorCode.UNSUPPORTED_PROTOCOL)
        assertFailure(request(format = SigningFormat.XADES), SigningErrorCode.UNSUPPORTED_PROTOCOL)
        assertFailure(request(extraProperties = "format=CAdES"), SigningErrorCode.PROTOCOL_FAILED)
        assertFailure(request(ByteArray(0)), SigningErrorCode.PROTOCOL_FAILED)
        assertFailure(request("not a pdf document".toByteArray()), SigningErrorCode.PROTOCOL_FAILED)
    }

    @Test
    fun preSignStateZeroizesBuffersOnClose() {
        val dummyTemplate = byteArrayOf(1, 2, 3, 4)
        val dummyRange = byteArrayOf(5, 6, 7, 8)
        val dummyCms = byteArrayOf(9, 10, 11, 12)
        val dummyFp = byteArrayOf(13, 14, 15, 16)

        val state = PadesPreSignState(
            pdfTemplate = dummyTemplate,
            contentsStartOffset = 0,
            contentsHexLength = 4,
            byteRangeData = dummyRange,
            placeholderCms = dummyCms,
            signingCertificateFingerprint = dummyFp,
        )

        state.close()
        assertTrue(dummyTemplate.all { it == 0.toByte() })
        assertTrue(dummyRange.all { it == 0.toByte() })
        assertTrue(dummyCms.all { it == 0.toByte() })
        assertTrue(dummyFp.all { it == 0.toByte() })
    }

    @Test
    fun incrementalSignaturePreservesTheExistingRevisionAndItsLatin1Dictionaries() = runTest {
        val rng = Random(0xACCEDA)
        val labels = listOf("España", "Diputación", "Aragón", "A Coruña", "València", "Peñíscola")
        for (ending in listOf("", "\r", "\n", "\r\n")) {
            val label = labels[rng.nextInt(labels.size)]
            val original = documentWithLabel(label, ending)
            val first = signPdf(original)
            assertArrayEquals(original, first.copyOf(original.size))
            val revision = first.copyOfRange(original.size, first.size).toString(Charsets.ISO_8859_1)
            if (ending.isEmpty()) assertEquals(10.toByte(), first[original.size])
            assertTrue(revision.contains("/Title ($label)"))
            assertTrue(revision.contains("/Desc ($label)"))
            assertTrue(revision.contains("/ID [($label)($label)]"))
            val second = signPdf(first)
            assertArrayEquals(first, second.copyOf(first.size))
            assertTrue(PadesDetachedCodec.validate(first))
            assertTrue(PadesDetachedCodec.validate(second))
        }
    }

    @Test
    fun completionReleasesOwnedInputsEvenWhenThePrepareStateHasTheWrongType() = runTest {
        val rng = Random(0xACC0)
        repeat(5) {
            request().use { owner ->
                var closes = 0
                val state = object : PreSignState { override fun close() { closes++ } }
                val pre = PreSignResult(owner, rng.nextBytes(16), state)
                val local = LocalSignature(rng.nextBytes(32))
                assertEquals(
                    ProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED),
                    adapter.complete(owner, pre, local),
                )
                assertThrows(IllegalStateException::class.java) { local.withBytes {} }
                pre.close()
                assertEquals(1, closes)
            }
        }
    }

    private fun documentWithLabel(label: String, ending: String): ByteArray {
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val dicts = listOf(
            "/Type /Catalog /Pages 2 0 R /Title ($label)",
            "/Type /Pages /Kids [3 0 R] /Count 1",
            "/Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Desc ($label)",
        )
        dicts.forEachIndexed { index, dict ->
            offsets += body.length
            body.append("${index + 1} 0 obj\n<< $dict >>\nendobj\n")
        }
        val xref = body.length
        body.append("xref\n0 4\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size 4 /Root 1 0 R /ID [($label)($label)] >>\nstartxref\n$xref\n%%EOF$ending")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private suspend fun signPdf(document: ByteArray): ByteArray = request(document.copyOf()).use { owner ->
        val prepared = (adapter.prepare(owner, identity.chain) as ProtocolPrepareResult.Success).preSign
        val local = prepared.withBytesToSign {
            (JcaLocalSignatureEngine().sign(it, identity, SigningAlgorithm.SHA1_WITH_RSA) as LocalSignatureResult.Success).signature
        }
        val completed = adapter.complete(owner, prepared, local) as ProtocolCompletionResult.Success
        assertThrows(IllegalStateException::class.java) { local.withBytes {} }
        completed.signature.use { it.withBytes { bytes -> bytes.copyOf() } }
    }

    private suspend fun assertFailure(request: NormalizedSignRequest, code: SigningErrorCode) {
        val result = adapter.prepare(request, identity.chain) as ProtocolPrepareResult.Failure
        assertEquals(code, result.code)
        request.close()
    }

    private fun request(
        payload: ByteArray = samplePdf.copyOf(),
        extraProperties: String = AccedaPadesAdapter.EXPECTED_EXTRA_PROPERTIES,
        protocolId: SigningProtocolId = AccedaPadesAdapter.ID,
        profileId: String = AccedaPadesAdapter.PROFILE_ID,
        profileVersion: Int = AccedaPadesAdapter.PROFILE_VERSION,
        origin: String = AccedaPadesAdapter.INITIATOR_ORIGIN,
        algorithm: SigningAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
        format: SigningFormat = SigningFormat.PADES,
    ) = NormalizedSignRequest(
        requestId = UUID.fromString("123e4567-e89b-42d3-a456-426614174000"),
        protocolId = protocolId,
        context = SigningContext(
            profileId = profileId,
            profileVersion = profileVersion,
            origin = URI(origin).let { TrustedOrigin(it.scheme, it.host, 443) },
            navigationId = NavigationId("123e4567-e89b-42d3-a456-426614174001"),
            navigationEpoch = 7,
            observedAt = clock.instant(),
        ),
        algorithm = algorithm,
        format = format,
        safeDescription = AccedaPadesAdapter.SAFE_DESCRIPTION,
        payload = MiniAppletPayloadCodec.encode(payload, extraProperties),
    ).also { payload.fill(0) }
}
