package dev.junta.firmamobile.signatureverify

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import dev.junta.firmamobile.afirma.servlet.NativePdfRevisionRange
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineDocumentVerification
import dev.junta.firmamobile.verification.OfflinePadesResult
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.io.IOException
import java.util.concurrent.CancellationException
import org.bouncycastle.cms.CMSException

/** Local, blocking worker API. Caller retains the input; no PDF or result is cached. */
internal object PadesReview {
    const val MAX_BYTES = OfflinePadesVerifier.MAX_BYTES
    private val detached = setOf("ETSI.CAdES.detached", "adbe.pkcs7.detached")

    fun inspect(pdf: ByteArray): PadesReport = inspectSnapshot(
        pdf,
        limit = PadesReport(PdfIntegrity.LIMIT_EXCEEDED),
        rejected = PadesReport(PdfIntegrity.NOT_VERIFIED),
    ) { bytes ->
        val proof = OfflinePadesVerifier.verify(bytes)
        val document = proof.document
        when {
            proof.status == OfflineCmsStatus.LIMIT_EXCEEDED -> PadesReport(PdfIntegrity.LIMIT_EXCEEDED)
            document == null -> PadesReport(PdfIntegrity.NOT_VERIFIED)
            else -> openInMemory(bytes).use { parsed ->
                val dictionaries = parsed.signatureDictionaries
                val rows = matchRevisions(bytes, dictionaries, document)
                val integrity = classify(proof, rows, dictionaries.isEmpty())
                PadesReport(integrity, rows, document.unsignedChanges)
            }
        }
    }

    // NativePdfSignatureHistory checked every gap and historical dictionary, and ordered
    // the detached proofs by strictly increasing revision end. Do not assume form field order.
    private fun matchRevisions(
        bytes: ByteArray,
        signatures: List<PDSignature>,
        proof: OfflineDocumentVerification,
    ): List<SignatureRevision> {
        val ordered = signatures.filter { it.cosObject.getNameAsString(COSName.TYPE) == "Sig" }
            .map { checkNotNull(NativePdfRevisionRange.revisionEnd(bytes, it.byteRange)) to it }
            .sortedBy { it.first }
        val outcomes = proof.signatures.iterator()
        val rows = ordered.map { (end, signature) ->
            val later = end < bytes.size
            if (signature.subFilter !in detached) {
                SignatureRevision(RevisionStatus.UNSUPPORTED, end, later)
            } else {
                val outcome = outcomes.next()
                require(outcome.laterChanges == later)
                if (outcome.verified) SignatureEvidence.verified(signature, end, outcome)
                else SignatureRevision(RevisionStatus.NOT_VERIFIED, end, later)
            }
        }
        require(!outcomes.hasNext())
        return rows
    }

    private fun classify(
        proof: OfflinePadesResult,
        rows: List<SignatureRevision>,
        noDictionaries: Boolean,
    ): PdfIntegrity {
        val document = checkNotNull(proof.document)
        val allVerified = rows.isNotEmpty() && rows.all { it.status == RevisionStatus.VERIFIED }
        return when {
            noDictionaries -> PdfIntegrity.NO_SIGNATURES
            proof.status == OfflineCmsStatus.UNSUPPORTED -> PdfIntegrity.UNSUPPORTED
            !allVerified -> PdfIntegrity.NOT_VERIFIED
            document.unsignedChanges -> PdfIntegrity.CHANGES_AFTER_SIGNING
            proof.status != OfflineCmsStatus.VERIFIED -> PdfIntegrity.NOT_VERIFIED
            document.verifiedTrailingTimestampCoverage -> PdfIntegrity.COVERED_BY_DOCUMENT_TIMESTAMP
            rows.last().hasLaterBytes -> PdfIntegrity.NOT_VERIFIED
            else -> PdfIntegrity.COVERED_BY_SIGNATURE
        }
    }
}

private const val SCRATCH_BYTES = 16_777_216L

internal fun openInMemory(bytes: ByteArray): PDDocument =
    PDDocument.load(bytes, "", null, null, MemoryUsageSetting.setupMainMemoryOnly(SCRATCH_BYTES))

/** Do not let provider or parser diagnostics, which can contain document text, escape into a report. */
internal fun <T> inspectSnapshot(pdf: ByteArray, limit: T, rejected: T, read: (ByteArray) -> T): T {
    if (pdf.size > PadesReview.MAX_BYTES) return limit
    var snapshot: ByteArray? = null
    return try {
        val bytes = pdf.copyOf().also { snapshot = it }
        if (OfflinePadesVerifier.isPdf(bytes)) read(bytes) else rejected
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        rejected
    } catch (_: CMSException) {
        rejected
    } catch (_: RuntimeException) {
        rejected
    } catch (_: StackOverflowError) {
        limit
    } catch (_: OutOfMemoryError) {
        limit
    } finally {
        snapshot?.fill(0)
    }
}
