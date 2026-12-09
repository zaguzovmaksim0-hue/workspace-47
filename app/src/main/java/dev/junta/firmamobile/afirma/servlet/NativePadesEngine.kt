package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.LocalSignatureError
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.PdfPreviewSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Clock
import java.util.Calendar
import java.util.TimeZone
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive

/** PDF signatures through the existing Android PDFBox and CMS
 * implementations. No profile, endpoint, key export, timestamp or network API.
 * The byte-preserving incremental output is independently re-opened and checked
 * before it is eligible for the existing explicit one-shot upload. */
internal class NativePadesEngine(
    private val clock: Clock = Clock.systemUTC(),
    private val maxInputBytes: Int = NativeAfirmaLimits.PDF_INPUT_BYTES,
    private val maxOutputBytes: Int = NativeAfirmaLimits.PDF_OUTPUT_BYTES,
    private val cms: NativeCadesEngine = NativeCadesEngine(
        maxInputBytes = maxOutputBytes, maxOutputBytes = SIGNATURE_SPACE, clock = clock,
        includeSigningTime = false,
    ),
) {
    init {
        require(maxInputBytes in 1..NativeAfirmaLimits.PDF_INPUT_BYTES &&
            maxOutputBytes in 1..NativeAfirmaLimits.PDF_OUTPUT_BYTES)
    }

    fun sign(pdf: ByteArray, identity: UnlockedIdentity, algorithm: SigningAlgorithm,
        options: NativePadesOptions = NativePadesOptions(), requireExistingSignature: Boolean = false): LocalSignatureResult {
        if (pdf.size > maxInputBytes) return failure(LocalSignatureError.INPUT_TOO_LARGE)
        if (!algorithm.acceptsCertificate(identity.certificate)) return failure(LocalSignatureError.UNSUPPORTED_KEY)
        if (!PdfPreviewSource.hasPdfHeaderInPrefix(pdf)) return failure()
        val original = pdf.copyOf()
        val output = ClearingOutput(maxOutputBytes)
        var range: ByteArray? = null
        var encoded: ByteArray? = null
        return try {
            check(identity.chain.size <= 10)
            val usage = identity.certificate.keyUsage
            check(algorithm.acceptsCertificate(identity.certificate) &&
                (usage == null || usage.getOrElse(0) { false } || usage.getOrElse(1) { false }))
            load(original).use { document ->
                // Verify previous approval signatures before accessing the new
                // private key. Certified/locked documents and blank signature
                // fields remain unsupported rather than silently altered.
                val previous = checkNotNull(NativePdfSignatureHistory.inspect(original, document))
                check(previous.size < NativePdfSignatureHistory.MAX_SIGNATURES)
                check(!requireExistingSignature || previous.isNotEmpty())
                val signature = PDSignature().apply {
                    setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                    setSubFilter(COSName.getPDFName(options.effectiveSubFilter))
                    signDate = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = clock.millis() }
                    options.reason?.let { reason = it }
                    options.location?.let { location = it }
                    options.contact?.let { contactInfo = it }
                }
                SignatureOptions().use { size ->
                    size.setPreferredSignatureSize(SIGNATURE_SPACE)
                    NativePadesVisibleWidget.addSignature(
                        document, signature, size, options.visiblePlacement, identity.certificate,
                    )
                    val external = document.saveIncrementalForExternalSigning(output)
                    // The document cannot be mutated after this call.
                    range = external.content.use { digestBounded(it, maxOutputBytes, algorithm) }
                    val signed = cms.signDigestWithPolicy(checkNotNull(range), identity, algorithm, options.policy)
                    when (signed) {
                        is LocalSignatureResult.Failure -> return signed
                        is LocalSignatureResult.Success -> signed.signature.use { result ->
                            result.withBytes { bytes ->
                                check(bytes.size <= SIGNATURE_SPACE)
                                external.setSignature(bytes)
                            }
                        }
                    }
                }
            }
            encoded = output.toByteArray()
            if (!verify(checkNotNull(encoded), original, identity.certificate, algorithm, options)) return failure()
            val owned = checkNotNull(encoded)
            encoded = null
            LocalSignatureResult.Success(LocalSignature(owned))
        } catch (_: LimitExceeded) {
            failure(LocalSignatureError.OUTPUT_TOO_LARGE)
        } catch (_: Exception) {
            failure()
        } finally {
            original.fill(0); range?.fill(0); encoded?.fill(0); output.erase()
        }
    }

    /** Content, certificate, algorithm, dictionary and exact byte-range bound.
     * A valid signature over some unrelated bytes is not accepted as this PDF. */
    fun verify(signedPdf: ByteArray, original: ByteArray, certificate: X509Certificate,
        algorithm: SigningAlgorithm, options: NativePadesOptions = NativePadesOptions()): Boolean = runCatching {
        if (original.size !in 5..maxInputBytes || signedPdf.size !in 5..maxOutputBytes) return false
        if (!PdfPreviewSource.hasPdfHeaderInPrefix(original) ||
            !PdfPreviewSource.hasPdfHeaderInPrefix(signedPdf)
        ) return false
        val previous = load(original).use { source ->
            val history = NativePdfSignatureHistory.inspect(original, source) ?: return false
            history to NativePadesWidgetHistory.capture(source)
        }
        load(signedPdf).use { document ->
            val all = NativePdfSignatureHistory.inspect(signedPdf, document) ?: return false
            if (all.size != previous.first.size + 1 || all.dropLast(1) != previous.first) return false
            val signature = document.signatureDictionaries.singleOrNull {
                val range = it.byteRange
                range?.size == 4 && range[2].toLong() + range[3] == signedPdf.size.toLong()
            } ?: return false
            if (signature.filter != PDSignature.FILTER_ADOBE_PPKLITE.name ||
                signature.subFilter != options.effectiveSubFilter || signature.signDate == null
            ) return false
            if (signature.reason != options.reason || signature.location != options.location ||
                signature.contactInfo != options.contact
            ) return false
            if (!NativePadesVisibleWidget.matches(document, signature, options.visiblePlacement, certificate)
            ) return false
            if (NativePadesWidgetHistory.capture(document, signature) != previous.second) return false
            val array = signature.cosObject.getDictionaryObject(COSName.BYTERANGE) as? com.tom_roush.pdfbox.cos.COSArray ?: return false
            if (array.size() != 4) return false
            val range = IntArray(4)
            for (index in 0..3) {
                val value = (array.getObject(index) as? COSInteger)?.longValue() ?: return false
                if (value !in 0..Int.MAX_VALUE.toLong()) return false
                range[index] = value.toInt()
            }
            val content = NativePdfByteRange.digest(signedPdf, range, original, digestName(algorithm)) ?: return false
            var rawCms: ByteArray? = null
            var cmsBytes: ByteArray? = null
            try {
                // Bind the excluded hex gap to this exact dictionary's Contents.
                val fromGap = signature.getContents(signedPdf)
                try { if (!MessageDigest.isEqual(fromGap, signature.contents)) return false }
                finally { fromGap.fill(0) }
                rawCms = signature.contents
                val consumed = NativeCmsBounds.paddedRootLength(rawCms, SIGNATURE_SPACE) ?: return false
                cmsBytes = rawCms.copyOf(consumed)
                val canonical = ASN1Primitive.fromByteArray(cmsBytes).getEncoded(ASN1Encoding.DER)
                try { if (!MessageDigest.isEqual(canonical, cmsBytes)) return false }
                finally { canonical.fill(0) }
                cms.verifyDigestWithPolicy(cmsBytes, content, certificate, algorithm, options.policy)
            } finally { content.fill(0); rawCms?.fill(0); cmsBytes?.fill(0) }
        }
    }.getOrDefault(false)

    // The byte-array overload reuses the owned input as its random-access source.
    // The InputStream overload also copied the entire PDF into the scratch budget.
    private fun load(bytes: ByteArray): PDDocument = PDDocument.load(
        bytes, "", null, null, MemoryUsageSetting.setupMainMemoryOnly(16L * 1024 * 1024))
    private fun failure(code: LocalSignatureError = LocalSignatureError.SIGNATURE_FAILED) = LocalSignatureResult.Failure(code)
    private fun digestBounded(input: InputStream, limit: Int, algorithm: SigningAlgorithm): ByteArray {
        val digest = MessageDigest.getInstance(digestName(algorithm))
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L
        return try {
            var count = readProgress(input, buffer)
            while (count >= 0) {
                total += count
                if (total > limit) throw LimitExceeded()
                digest.update(buffer, 0, count)
                count = readProgress(input, buffer)
            }
            digest.digest()
        } finally { buffer.fill(0) }
    }

    private fun readProgress(input: InputStream, buffer: ByteArray): Int {
        val count = input.read(buffer)
        return if (count != 0) count else {
            val value = input.read()
            if (value < 0) -1 else {
                buffer[0] = value.toByte()
                1
            }
        }
    }

    private fun digestName(algorithm: SigningAlgorithm): String = when (algorithm) {
        SigningAlgorithm.SHA1_WITH_RSA -> "SHA-1"
        SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA256_WITH_ECDSA -> "SHA-256"
        SigningAlgorithm.SHA384_WITH_RSA, SigningAlgorithm.SHA384_WITH_ECDSA -> "SHA-384"
        SigningAlgorithm.SHA512_WITH_RSA, SigningAlgorithm.SHA512_WITH_ECDSA -> "SHA-512"
    }

    private class LimitExceeded : IOException("PDF output exceeds supported budget")
    private class ClearingOutput(private val limit: Int) : ByteArrayOutputStream() {
        override fun write(value: Int) {
            if (count >= limit) throw LimitExceeded()
            reserve(count + 1)
            super.write(value)
        }
        override fun write(bytes: ByteArray, off: Int, len: Int) {
            if (len < 0 || count.toLong() + len > limit) throw LimitExceeded()
            reserve(count + len)
            super.write(bytes, off, len)
        }
        private fun reserve(required: Int) {
            if (required <= buf.size) return
            val next = maxOf(required, minOf(limit.toLong(), buf.size.toLong() * 2).toInt())
            val previous = buf
            buf = previous.copyOf(next)
            previous.fill(0)
        }
        fun erase() { buf.fill(0); reset() }
    }
    companion object {
        private const val SIGNATURE_SPACE = 65_536
        private const val STREAM_BUFFER_BYTES = 16_384
    }
}
