package dev.junta.firmamobile.signing

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.network.TrustedOrigin
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PadesAdapterHardeningTest {
    private val identity = syntheticIdentity()
    private val clock = Clock.fixed(Instant.parse("2030-01-02T03:04:05Z"), ZoneOffset.UTC)
    private val accedaAdapter = AccedaPadesAdapter(clock)
    private val minecoAdapter = MinecoPadesAdapter(clock)

    @Test
    fun accedaIgnoresShadowedCatalogObjectInsideContentStream() = runTest {
        val pdf = pdfWithShadowedCatalogStream()
        val request = accedaRequest(pdf.copyOf())
        val prepared = accedaAdapter.prepare(request, identity.chain) as ProtocolPrepareResult.Success
        val local = prepared.preSign.withBytesToSign { signedAttributes ->
            JcaLocalSignatureEngine().sign(
                signedAttributes,
                identity,
                SigningAlgorithm.SHA1_WITH_RSA,
            )
        } as LocalSignatureResult.Success
        val completed = accedaAdapter.complete(request, prepared.preSign, local.signature)
            as ProtocolCompletionResult.Success
        val signedPdf = completed.signature.withBytes { it.copyOf() }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded)

        assertArrayEquals(pdf, signedPdf.copyOf(pdf.size))
        assertTrue(
            PadesDetachedCodec.validate(
                signatureDocument = signedPdf,
                expectedCertificateFingerprint = fingerprint,
                signingAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
            ),
        )

        completed.signature.close()
        local.signature.close()
        prepared.preSign.close()
        request.close()
        signedPdf.fill(0)
        fingerprint.fill(0)
    }

    @Test
    fun accedaRejectsCertifiedPermsAndXfaPdfs() = runTest {
        for (restricted in listOf(pdfWithPerms(), pdfWithXfa())) {
            val request = accedaRequest(restricted)
            val result = accedaAdapter.prepare(request, identity.chain) as ProtocolPrepareResult.Failure
            assertEquals(SigningErrorCode.PROTOCOL_FAILED, result.code)
            request.close()
        }
    }

    @Test
    fun accedaRejectsNonZeroGenerationObject() = runTest {
        val pdf = pdfWithNonZeroGenerationPage()
        val request = accedaRequest(pdf)
        val result = accedaAdapter.prepare(request, identity.chain) as ProtocolPrepareResult.Failure
        assertEquals(SigningErrorCode.PROTOCOL_FAILED, result.code)
        request.close()
    }

    @Test
    fun accedaPreservesExistingFormFieldsAndAnnotationsAcrossCoSignatures() = runTest {
        val initial = pdfWithIndirectAnnotsAndExistingField()
        val first = signAcceda(initial)
        val second = signAcceda(first)

        assertArrayEquals(initial, first.copyOf(initial.size))
        assertArrayEquals(first, second.copyOf(first.size))
        assertTrue(PadesDetachedCodec.validate(first))
        assertTrue(PadesDetachedCodec.validate(second))

        PDDocument.load(second).use { document ->
            assertEquals(2, document.signatureDictionaries.size)
            val acroForm = document.documentCatalog.cosObject
                .getDictionaryObject(COSName.ACRO_FORM) as COSDictionary
            val fields = acroForm.getDictionaryObject(COSName.FIELDS) as COSArray
            assertEquals(3, fields.size())
            val formFields = (0 until fields.size()).map { index ->
                val field = fields.getObject(index) as COSDictionary
                checkNotNull(field.getString(COSName.T))
            }
            assertTrue("ExistingTextField" in formFields)
            val annots = document.getPage(0).cosObject.getDictionaryObject(COSName.ANNOTS) as COSArray
            assertEquals(3, annots.size())
        }

        first.fill(0)
        second.fill(0)
    }

    @Test
    fun accedaPreservesFloatPrecisionAndControlBytesInStringsAcrossRoundTrip() = runTest {
        val pdf = pdfWithSmallFloatAndEscapedString()
        val signed = signAcceda(pdf)
        assertTrue(PadesDetachedCodec.validate(signed))

        PDDocument.load(signed).use { document ->
            val title = document.documentCatalog.cosObject.getDictionaryObject(COSName.TITLE) as COSString
            assertArrayEquals(
                "Line1\r\nLine2 (ok) \\ end".toByteArray(Charsets.ISO_8859_1),
                title.bytes,
            )
            val box = document.getPage(0).cosObject.getDictionaryObject(COSName.MEDIA_BOX) as COSArray
            assertEquals(0.00001f, (box.getObject(0) as COSNumber).floatValue(), 0.0f)
            assertEquals(612.25f, (box.getObject(2) as COSNumber).floatValue(), 0.0f)
        }
        signed.fill(0)
    }

    @Test
    fun accedaRejectsMalformedNonArrayAnnotsEntry() = runTest {
        val pdf = pdfWithMalformedAnnots()
        val request = accedaRequest(pdf)
        val result = accedaAdapter.prepare(request, identity.chain) as ProtocolPrepareResult.Failure
        assertEquals(SigningErrorCode.PROTOCOL_FAILED, result.code)
        request.close()
    }

    @Test
    fun accedaRejectsNonZeroTrailingPaddingAndDeepAsn1InContents() {
        assertArrayEquals(
            byteArrayOf(0x30, 0x00),
            PadesDetachedCodec.extractCmsDerFromPaddedHex("30000000"),
        )
        assertThrows(IllegalStateException::class.java) {
            PadesDetachedCodec.extractCmsDerFromPaddedHex("30000100")
        }

        // 40 nested ASN.1 SEQUENCE headers exceed NativeCmsBounds MAX_DEPTH (32).
        val nested = buildString {
            repeat(40) { index ->
                val innerLen = (39 - index) * 2
                append("30")
                append(String.format(Locale.US, "%02X", innerLen))
            }
        }
        assertThrows(IllegalStateException::class.java) {
            PadesDetachedCodec.extractCmsDerFromPaddedHex(nested)
        }
    }

    @Test
    fun accedaValidateRejectsTamperedNonZeroPaddingInsideSignedPdf() = runTest {
        val pdf = minimalPdf()
        val request = accedaRequest(pdf.copyOf())
        val prepared = accedaAdapter.prepare(request, identity.chain) as ProtocolPrepareResult.Success
        val local = prepared.preSign.withBytesToSign { signedAttributes ->
            JcaLocalSignatureEngine().sign(signedAttributes, identity, SigningAlgorithm.SHA1_WITH_RSA)
        } as LocalSignatureResult.Success
        val completed = accedaAdapter.complete(request, prepared.preSign, local.signature)
            as ProtocolCompletionResult.Success
        val signedPdf = completed.signature.withBytes { it.copyOf() }

        assertTrue(PadesDetachedCodec.validate(signedPdf))

        val tampered = injectNonZeroHexPadding(signedPdf)
        assertFalse(PadesDetachedCodec.validate(tampered))

        completed.signature.close()
        local.signature.close()
        prepared.preSign.close()
        request.close()
        signedPdf.fill(0)
        tampered.fill(0)
    }

    @Test
    fun miniAppletPreflightRejectsPermsXfaAndBlankSignatureFields() = runTest {
        val restrictedPdfs = listOf(pdfWithPerms(), pdfWithXfa(), pdfWithBlankSignatureField())
        for (restricted in restrictedPdfs) {
            val request = minecoRequest(restricted)
            val result = minecoAdapter.prepare(request, identity.chain) as ProtocolPrepareResult.Failure
            assertEquals(SigningErrorCode.PROTOCOL_FAILED, result.code)
            request.close()
        }
    }

    @Test
    fun miniAppletPostSignVerificationRejectsTamperedByteRangeAndPadding() = runTest {
        val sourcePdf = minimalPdf()
        val request = minecoRequest(sourcePdf.copyOf())
        val prepared = minecoAdapter.prepare(request, identity.chain) as ProtocolPrepareResult.Success
        val local = prepared.preSign.withBytesToSign { signedAttributes ->
            JcaLocalSignatureEngine().sign(signedAttributes, identity, SigningAlgorithm.SHA512_WITH_RSA)
        } as LocalSignatureResult.Success
        val completed = minecoAdapter.complete(request, prepared.preSign, local.signature)
            as ProtocolCompletionResult.Success
        val signedPdf = completed.signature.withBytes { it.copyOf() }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded)

        assertTrue(minecoAdapter.isValidSignedPdf(signedPdf, sourcePdf, emptyList(), fingerprint))

        // Appending unhashed trailing bytes after %%EOF must fail verification.
        val withTrailingBytes = signedPdf + "\n%trailing\n".toByteArray(Charsets.US_ASCII)
        assertFalse(minecoAdapter.isValidSignedPdf(withTrailingBytes, sourcePdf, emptyList(), fingerprint))

        // Smuggling a non-zero byte inside the /Contents hex padding must fail verification.
        val withSmuggledPadding = injectNonZeroHexPadding(signedPdf)
        assertFalse(minecoAdapter.isValidSignedPdf(withSmuggledPadding, sourcePdf, emptyList(), fingerprint))

        // Mismatched original PDF prefix must fail verification.
        val alteredOriginal = sourcePdf.copyOf().also { it[it.size - 1] = ' '.code.toByte() }
        assertFalse(minecoAdapter.isValidSignedPdf(signedPdf, alteredOriginal, emptyList(), fingerprint))

        // Wrong certificate fingerprint must fail verification.
        val wrongFingerprint = fingerprint.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        assertFalse(minecoAdapter.isValidSignedPdf(signedPdf, sourcePdf, emptyList(), wrongFingerprint))

        completed.signature.close()
        request.close()
        signedPdf.fill(0)
        withTrailingBytes.fill(0)
        withSmuggledPadding.fill(0)
        fingerprint.fill(0)
        wrongFingerprint.fill(0)
    }

    @Test
    fun miniAppletSupportsMultiRevisionCoSigningAndPreservesPriorSignature() = runTest {
        val sourcePdf = minimalPdf()
        val first = signMineco(sourcePdf)
        val second = signMineco(first)

        assertArrayEquals(sourcePdf, first.copyOf(sourcePdf.size))
        assertArrayEquals(first, second.copyOf(first.size))
        PDDocument.load(second).use { document ->
            assertEquals(2, document.signatureDictionaries.size)
        }

        first.fill(0)
        second.fill(0)
    }

    private suspend fun signAcceda(document: ByteArray): ByteArray = accedaRequest(document.copyOf()).use { owner ->
        val prepared = (accedaAdapter.prepare(owner, identity.chain) as ProtocolPrepareResult.Success).preSign
        val local = prepared.withBytesToSign { signedAttributes ->
            (JcaLocalSignatureEngine().sign(
                signedAttributes,
                identity,
                SigningAlgorithm.SHA1_WITH_RSA,
            ) as LocalSignatureResult.Success).signature
        }
        val completed = accedaAdapter.complete(owner, prepared, local) as ProtocolCompletionResult.Success
        completed.signature.use { it.withBytes { bytes -> bytes.copyOf() } }
    }

    private suspend fun signMineco(document: ByteArray): ByteArray = minecoRequest(document.copyOf()).use { owner ->
        val prepared = (minecoAdapter.prepare(owner, identity.chain) as ProtocolPrepareResult.Success).preSign
        val local = prepared.withBytesToSign { signedAttributes ->
            (JcaLocalSignatureEngine().sign(
                signedAttributes,
                identity,
                SigningAlgorithm.SHA512_WITH_RSA,
            ) as LocalSignatureResult.Success).signature
        }
        val completed = minecoAdapter.complete(owner, prepared, local) as ProtocolCompletionResult.Success
        completed.signature.use { it.withBytes { bytes -> bytes.copyOf() } }
    }

    private fun pdfWithNonZeroGenerationPage(): ByteArray {
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 1 R] /Count 1 >>\nendobj\n",
            "3 1 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 4\n0000000000 65535 f \n")
        body.append(String.format(Locale.US, "%010d 00000 n \n", offsets[0]))
        body.append(String.format(Locale.US, "%010d 00000 n \n", offsets[1]))
        body.append(String.format(Locale.US, "%010d 00001 n \n", offsets[2]))
        body.append("trailer\n<< /Size 4 /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun pdfWithIndirectAnnotsAndExistingField(): ByteArray {
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R /AcroForm 4 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots 6 0 R >>\nendobj\n",
            "4 0 obj\n<< /Fields [ 5 0 R ] /SigFlags 1 >>\nendobj\n",
            "5 0 obj\n<< /FT /Tx /Type /Annot /Subtype /Widget " +
                "/Rect [ 10 10 100 30 ] /T (ExistingTextField) >>\nendobj\n",
            "6 0 obj\n[ 5 0 R ]\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun pdfWithSmallFloatAndEscapedString(): ByteArray {
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R /Title (Line1\\r\\nLine2 \\(ok\\) \\\\ end) >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0.00001 0 612.25 792] >>\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun pdfWithMalformedAnnots(): ByteArray {
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots 123 >>\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun injectNonZeroHexPadding(signedPdf: ByteArray): ByteArray {
        val text = String(signedPdf, Charsets.ISO_8859_1)
        val contentsIdx = text.indexOf("/Contents <")
        assertTrue(contentsIdx >= 0)
        val closeIdx = text.indexOf('>', contentsIdx + "/Contents <".length)
        assertTrue(closeIdx > contentsIdx + 16)
        return signedPdf.copyOf().apply {
            this[closeIdx - 2] = 'F'.code.toByte()
            this[closeIdx - 1] = 'F'.code.toByte()
        }
    }

    private fun minimalPdf(): ByteArray = ByteArrayOutputStream().use { out ->
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.save(out)
        }
        out.toByteArray()
    }

    private fun pdfWithPerms(): ByteArray = ByteArrayOutputStream().use { out ->
        PDDocument().use { document ->
            document.addPage(PDPage())
            val perms = COSDictionary().apply { setItem(COSName.DOCMDP, COSDictionary()) }
            document.documentCatalog.cosObject.setItem(COSName.PERMS, perms)
            document.save(out)
        }
        out.toByteArray()
    }

    private fun pdfWithXfa(): ByteArray = ByteArrayOutputStream().use { out ->
        PDDocument().use { document ->
            document.addPage(PDPage())
            val form = COSDictionary().apply { setItem(COSName.XFA, COSArray()) }
            document.documentCatalog.cosObject.setItem(COSName.ACRO_FORM, form)
            document.save(out)
        }
        out.toByteArray()
    }

    private fun pdfWithBlankSignatureField(): ByteArray = ByteArrayOutputStream().use { out ->
        PDDocument().use { document ->
            document.addPage(PDPage())
            val blankField = COSDictionary().apply {
                setItem(COSName.FT, COSName.SIG)
                setString(COSName.T, "BlankSig")
            }
            val form = COSDictionary().apply {
                setItem(COSName.FIELDS, COSArray().apply { add(blankField) })
            }
            document.documentCatalog.cosObject.setItem(COSName.ACRO_FORM, form)
            document.save(out)
        }
        out.toByteArray()
    }

    private fun pdfWithShadowedCatalogStream(): ByteArray {
        val decoy = "\n1 0 obj\n<< /Type /Catalog /Pages 99 0 R >>\nendobj\n"
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R >>\nendobj\n",
            "4 0 obj\n<< /Length ${decoy.length} >>\nstream\n${decoy}endstream\nendobj\n",
        )
        for (obj in objects) {
            offsets += body.length
            body.append(obj)
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append(String.format(Locale.US, "%010d 00000 n \n", it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun accedaRequest(payload: ByteArray) = NormalizedSignRequest(
        requestId = UUID.fromString("123e4567-e89b-42d3-a456-426614174010"),
        protocolId = AccedaPadesAdapter.ID,
        context = SigningContext(
            profileId = AccedaPadesAdapter.PROFILE_ID,
            profileVersion = AccedaPadesAdapter.PROFILE_VERSION,
            origin = URI(AccedaPadesAdapter.INITIATOR_ORIGIN).let { TrustedOrigin(it.scheme, it.host, 443) },
            navigationId = NavigationId("123e4567-e89b-42d3-a456-426614174011"),
            navigationEpoch = 7,
            observedAt = clock.instant(),
        ),
        algorithm = SigningAlgorithm.SHA1_WITH_RSA,
        format = SigningFormat.PADES,
        safeDescription = AccedaPadesAdapter.SAFE_DESCRIPTION,
        payload = MiniAppletPayloadCodec.encode(payload, AccedaPadesAdapter.EXPECTED_EXTRA_PROPERTIES),
    ).also { payload.fill(0) }

    private fun minecoRequest(source: ByteArray): NormalizedSignRequest {
        val payload = MiniAppletPayloadCodec.encode(source, MinecoPadesAdapter.EXPECTED_EXTRA_PROPERTIES)
        source.fill(0)
        val uri = URI(MinecoPadesAdapter.INITIATOR_ORIGIN)
        return NormalizedSignRequest(
            requestId = UUID.fromString("123e4567-e89b-42d3-a456-426614174020"),
            protocolId = MinecoPadesAdapter.ID,
            context = SigningContext(
                profileId = MinecoPadesAdapter.PROFILE_ID,
                profileVersion = MinecoPadesAdapter.PROFILE_VERSION,
                origin = TrustedOrigin(uri.scheme, uri.host, 443),
                navigationId = NavigationId("123e4567-e89b-42d3-a456-426614174021"),
                navigationEpoch = 7,
                observedAt = clock.instant(),
                pageUrl = MinecoPadesAdapter.SIGNING_PAGE_URL,
            ),
            algorithm = SigningAlgorithm.SHA512_WITH_RSA,
            format = SigningFormat.PADES,
            safeDescription = MinecoPadesAdapter.SAFE_DESCRIPTION,
            payload = payload,
        )
    }
}
