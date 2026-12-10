package dev.junta.firmamobile.signing

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSBoolean
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSDocument
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNull
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import dev.junta.firmamobile.afirma.servlet.NativeCmsBounds
import dev.junta.firmamobile.afirma.servlet.NativePdfRevisionRange
import dev.junta.firmamobile.afirma.servlet.NativePdfSignatureHistory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.Provider
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.bouncycastle.asn1.ASN1InputStream

/** Local detached PAdES adapter for ACCEDA's observed doSignSolicitud contract. */
class AccedaPadesAdapter internal constructor(
    private val clock: Clock = Clock.systemUTC(),
    private val provider: Provider = BundledBouncyCastle.provider,
) : SigningProtocolAdapter {
    override val id: SigningProtocolId = ID

    override fun documentConsent(request: NormalizedSignRequest): DocumentConsentEvidence {
        if (!request.matchesContract()) return DocumentConsentEvidence.unavailable(SigningPayloadKind.ENVELOPE)
        return try {
            request.withPayload { payload ->
                MiniAppletPayloadCodec.withDecoded(payload) { pdfData, extraProperties ->
                    require(pdfData.size <= MAX_PDF_BYTES && extraProperties == EXPECTED_EXTRA_PROPERTIES)
                    require(PdfPreviewSource.isPdf(pdfData))
                    DocumentConsentEvidence.fromEnvelope(request, payload, pdfData)
                }
            }
        } catch (_: Exception) {
            DocumentConsentEvidence.unavailable(SigningPayloadKind.ENVELOPE)
        }
    }

    override suspend fun prepare(
        request: NormalizedSignRequest,
        certificateChain: List<X509Certificate>,
    ): ProtocolPrepareResult {
        if (!request.matchesContract() || certificateChain.isEmpty() ||
            certificateChain.size > MAX_CERTIFICATES
        ) {
            return ProtocolPrepareResult.Failure(SigningErrorCode.UNSUPPORTED_PROTOCOL)
        }
        return try {
            val material = request.withPayload { payload ->
                MiniAppletPayloadCodec.withDecoded(payload) { pdfData, extraProperties ->
                    require(pdfData.isNotEmpty() && pdfData.size <= MAX_PDF_BYTES)
                    require(extraProperties == EXPECTED_EXTRA_PROPERTIES)
                    PadesDetachedCodec.createPreSign(
                        pdfBytes = pdfData,
                        certificateChain = certificateChain,
                        clock = clock,
                        provider = provider,
                        signingAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
                    )
                }
            }
            ProtocolPrepareResult.Success(
                PreSignResult(
                    requestOwner = request,
                    bytesToSign = material.signedAttributes,
                    state = PadesPreSignState(
                        pdfTemplate = material.pdfTemplate,
                        contentsStartOffset = material.contentsStartOffset,
                        contentsHexLength = material.contentsHexLength,
                        byteRangeData = material.byteRangeData,
                        placeholderCms = material.placeholderCms,
                        signingCertificateFingerprint = material.signingCertificateFingerprint,
                    ),
                ),
            )
        } catch (_: Exception) {
            ProtocolPrepareResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        }
    }

    override suspend fun complete(
        request: NormalizedSignRequest,
        preSign: PreSignResult,
        localSignature: LocalSignature,
    ): ProtocolCompletionResult {
        if (!request.matchesContract()) {
            localSignature.close()
            return ProtocolCompletionResult.Failure(SigningErrorCode.UNSUPPORTED_PROTOCOL)
        }
        val state = preSign.consumeState(request)
        if (state !is PadesPreSignState) {
            state?.close()
            localSignature.close()
            return ProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        }
        return state.use { ownedState ->
            try {
                val result = localSignature.withBytes { signature ->
                    PadesDetachedCodec.complete(
                        pdfTemplate = ownedState.pdfTemplate(),
                        contentsStartOffset = ownedState.contentsStartOffset(),
                        contentsHexLength = ownedState.contentsHexLength(),
                        byteRangeData = ownedState.byteRangeData(),
                        placeholderCms = ownedState.placeholderCms(),
                        signingCertificateFingerprint = ownedState.signingCertificateFingerprint(),
                        signatureValue = signature,
                        provider = provider,
                        signingAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
                    )
                }
                ProtocolCompletionResult.Success(LocalSignature(result))
            } catch (_: Exception) {
                ProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
            } finally {
                localSignature.close()
            }
        }
    }

    private fun NormalizedSignRequest.matchesContract(): Boolean =
        protocolId == ID &&
            context.profileId == PROFILE_ID &&
            context.profileVersion == PROFILE_VERSION &&
            context.origin.serialized == INITIATOR_ORIGIN &&
            safeDescription == SAFE_DESCRIPTION &&
            format == SigningFormat.PADES &&
            algorithm == SigningAlgorithm.SHA1_WITH_RSA

    companion object {
        val ID = SigningProtocolId("age-acceda-local-pades-v1")
        const val PROFILE_ID = "age-acceda"
        const val PROFILE_VERSION = 1
        const val INITIATOR_ORIGIN = "https://sede.administracionespublicas.gob.es"
        const val START_URL =
            "$INITIATOR_ORIGIN/certificado/info/idp/82/ida/0/language/es_ES"
        const val SAFE_DESCRIPTION = "Firma de solicitud en Plataforma ACCEDA"
        internal const val EXPECTED_EXTRA_PROPERTIES =
            "format=PAdES Detached\nexpPolicy=FirmaAGE\nnonexpired:true"
        internal val FIXED_EXTRA_PROPERTIES = linkedMapOf(
            "format" to "PAdES Detached",
            "expPolicy" to "FirmaAGE",
            "nonexpired" to "true",
        )
        internal const val MAX_PDF_BYTES = 524_288
        private const val MAX_CERTIFICATES = 10
    }
}

internal class PadesPreSignState(
    pdfTemplate: ByteArray,
    private val contentsStartOffset: Int,
    private val contentsHexLength: Int,
    byteRangeData: ByteArray,
    placeholderCms: ByteArray,
    signingCertificateFingerprint: ByteArray,
) : PreSignState {
    private var template = pdfTemplate
    private var rangeData = byteRangeData
    private var placeholder = placeholderCms
    private var fingerprint = signingCertificateFingerprint
    private var closed = false

    @Synchronized
    fun pdfTemplate(): ByteArray = check(!closed).let { template }

    @Synchronized
    fun contentsStartOffset(): Int = check(!closed).let { contentsStartOffset }

    @Synchronized
    fun contentsHexLength(): Int = check(!closed).let { contentsHexLength }

    @Synchronized
    fun byteRangeData(): ByteArray = check(!closed).let { rangeData }

    @Synchronized
    fun placeholderCms(): ByteArray = check(!closed).let { placeholder }

    @Synchronized
    fun signingCertificateFingerprint(): ByteArray = check(!closed).let { fingerprint }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        template.fill(0)
        rangeData.fill(0)
        placeholder.fill(0)
        fingerprint.fill(0)
        template = ByteArray(0)
        rangeData = ByteArray(0)
        placeholder = ByteArray(0)
        fingerprint = ByteArray(0)
    }
}

internal data class PadesPreSignMaterial(
    val pdfTemplate: ByteArray,
    val contentsStartOffset: Int,
    val contentsHexLength: Int,
    val byteRangeData: ByteArray,
    val placeholderCms: ByteArray,
    val signedAttributes: ByteArray,
    val signingCertificateFingerprint: ByteArray,
)

internal object PadesDetachedCodec {
    const val CONTENTS_HEX_CHARS = 16384
    internal const val PDFBOX_MEMORY_BYTES = 16L * 1024 * 1024
    private const val MIN_HEX_CHARS = 4
    private const val BYTE_RANGE_FIELDS = 4
    private const val BYTE_RANGE_LAST = 3
    private const val MAX_PDF_SIZE = AccedaPadesAdapter.MAX_PDF_BYTES
    // CMS covers both segments, but not the '<...>' signature slot.
    private const val MAX_SIGNED_PDF_SIZE = MAX_PDF_SIZE + CONTENTS_HEX_CHARS + 2
    private const val HEX_DIGITS = "0123456789ABCDEF"
    private val PDF_HEADER = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // %PDF-
    private val OBJ_REF_REGEX = Regex("""(\d+)\s+\d+\s+R""")

    fun createPreSign(
        pdfBytes: ByteArray,
        certificateChain: List<X509Certificate>,
        clock: Clock,
        provider: Provider = BundledBouncyCastle.provider,
        signingAlgorithm: SigningAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
    ): PadesPreSignMaterial {
        require(pdfBytes.size in 32..MAX_PDF_SIZE)
        require(pdfBytes.startsWithBytes(PDF_HEADER))

        val parsedDoc = AccedaPdfParser.parseForSigning(pdfBytes)

        val dateStr = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'")
            .withZone(ZoneOffset.UTC)
            .format(clock.instant())

        // Up to three fresh object numbers, plus one for the trailer's /Size.
        require(parsedDoc.maxObjNum <= Int.MAX_VALUE - 4)
        val existingAcroFormNum = parsedDoc.existingAcroFormObjNum
        val acroFormObjNum: Int
        val sigFieldObjNum: Int
        val sigDictObjNum: Int
        val newMaxObjNum: Int

        if (existingAcroFormNum == null) {
            acroFormObjNum = parsedDoc.maxObjNum + 1
            sigFieldObjNum = parsedDoc.maxObjNum + 2
            sigDictObjNum = parsedDoc.maxObjNum + 3
            newMaxObjNum = parsedDoc.maxObjNum + 3
        } else {
            acroFormObjNum = existingAcroFormNum
            sigFieldObjNum = parsedDoc.maxObjNum + 1
            sigDictObjNum = parsedDoc.maxObjNum + 2
            newMaxObjNum = parsedDoc.maxObjNum + 2
        }

        val fieldName = "Signature" + (parsedDoc.existingFieldCount + 1)

        val updatedCatalogObj: ByteArray? = if (existingAcroFormNum == null) {
            val catalogEntries = parsedDoc.catalogBodyWithoutAcroForm
            val separator = if (catalogEntries.isEmpty()) "" else "\n"
            (
                "${parsedDoc.rootObjNum} 0 obj\n" +
                    "<<\n" +
                    catalogEntries + separator +
                    "/AcroForm $acroFormObjNum 0 R\n" +
                    ">>\n" +
                    "endobj\n"
            ).toByteArray(Charsets.ISO_8859_1)
        } else {
            null
        }

        val updatedAcroFormObj: ByteArray = if (existingAcroFormNum == null) {
            (
                "$acroFormObjNum 0 obj\n" +
                    "<<\n" +
                    "/Fields [ $sigFieldObjNum 0 R ]\n" +
                    "/SigFlags 3\n" +
                    ">>\n" +
                    "endobj\n"
            ).toByteArray(Charsets.ISO_8859_1)
        } else {
            val fieldsLine = formatRefArray("/Fields", parsedDoc.existingFieldEntries, sigFieldObjNum)
            val otherEntries = parsedDoc.existingAcroFormOtherEntries
            val prefix = if (otherEntries.isEmpty()) "" else "$otherEntries\n"
            (
                "$acroFormObjNum 0 obj\n" +
                    "<<\n" +
                    prefix +
                    "$fieldsLine\n" +
                    "/SigFlags 3\n" +
                    ">>\n" +
                    "endobj\n"
            ).toByteArray(Charsets.ISO_8859_1)
        }

        val updatedPageObj: ByteArray = run {
            val annotsLine = formatRefArray("/Annots", parsedDoc.firstPageAnnotEntries, sigFieldObjNum)
            val otherEntries = parsedDoc.firstPageOtherEntries
            val prefix = if (otherEntries.isEmpty()) "" else "$otherEntries\n"
            (
                "${parsedDoc.firstPageObjNum} 0 obj\n" +
                    "<<\n" +
                    prefix +
                    "$annotsLine\n" +
                    ">>\n" +
                    "endobj\n"
            ).toByteArray(Charsets.ISO_8859_1)
        }

        val sigFieldObj = (
            "$sigFieldObjNum 0 obj\n" +
                "<<\n" +
                "/FT /Sig\n" +
                "/Type /Annot\n" +
                "/Subtype /Widget\n" +
                "/Rect [ 0 0 0 0 ]\n" +
                "/F 132\n" +
                "/T ($fieldName)\n" +
                "/V $sigDictObjNum 0 R\n" +
                "/P ${parsedDoc.firstPageObjNum} 0 R\n" +
                ">>\n" +
                "endobj\n"
        ).toByteArray(Charsets.US_ASCII)

        val dummySigHeader = (
            "$sigDictObjNum 0 obj\n" +
                "<<\n" +
                "/Type /Sig\n" +
                "/Filter /Adobe.PPKLite\n" +
                "/SubFilter /ETSI.CAdES.detached\n" +
                "/ByteRange [ 0 0000000000 0000000000 0000000000 ]\n" +
                "/Contents <"
        ).toByteArray(Charsets.US_ASCII)
        val sigHeaderLen = dummySigHeader.size

        val sigFooter = (
            ">\n" +
                "/M (D:$dateStr)\n" +
                "/Reason (Firma electronica ACCEDA)\n" +
                ">>\n" +
                "endobj\n"
        ).toByteArray(Charsets.US_ASCII)

        val updatedOffsets = sortedMapOf<Int, Int>()
        // Terminate a trailing %%EOF comment without changing an octet of the signed revision.
        val needsLineBreak = pdfBytes.last() != '\n'.code.toByte()
        var currOffset = pdfBytes.size + if (needsLineBreak) 1 else 0

        updatedCatalogObj?.let {
            updatedOffsets[parsedDoc.rootObjNum] = currOffset
            currOffset += it.size
        }

        updatedOffsets[parsedDoc.firstPageObjNum] = currOffset
        currOffset += updatedPageObj.size

        updatedOffsets[acroFormObjNum] = currOffset
        currOffset += updatedAcroFormObj.size

        updatedOffsets[sigFieldObjNum] = currOffset
        currOffset += sigFieldObj.size

        val sigDictOffset = currOffset
        updatedOffsets[sigDictObjNum] = sigDictOffset
        val off1 = currOffset + sigHeaderLen - 1
        val off2 = off1 + 1 + CONTENTS_HEX_CHARS + 1
        currOffset += sigHeaderLen + CONTENTS_HEX_CHARS + sigFooter.size

        val xrefOffset = currOffset
        val xrefBuilder = StringBuilder("xref\n")
        for ((objNum, off) in updatedOffsets) {
            xrefBuilder.append("$objNum 1\n")
            xrefBuilder.append(String.format(Locale.US, "%010d 00000 n \n", off))
        }
        val xrefBytes = xrefBuilder.toString().toByteArray(Charsets.US_ASCII)
        currOffset += xrefBytes.size

        val infoSnippet = parsedDoc.infoSnippet?.let { "\n$it" } ?: ""
        val idSnippet = parsedDoc.idSnippet?.let { "\n$it" } ?: ""
        val trailerBytes = (
            "trailer\n" +
                "<<\n" +
                "/Size ${newMaxObjNum + 1}\n" +
                "/Root ${parsedDoc.rootObjNum} 0 R\n" +
                "/Prev ${parsedDoc.lastXrefOffset}" +
                infoSnippet +
                idSnippet + "\n" +
                ">>\n" +
                "startxref\n" +
                "$xrefOffset\n" +
                "%%EOF\n"
        ).toByteArray(Charsets.ISO_8859_1)
        currOffset += trailerBytes.size

        val totalLen = currOffset
        val len2 = totalLen - off2
        require(totalLen <= MAX_SIGNED_PDF_SIZE && off1 + len2 <= MAX_PDF_SIZE)

        val sigHeader = (
            "$sigDictObjNum 0 obj\n" +
                "<<\n" +
                "/Type /Sig\n" +
                "/Filter /Adobe.PPKLite\n" +
                "/SubFilter /ETSI.CAdES.detached\n" +
                "/ByteRange [ 0 " +
                String.format(Locale.US, "%010d %010d %010d", off1, off2, len2) +
                " ]\n" +
                "/Contents <"
        ).toByteArray(Charsets.US_ASCII)
        require(sigHeader.size == sigHeaderLen)

        val out = ByteBuffer.allocate(totalLen)
        out.put(pdfBytes)
        if (needsLineBreak) out.put('\n'.code.toByte())
        updatedCatalogObj?.let { out.put(it) }
        out.put(updatedPageObj)
        out.put(updatedAcroFormObj)
        out.put(sigFieldObj)
        out.put(sigHeader)
        repeat(CONTENTS_HEX_CHARS) { out.put('0'.code.toByte()) }
        out.put(sigFooter)
        out.put(xrefBytes)
        out.put(trailerBytes)

        val pdfTemplate = out.array()
        require(!out.hasRemaining())
        require(pdfTemplate[off1] == '<'.code.toByte())
        require(pdfTemplate[off2 - 1] == '>'.code.toByte())

        val byteRangeData = ByteArray(off1 + len2)
        System.arraycopy(pdfTemplate, 0, byteRangeData, 0, off1)
        System.arraycopy(pdfTemplate, off2, byteRangeData, off1, len2)

        var retainedTemplate = false
        val cadesMaterial = try {
            CadesDetachedCodec.createPreSign(
                content = byteRangeData,
                expectedContentBytes = byteRangeData.size,
                certificateChain = certificateChain,
                clock = clock,
                provider = provider,
                signingAlgorithm = signingAlgorithm,
            ).also { retainedTemplate = true }
        } finally {
            if (!retainedTemplate) pdfTemplate.fill(0)
            // The CMS material owns its own copy on success.
            byteRangeData.fill(0)
        }

        return PadesPreSignMaterial(
            pdfTemplate = pdfTemplate,
            contentsStartOffset = off1 + 1,
            contentsHexLength = CONTENTS_HEX_CHARS,
            byteRangeData = cadesMaterial.detachedContent,
            placeholderCms = cadesMaterial.placeholderCms,
            signedAttributes = cadesMaterial.signedAttributes,
            signingCertificateFingerprint = cadesMaterial.signingCertificateFingerprint,
        )
    }

    fun complete(
        pdfTemplate: ByteArray,
        contentsStartOffset: Int,
        contentsHexLength: Int,
        byteRangeData: ByteArray,
        placeholderCms: ByteArray,
        signingCertificateFingerprint: ByteArray,
        signatureValue: ByteArray,
        provider: Provider = BundledBouncyCastle.provider,
        signingAlgorithm: SigningAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
    ): ByteArray {
        val cmsBytes = CadesDetachedCodec.complete(
            placeholderCms = placeholderCms,
            detachedContent = byteRangeData,
            expectedContentBytes = byteRangeData.size,
            signingCertificateFingerprint = signingCertificateFingerprint,
            signatureValue = signatureValue,
            provider = provider,
            signingAlgorithm = signingAlgorithm,
        )
        val completedPdf = try {
            require(contentsHexLength == CONTENTS_HEX_CHARS && cmsBytes.size <= contentsHexLength / 2)
            require(contentsStartOffset in 0..(pdfTemplate.size - contentsHexLength))
            pdfTemplate.copyOf().apply {
                fill('0'.code.toByte(), contentsStartOffset, contentsStartOffset + contentsHexLength)
                for ((index, byte) in cmsBytes.withIndex()) {
                    val value = byte.toInt() and 0xFF
                    this[contentsStartOffset + index * 2] = HEX_DIGITS[value ushr 4].code.toByte()
                    this[contentsStartOffset + index * 2 + 1] = HEX_DIGITS[value and 0xF].code.toByte()
                }
            }
        } finally {
            cmsBytes.fill(0)
        }

        val valid = validate(completedPdf, signingCertificateFingerprint, provider, signingAlgorithm)
        if (!valid) completedPdf.fill(0)
        require(valid)
        return completedPdf
    }

    internal fun validate(
        signatureDocument: ByteArray,
        expectedCertificateFingerprint: ByteArray? = null,
        provider: Provider = BundledBouncyCastle.provider,
        signingAlgorithm: SigningAlgorithm = SigningAlgorithm.SHA1_WITH_RSA,
    ): Boolean = runCatching {
        require(signatureDocument.size in 32..MAX_SIGNED_PDF_SIZE)
        require(signatureDocument.startsWithBytes(PDF_HEADER))
        val memory = MemoryUsageSetting.setupMainMemoryOnly(PDFBOX_MEMORY_BYTES)
        PDDocument.load(signatureDocument, "", null, null, memory).use { document ->
            val history = checkNotNull(NativePdfSignatureHistory.inspect(signatureDocument, document))
            require(history.isNotEmpty() && history.last().revisionEnd == signatureDocument.size)
            val sig = checkNotNull(
                document.signatureDictionaries.singleOrNull { candidate ->
                    val br = candidate.byteRange
                    br?.size == BYTE_RANGE_FIELDS &&
                        br[2].toLong() + br[BYTE_RANGE_LAST] == signatureDocument.size.toLong()
                },
            )
            require(sig.filter == PDSignature.FILTER_ADOBE_PPKLITE.name)
            require(sig.subFilter == PDSignature.SUBFILTER_ETSI_CADES_DETACHED.name)
            AccedaPdfParser.requireWidgetBoundToFirstPage(document, sig)
            val range = AccedaPdfParser.readByteRange(sig)
            val off1 = range[1]
            val off2 = range[2]
            val len2 = range[BYTE_RANGE_LAST]
            require(range[0] == 0 && off1 in 1 until signatureDocument.size)
            require(off2 in (off1 + 3) until signatureDocument.size && len2 == signatureDocument.size - off2)
            require(off1 + len2 <= MAX_PDF_SIZE)
            require(signatureDocument[off1] == '<'.code.toByte() && signatureDocument[off2 - 1] == '>'.code.toByte())
            val hexChars = String(signatureDocument, off1 + 1, (off2 - 1) - (off1 + 1), Charsets.US_ASCII)
            val cmsBytes = extractCmsDerFromPaddedHex(hexChars)
            val fromGap = sig.getContents(signatureDocument)
            val rawContents = checkNotNull(sig.contents?.copyOf())
            val byteRangeData = checkNotNull(NativePdfRevisionRange.extract(signatureDocument, range))
            try {
                require(MessageDigest.isEqual(fromGap, rawContents))
                CadesDetachedCodec.validate(
                    signatureDocument = cmsBytes,
                    detachedContent = byteRangeData,
                    expectedContentBytes = byteRangeData.size,
                    expectedCertificateFingerprint = expectedCertificateFingerprint,
                    provider = provider,
                    signingAlgorithm = signingAlgorithm,
                )
            } finally {
                fromGap.fill(0)
                rawContents.fill(0)
                cmsBytes.fill(0)
                byteRangeData.fill(0)
            }
        }
    }.getOrDefault(false)

    internal fun extractCmsDerFromPaddedHex(hexString: String): ByteArray {
        require(hexString.length in MIN_HEX_CHARS..CONTENTS_HEX_CHARS && hexString.length % 2 == 0)
        val rawBytes = hexString.hexToBytes()
        return try {
            val rootLength = checkNotNull(NativeCmsBounds.paddedRootLength(rawBytes, CONTENTS_HEX_CHARS / 2))
            for (index in rootLength until rawBytes.size) {
                require(rawBytes[index] == 0.toByte())
            }
            val bounded = rawBytes.copyOf(rootLength)
            try {
                ASN1InputStream(ByteArrayInputStream(bounded)).use { stream ->
                    val obj = stream.readObject() ?: error("Empty ASN.1 structure")
                    val encoded = obj.encoded
                    require(encoded.size == rootLength)
                    encoded
                }
            } finally {
                bounded.fill(0)
            }
        } finally {
            rawBytes.fill(0)
        }
    }

    private val PAGE_TYPE_REGEX = Regex("""/Type\s*/Page\b""")

    private val KIDS_ARRAY_REGEX = Regex("""/Kids\s*\[\s*([\s\S]*?)\s*]""")

    internal fun resolveFirstPage(nodeNum: Int, objectBodies: Map<Int, String>): Int {
        var current = nodeNum
        val visited = mutableSetOf<Int>()
        while (visited.add(current)) {
            val body = objectBodies[current] ?: error("Missing page node")
            if (PAGE_TYPE_REGEX.containsMatchIn(body) || (body.contains("/MediaBox") && !body.contains("/Kids"))) {
                return current
            }
            val kids = KIDS_ARRAY_REGEX.find(body)?.groupValues?.get(1) ?: error("Missing /Kids")
            current = OBJ_REF_REGEX.find(kids)?.groupValues?.get(1)?.toIntOrNull() ?: error("Empty /Kids")
        }
        error("Repeated page node")
    }

    private fun formatRefArray(key: String, existingEntries: List<String>, newObjNum: Int): String =
        if (existingEntries.isEmpty()) {
            "$key [ $newObjNum 0 R ]"
        } else {
            "$key [ ${existingEntries.joinToString(" ")} $newObjNum 0 R ]"
        }

    private fun ByteArray.startsWithBytes(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) {
            if (this[i] != prefix[i]) return false
        }
        return true
    }

    private fun String.hexToBytes(): ByteArray {
        require(length % 2 == 0)
        val len = length / 2
        val result = ByteArray(len)
        for (i in 0 until len) {
            val high = Character.digit(this[i * 2], 16)
            val low = Character.digit(this[i * 2 + 1], 16)
            require(high >= 0 && low >= 0)
            result[i] = ((high shl 4) or low).toByte()
        }
        return result
    }
}

private data class AccedaParsedPdf(
    val maxObjNum: Int,
    val lastXrefOffset: Long,
    val rootObjNum: Int,
    val firstPageObjNum: Int,
    val catalogBodyWithoutAcroForm: String,
    val firstPageOtherEntries: String,
    val firstPageAnnotEntries: List<String>,
    val existingAcroFormObjNum: Int?,
    val existingAcroFormOtherEntries: String,
    val existingFieldEntries: List<String>,
    val existingFieldCount: Int,
    val infoSnippet: String?,
    val idSnippet: String?,
)

private object AccedaPdfParser {
    private const val BYTE_RANGE_FIELDS = 4
    private const val MAX_OBJ_HEADROOM = 4

    fun parseForSigning(pdfBytes: ByteArray): AccedaParsedPdf {
        val memory = MemoryUsageSetting.setupMainMemoryOnly(PadesDetachedCodec.PDFBOX_MEMORY_BYTES)
        return PDDocument.load(pdfBytes, "", null, null, memory).use { document ->
            val priorSignatures = checkNotNull(NativePdfSignatureHistory.inspect(pdfBytes, document))
            require(priorSignatures.size < NativePdfSignatureHistory.MAX_SIGNATURES)
            extractStructure(pdfBytes, document)
        }
    }

    fun readByteRange(signature: PDSignature): IntArray {
        val array = checkNotNull(signature.cosObject.getDictionaryObject(COSName.BYTERANGE) as? COSArray)
        require(array.size() == BYTE_RANGE_FIELDS)
        return IntArray(BYTE_RANGE_FIELDS) { index ->
            val value = checkNotNull((array.getObject(index) as? COSInteger)?.longValue())
            require(value in 0L..Int.MAX_VALUE.toLong())
            value.toInt()
        }
    }

    fun requireWidgetBoundToFirstPage(document: PDDocument, signature: PDSignature) {
        val field = checkNotNull(
            document.signatureFields.singleOrNull { it.signature?.cosObject === signature.cosObject },
        )
        require(field.cosObject.getNameAsString(COSName.FT) == COSName.SIG.name)
        require(field.cosObject.getNameAsString(COSName.SUBTYPE) == "Widget")
        val annots = checkNotNull(document.getPage(0).cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)
        val linked = (0 until annots.size()).any { annots.getObject(it) === field.cosObject }
        require(linked)
    }

    private fun extractStructure(pdfBytes: ByteArray, document: PDDocument): AccedaParsedPdf {
        val cosDoc = document.document
        val lastXrefOffset = cosDoc.startXref
        require(lastXrefOffset in 0L until pdfBytes.size.toLong())
        val trailer = cosDoc.trailer
        val maxObjNum = maxObjectNumber(cosDoc, trailer)
        val rootRef = trailer.getItem(COSName.ROOT) as? COSObject ?: error("Missing /Root in trailer")
        val rootObjNum = requireGenZeroObjNum(rootRef)
        val catalogDict = document.documentCatalog.cosObject
        val firstPageDict = document.getPage(0).cosObject
        val firstPageObjNum = findGenZeroObjectNumber(cosDoc, firstPageDict)
            ?: error("Missing generation-0 indirect first page object")

        val acroFormItem = catalogDict.getItem(COSName.ACRO_FORM)
        val existingAcroFormObj = when (acroFormItem) {
            null -> null
            is COSObject -> acroFormItem
            else -> error("Inline /AcroForm is not supported")
        }
        val existingAcroFormObjNum = existingAcroFormObj?.let { requireGenZeroObjNum(it) }
        val existingAcroFormDict = existingAcroFormObj?.let {
            checkNotNull(it.`object` as? COSDictionary) { "Invalid /AcroForm target" }
        }
        val existingFieldsArray = existingAcroFormDict?.let { requireOptionalArray(it, COSName.FIELDS) }
        val existingFieldEntries = existingFieldsArray?.let { AccedaCosSerializer.serializeArrayItems(it) }.orEmpty()
        val firstPageAnnotsArray = requireOptionalArray(firstPageDict, COSName.ANNOTS)
        val firstPageAnnotEntries = firstPageAnnotsArray?.let { AccedaCosSerializer.serializeArrayItems(it) }.orEmpty()

        return AccedaParsedPdf(
            maxObjNum = maxObjNum,
            lastXrefOffset = lastXrefOffset,
            rootObjNum = rootObjNum,
            firstPageObjNum = firstPageObjNum,
            catalogBodyWithoutAcroForm = AccedaCosSerializer.serializeDictionaryBody(
                catalogDict,
                excludeKeys = setOf(COSName.ACRO_FORM),
            ),
            firstPageOtherEntries = AccedaCosSerializer.serializeDictionaryBody(
                firstPageDict,
                excludeKeys = setOf(COSName.ANNOTS),
            ),
            firstPageAnnotEntries = firstPageAnnotEntries,
            existingAcroFormObjNum = existingAcroFormObjNum,
            existingAcroFormOtherEntries = existingAcroFormDict?.let {
                AccedaCosSerializer.serializeDictionaryBody(it, excludeKeys = setOf(COSName.FIELDS, COSName.SIG_FLAGS))
            }.orEmpty(),
            existingFieldEntries = existingFieldEntries,
            existingFieldCount = existingFieldsArray?.size() ?: 0,
            infoSnippet = formatInfoSnippet(trailer),
            idSnippet = formatIdSnippet(trailer),
        )
    }

    private fun requireOptionalArray(dict: COSDictionary, key: COSName): COSArray? {
        if (!dict.containsKey(key)) return null
        return checkNotNull(dict.getDictionaryObject(key) as? COSArray) { "Invalid /${key.name} entry" }
    }

    private fun maxObjectNumber(cosDoc: COSDocument, trailer: COSDictionary): Int {
        val xrefMax = cosDoc.xrefTable.keys.maxOfOrNull { it.number } ?: 0L
        val trailerSize = (trailer.getDictionaryObject(COSName.SIZE) as? COSInteger)?.longValue() ?: 0L
        val highest = maxOf(xrefMax, trailerSize - 1L)
        require(highest in 1L..(Int.MAX_VALUE - MAX_OBJ_HEADROOM).toLong())
        return highest.toInt()
    }

    private fun findGenZeroObjectNumber(cosDoc: COSDocument, target: COSDictionary): Int? {
        for (obj in cosDoc.objects) {
            if (obj.`object` === target) {
                require(obj.generationNumber == 0 && obj.objectNumber in 1L..Int.MAX_VALUE.toLong())
                return obj.objectNumber.toInt()
            }
        }
        return null
    }

    private fun requireGenZeroObjNum(obj: COSObject): Int {
        require(obj.generationNumber == 0 && obj.objectNumber in 1L..Int.MAX_VALUE.toLong())
        return obj.objectNumber.toInt()
    }

    private fun formatInfoSnippet(trailer: COSDictionary): String? {
        val info = trailer.getItem(COSName.INFO) as? COSObject ?: return null
        return "/Info ${info.objectNumber} ${info.generationNumber} R"
    }

    private fun formatIdSnippet(trailer: COSDictionary): String? {
        val idArray = trailer.getDictionaryObject(COSName.ID) as? COSArray
        val first = if (idArray?.size() == 2) idArray.getObject(0) as? COSString else null
        val second = if (first != null) idArray?.getObject(1) as? COSString else null
        return if (first != null && second != null) {
            "/ID [${AccedaCosSerializer.serializeString(first)}${AccedaCosSerializer.serializeString(second)}]"
        } else {
            null
        }
    }
}

private object AccedaCosSerializer {
    private const val MAX_DEPTH = 16
    private const val HEX_CHARS = "0123456789ABCDEF"
    private const val BYTE_MASK = 0xFF
    private const val NIBBLE_SHIFT = 4
    private const val NIBBLE_MASK = 0xF
    private const val PRINTABLE_MIN = 0x21
    private const val PRINTABLE_MAX = 0x7E
    private const val TAB = 0x09
    private const val LF = 0x0A
    private const val CR = 0x0D
    private val NAME_ESCAPED_BYTES = setOf(
        '#'.code, '/'.code, '('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '{'.code, '}'.code, '%'.code,
    )

    fun serializeDictionaryBody(
        dict: COSDictionary,
        excludeKeys: Set<COSName> = emptySet(),
        depth: Int = 0,
    ): String {
        require(depth < MAX_DEPTH) { "COS dictionary nesting limit exceeded" }
        val sb = StringBuilder()
        for ((key, value) in dict.entrySet()) {
            if (key in excludeKeys) continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(serializeName(key)).append(' ').append(serializeValue(value, depth + 1))
        }
        return sb.toString()
    }

    fun serializeArrayItems(array: COSArray, depth: Int = 0): List<String> =
        List(array.size()) { index -> serializeValue(array.get(index), depth + 1) }

    fun serializeString(value: COSString): String {
        if (value.forceHexForm) {
            val raw = value.bytes
            val sb = StringBuilder(raw.size * 2 + 2).append('<')
            for (b in raw) {
                val v = b.toInt() and BYTE_MASK
                sb.append(HEX_CHARS[v ushr NIBBLE_SHIFT]).append(HEX_CHARS[v and NIBBLE_MASK])
            }
            return sb.append('>').toString()
        }
        val raw = value.bytes
        return buildString(raw.size + 2) {
            append('(')
            for (b in raw) {
                appendLiteralByte(this, b.toInt() and BYTE_MASK)
            }
            append(')')
        }
    }

    private fun appendLiteralByte(sb: StringBuilder, value: Int) {
        when (value) {
            '('.code -> sb.append("\\(")
            ')'.code -> sb.append("\\)")
            '\\'.code -> sb.append("\\\\")
            LF -> sb.append("\\n")
            CR -> sb.append("\\r")
            TAB -> sb.append("\\t")
            0 -> sb.append("\\000")
            else -> sb.append(value.toChar())
        }
    }

    private fun serializeValue(value: COSBase, depth: Int): String {
        require(depth < MAX_DEPTH) { "COS nesting limit exceeded" }
        return when (value) {
            is COSObject -> "${value.objectNumber} ${value.generationNumber} R"
            is COSName -> serializeName(value)
            is COSInteger -> value.longValue().toString()
            is COSFloat -> serializeFloat(value)
            is COSBoolean -> if (value.value) "true" else "false"
            is COSNull -> "null"
            is COSString -> serializeString(value)
            is COSArray -> serializeArray(value, depth)
            is COSDictionary -> "<< ${serializeDictionaryBody(value, depth = depth)} >>"
            else -> error("Unsupported COS type: ${value.javaClass.simpleName}")
        }
    }

    private fun serializeFloat(value: COSFloat): String = ByteArrayOutputStream().use { out ->
        value.writePDF(out)
        String(out.toByteArray(), Charsets.US_ASCII)
    }

    private fun serializeArray(array: COSArray, depth: Int): String = buildString {
        append("[ ")
        for (i in 0 until array.size()) {
            if (i > 0) append(' ')
            append(serializeValue(array.get(i), depth + 1))
        }
        append(" ]")
    }

    private fun serializeName(name: COSName): String = buildString {
        append('/')
        for (b in name.name.toByteArray(Charsets.UTF_8)) {
            val v = b.toInt() and BYTE_MASK
            if (v in PRINTABLE_MIN..PRINTABLE_MAX && v !in NAME_ESCAPED_BYTES) {
                append(v.toChar())
            } else {
                append('#').append(HEX_CHARS[v ushr NIBBLE_SHIFT]).append(HEX_CHARS[v and NIBBLE_MASK])
            }
        }
    }
}
