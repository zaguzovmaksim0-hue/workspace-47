package dev.junta.firmamobile.signing

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.ExternalSigningSupport
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import dev.junta.firmamobile.afirma.servlet.NativeCmsBounds
import dev.junta.firmamobile.afirma.servlet.NativePdfByteRange
import dev.junta.firmamobile.afirma.servlet.NativePdfPriorSignature
import dev.junta.firmamobile.afirma.servlet.NativePdfSignatureHistory
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.Provider
import java.security.cert.X509Certificate
import java.time.Clock
import java.util.Calendar
import java.util.TimeZone

/** The exact, fixed parameters that distinguish one MiniApplet PAdES portal from another. */
internal class MiniAppletPadesContract(
    val id: SigningProtocolId,
    val profileId: String,
    val initiatorOrigin: String,
    val safeDescription: String,
    val expectedExtraProperties: String,
    val signingAlgorithm: SigningAlgorithm,
    val signaturePolicy: CadesSignaturePolicy? = null,
    val profileVersion: Int = 1,
    val isSigningPage: (String?) -> Boolean,
)

/** Shared MiniApplet PAdES flow; each portal supplies only its exact [MiniAppletPadesContract]. */
open class MiniAppletPadesAdapter internal constructor(
    private val contract: MiniAppletPadesContract,
    private val clock: Clock = Clock.systemUTC(),
    private val provider: Provider = BundledBouncyCastle.provider,
) : SigningProtocolAdapter {
    override val id: SigningProtocolId = contract.id

    final override fun documentConsent(request: NormalizedSignRequest): DocumentConsentEvidence {
        if (!request.matchesContract()) return DocumentConsentEvidence.unavailable(SigningPayloadKind.ENVELOPE)
        return try {
            request.withPayload { payload ->
                require(payload.size <= PendingSignRequestStore.MAX_PAYLOAD_BYTES)
                MiniAppletPayloadCodec.withDecoded(payload) { pdfBytes, extraProperties ->
                    if (isExpectedDocument(pdfBytes, extraProperties)) {
                        DocumentConsentEvidence.fromEnvelope(request, payload, pdfBytes)
                    } else {
                        DocumentConsentEvidence.unavailable(SigningPayloadKind.ENVELOPE)
                    }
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
        if (!request.matchesContract()) {
            return ProtocolPrepareResult.Failure(SigningErrorCode.UNSUPPORTED_PROTOCOL)
        }
        if (certificateChain.isEmpty() || certificateChain.size > MAX_CERTIFICATES) {
            return ProtocolPrepareResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        }

        return try {
            request.withPayload { payload ->
                MiniAppletPayloadCodec.withDecoded(payload) { pdfBytes, extraProperties ->
                    if (!isExpectedDocument(pdfBytes, extraProperties)) {
                        return@withDecoded ProtocolPrepareResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
                    }
                    preparePdf(request, pdfBytes, certificateChain)
                }
            }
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
            preSign.close()
            return ProtocolCompletionResult.Failure(SigningErrorCode.UNSUPPORTED_PROTOCOL)
        }
        val state = preSign.consumeState(request)
        if (state !is MiniAppletPadesState) {
            state?.close()
            localSignature.close()
            return ProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        }

        return state.use { ownedState ->
            try {
                val cms = localSignature.withBytes { signatureValue ->
                    CadesDetachedCodec.complete(
                        placeholderCms = ownedState.placeholderCms(),
                        detachedContent = ownedState.detachedContent(),
                        expectedContentBytes = ownedState.expectedContentBytes,
                        signingCertificateFingerprint = ownedState.signingCertificateFingerprint(),
                        signatureValue = signatureValue,
                        provider = provider,
                        signingAlgorithm = contract.signingAlgorithm,
                        signaturePolicy = contract.signaturePolicy,
                    )
                }
                try {
                    ownedState.externalSigningSupport.setSignature(cms)
                } finally {
                    cms.fill(0)
                }
                val result = ownedState.outputBytes()
                val valid = isValidSignedPdf(
                    bytes = result,
                    originalPdf = ownedState.sourcePdf(),
                    priorSignatures = ownedState.priorSignatures,
                    signingCertificateFingerprint = ownedState.signingCertificateFingerprint(),
                )
                if (!valid) {
                    result.fill(0)
                    ProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
                } else {
                    ProtocolCompletionResult.Success(LocalSignature(result))
                }
            } catch (_: Exception) {
                ProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
            } finally {
                localSignature.close()
            }
        }
    }

    private fun preparePdf(
        request: NormalizedSignRequest,
        pdfBytes: ByteArray,
        certificateChain: List<X509Certificate>,
    ): ProtocolPrepareResult {
        val sourcePdf = pdfBytes.copyOf()
        val document = try {
            PDDocument.load(
                sourcePdf,
                "",
                null,
                null,
                MemoryUsageSetting.setupMainMemoryOnly(PDFBOX_MEMORY_BYTES),
            )
        } catch (error: Exception) {
            sourcePdf.fill(0)
            throw error
        }
        var options: SignatureOptions? = null
        var output: BoundedPadesBuffer? = null
        var detachedContent: ByteArray? = null
        var material: CadesPreSignMaterial? = null
        try {
            val priorSignatures = checkNotNull(NativePdfSignatureHistory.inspect(sourcePdf, document))
            require(priorSignatures.size < NativePdfSignatureHistory.MAX_SIGNATURES)
            val signature = PDSignature().apply {
                setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                setSubFilter(PDSignature.SUBFILTER_ETSI_CADES_DETACHED)
                signDate = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                    timeInMillis = clock.millis()
                }
            }
            options = SignatureOptions().apply {
                setPreferredSignatureSize(PREFERRED_SIGNATURE_BYTES)
            }
            document.addSignature(signature, options)
            output = BoundedPadesBuffer(MAX_OUTPUT_PDF_BYTES)
            val external = document.saveIncrementalForExternalSigning(output)
            detachedContent = external.content.use { stream ->
                readPadesContent(stream, MAX_BYTE_RANGE_BYTES)
            }
            material = CadesDetachedCodec.createPreSign(
                content = detachedContent,
                expectedContentBytes = detachedContent.size,
                certificateChain = certificateChain,
                clock = clock,
                provider = provider,
                signingAlgorithm = contract.signingAlgorithm,
                signaturePolicy = contract.signaturePolicy,
            )
            detachedContent.fill(0)
            detachedContent = null
            val state = MiniAppletPadesState(
                resources = MiniAppletPdfResources(document, options, sourcePdf),
                externalSigningSupport = external,
                output = output,
                material = material,
                priorSignatures = priorSignatures,
            )
            options = null
            output = null
            material = null
            return ProtocolPrepareResult.Success(
                PreSignResult(request, state.signedAttributes(), state),
            )
        } catch (error: Exception) {
            material?.placeholderCms?.fill(0)
            material?.detachedContent?.fill(0)
            material?.signedAttributes?.fill(0)
            material?.signingCertificateFingerprint?.fill(0)
            detachedContent?.fill(0)
            output?.clear()
            runCatching { options?.close() }
            runCatching { document.close() }
            sourcePdf.fill(0)
            throw error
        }
    }

    internal fun isValidSignedPdf(
        bytes: ByteArray,
        originalPdf: ByteArray,
        priorSignatures: List<NativePdfPriorSignature>,
        signingCertificateFingerprint: ByteArray,
    ): Boolean = MiniAppletPdfVerifier(contract, provider).verify(
        bytes = bytes,
        originalPdf = originalPdf,
        priorSignatures = priorSignatures,
        signingCertificateFingerprint = signingCertificateFingerprint,
    )

    private fun NormalizedSignRequest.matchesContract(): Boolean =
        protocolId == contract.id &&
            context.profileId == contract.profileId &&
            context.profileVersion == contract.profileVersion &&
            context.origin.serialized == contract.initiatorOrigin &&
            contract.isSigningPage(context.pageUrl) &&
            safeDescription == contract.safeDescription &&
            algorithm == contract.signingAlgorithm &&
            format == SigningFormat.PADES


    private fun isExpectedDocument(pdfBytes: ByteArray, extraProperties: String): Boolean =
        extraProperties == contract.expectedExtraProperties &&
            pdfBytes.size in 5..MAX_PDF_BYTES && pdfBytes.startsWithPdfHeader()

    private fun ByteArray.startsWithPdfHeader(): Boolean =
        size >= 5 && this[0] == '%'.code.toByte() && this[1] == 'P'.code.toByte() &&
            this[2] == 'D'.code.toByte() && this[3] == 'F'.code.toByte() && this[4] == '-'.code.toByte()

    companion object {
        const val MAX_PDF_BYTES = 500_000
        private const val MAX_BYTE_RANGE_BYTES = 524_288
        internal const val MAX_OUTPUT_PDF_BYTES = 2 * 1024 * 1024
        internal const val PREFERRED_SIGNATURE_BYTES = 64 * 1024
        internal const val PDFBOX_MEMORY_BYTES = 16L * 1024 * 1024
        private const val MAX_CERTIFICATES = 10
    }
}

private class MiniAppletPdfVerifier(
    private val contract: MiniAppletPadesContract,
    private val provider: Provider,
) {
    fun verify(
        bytes: ByteArray,
        originalPdf: ByteArray,
        priorSignatures: List<NativePdfPriorSignature>,
        signingCertificateFingerprint: ByteArray,
    ): Boolean = runCatching {
        require(bytes.size in PDF_HEADER.size..MiniAppletPadesAdapter.MAX_OUTPUT_PDF_BYTES)
        require(startsWithPdfHeader(bytes))
        val memory = MemoryUsageSetting.setupMainMemoryOnly(MiniAppletPadesAdapter.PDFBOX_MEMORY_BYTES)
        PDDocument.load(bytes, "", null, null, memory).use { document ->
            val history = checkNotNull(NativePdfSignatureHistory.inspect(bytes, document))
            require(history.size == priorSignatures.size + 1 && history.dropLast(1) == priorSignatures)
            val added = checkNotNull(
                document.signatureDictionaries.singleOrNull { sig ->
                    val br = sig.byteRange
                    br?.size == BYTE_RANGE_FIELDS && br[2].toLong() + br[BYTE_RANGE_LAST] == bytes.size.toLong()
                },
            )
            require(added.filter == PDSignature.FILTER_ADOBE_PPKLITE.name)
            require(added.subFilter == PDSignature.SUBFILTER_ETSI_CADES_DETACHED.name)
            val range = readByteRange(added)
            verifyEmbeddedCms(bytes, originalPdf, added, range, signingCertificateFingerprint)
        }
    }.getOrDefault(false)

    private fun verifyEmbeddedCms(
        bytes: ByteArray,
        originalPdf: ByteArray,
        signature: PDSignature,
        range: IntArray,
        signingCertificateFingerprint: ByteArray,
    ): Boolean {
        val signedContent = checkNotNull(NativePdfByteRange.extract(bytes, range, originalPdf))
        val fromGap = signature.getContents(bytes)
        val rawContents = checkNotNull(signature.contents?.copyOf())
        var cmsBytes: ByteArray? = null
        return try {
            require(MessageDigest.isEqual(fromGap, rawContents))
            val rootLength = checkNotNull(
                NativeCmsBounds.paddedRootLength(rawContents, MiniAppletPadesAdapter.PREFERRED_SIGNATURE_BYTES),
            )
            cmsBytes = rawContents.copyOf(rootLength)
            CadesDetachedCodec.validate(
                signatureDocument = cmsBytes,
                detachedContent = signedContent,
                expectedContentBytes = signedContent.size,
                expectedCertificateFingerprint = signingCertificateFingerprint,
                provider = provider,
                signingAlgorithm = contract.signingAlgorithm,
                signaturePolicy = contract.signaturePolicy,
            )
        } finally {
            signedContent.fill(0)
            fromGap.fill(0)
            rawContents.fill(0)
            cmsBytes?.fill(0)
        }
    }

    private fun readByteRange(signature: PDSignature): IntArray {
        val array = checkNotNull(signature.cosObject.getDictionaryObject(COSName.BYTERANGE) as? COSArray)
        require(array.size() == BYTE_RANGE_FIELDS)
        return IntArray(BYTE_RANGE_FIELDS) { index ->
            val value = checkNotNull((array.getObject(index) as? COSInteger)?.longValue())
            require(value in 0L..Int.MAX_VALUE.toLong())
            value.toInt()
        }
    }

    private fun startsWithPdfHeader(bytes: ByteArray): Boolean =
        bytes.size >= PDF_HEADER.size && PDF_HEADER.indices.all { bytes[it] == PDF_HEADER[it] }

    private companion object {
        const val BYTE_RANGE_FIELDS = 4
        const val BYTE_RANGE_LAST = 3
        val PDF_HEADER = "%PDF-".toByteArray(Charsets.US_ASCII)
    }
}

private class MiniAppletPdfResources(
    private val document: PDDocument,
    private val options: SignatureOptions,
    private var sourcePdf: ByteArray,
) {
    fun sourcePdf(): ByteArray = sourcePdf

    fun close() {
        runCatching { options.close() }
        runCatching { document.close() }
        sourcePdf.fill(0)
        sourcePdf = ByteArray(0)
    }
}

private class MiniAppletPadesState(
    private val resources: MiniAppletPdfResources,
    val externalSigningSupport: ExternalSigningSupport,
    private val output: BoundedPadesBuffer,
    material: CadesPreSignMaterial,
    val priorSignatures: List<NativePdfPriorSignature>,
) : PreSignState {
    val expectedContentBytes = material.detachedContent.size
    private var placeholder = material.placeholderCms
    private var content = material.detachedContent
    private var fingerprint = material.signingCertificateFingerprint
    private var attributes = material.signedAttributes
    private var closed = false

    fun signedAttributes(): ByteArray = check(!closed).let { attributes.copyOf() }

    fun placeholderCms(): ByteArray = check(!closed).let { placeholder }
    fun detachedContent(): ByteArray = check(!closed).let { content }
    fun signingCertificateFingerprint(): ByteArray = check(!closed).let { fingerprint }
    fun sourcePdf(): ByteArray = check(!closed).let { resources.sourcePdf() }
    fun outputBytes(): ByteArray = check(!closed).let { output.toByteArray() }

    override fun close() {
        if (closed) return
        closed = true
        placeholder.fill(0)
        content.fill(0)
        fingerprint.fill(0)
        attributes.fill(0)
        placeholder = ByteArray(0)
        content = ByteArray(0)
        fingerprint = ByteArray(0)
        attributes = ByteArray(0)
        output.clear()
        resources.close()
    }
}

/** Reject the whole write before allocating or altering the retained prefix. */
internal class BoundedPadesBuffer(private val limit: Int) : ByteArrayOutputStream() {
    init { require(limit > 0) }

    override fun write(value: Int) {
        require(count < limit)
        super.write(value)
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        require(length in 0..(limit - count))
        super.write(bytes, offset, length)
    }

    fun clear() {
        buf.fill(0)
        reset()
    }
}

internal fun readPadesContent(input: InputStream, limit: Int): ByteArray {
    val result = BoundedPadesBuffer(limit)
    val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
    try {
        var count = input.read(chunk)
        while (count != -1) {
            require(count > 0)
            result.write(chunk, 0, count)
            count = input.read(chunk)
        }
        require(result.size() > 0)
        return result.toByteArray()
    } finally {
        chunk.fill(0)
        result.clear()
    }
}
