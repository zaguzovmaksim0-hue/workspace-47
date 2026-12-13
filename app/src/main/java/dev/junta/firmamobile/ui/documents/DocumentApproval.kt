package dev.junta.firmamobile.ui.documents

import android.content.Context
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.afirma.servlet.NativePadesEngine
import dev.junta.firmamobile.afirma.servlet.NativePadesOptions
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSigningSnapshot
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.filesanitizer.suggestDocumentName
import dev.junta.firmamobile.proofledger.ProofKind
import dev.junta.firmamobile.proofledger.ProofLedger
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.receipt.SigningReceiptData
import dev.junta.firmamobile.signing.receipt.SigningReceiptFormatter
import dev.junta.firmamobile.signing.receipt.SigningReceiptPdfGenerator
import dev.junta.firmamobile.signing.receipt.receiptLabels
import java.io.Closeable
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.time.Clock
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

private const val HEX_BASE = 16

internal fun ByteArray.documentDigest(): String = MessageDigest.getInstance("SHA-256").digest(this).toHexString()

/** Never sign a replacement document, or use another certificate after consent. */
internal class DocumentApproval(
    private val session: CertificateSession,
    val file: DocumentFile,
    private val snapshot: CertificateSigningSnapshot,
    val pages: String,
) : Closeable {
    val owner = snapshot.summary.ownerName
    val generation = snapshot.generation
    val digest = file.bytes.documentDigest()
    val preview = PdfPreviewSource.copyOf(file.bytes, FILE_LIMIT)
    val permittedSize get() = file.bytes.size <= NativeAfirmaLimits.PDF_INPUT_BYTES
    private val claimed = AtomicBoolean()

    fun authorize() {
        val identity = checkNotNull(session.identityForSigning(snapshot))
        check(session.isCertificateValidNow(identity.certificate))
    }

    fun sign(placement: NativePadesVisiblePlacement?, clock: Clock = Clock.systemUTC()): SignedCopy {
        check(claimed.compareAndSet(false, true))
        authorize()
        check(permittedSize && digest == file.bytes.documentDigest())
        val identity = checkNotNull(session.revocableIdentityForSigning(snapshot))
        val algorithm = if (identity.certificate.publicKey is ECPublicKey) {
            SigningAlgorithm.SHA256_WITH_ECDSA
        } else {
            SigningAlgorithm.SHA256_WITH_RSA
        }
        val signedAt = clock.instant()
        val engine = NativePadesEngine(Clock.fixed(signedAt, clock.zone))
        val options = NativePadesOptions(visiblePlacement = placement)
        val result = engine.sign(file.bytes, identity, algorithm, options)
        check(result is LocalSignatureResult.Success)
        return result.signature.use { signature ->
            signature.withBytes { bytes ->
                authorize()
                val data = receipt(identity, signedAt, bytes.documentDigest())
                SignedCopy(DocumentArtifact(data.signedFileName, PDF_TYPE, bytes.copyOf()), data)
            }
        }
    }

    private fun receipt(identity: UnlockedIdentity, instant: Instant, digest: String): SigningReceiptData {
        val stem = file.name.substringBeforeLast('.').replace('"', '_')
        val header = "attachment; filename=\"$stem-firmado.pdf\""
        val name = suggestDocumentName(header, PDF_TYPE, listOf(file.name)) ?: "firma.pdf"
        return SigningReceiptData(
            documentName = file.name,
            signedFileName = name,
            sha256Hex = digest,
            signerCommonName = owner,
            signerIdentifier = "",
            issuerName = snapshot.summary.issuerName,
            certificateSerialHex = identity.certificate.serialNumber.toString(HEX_BASE),
            signedAtUtcIso = instant.toString(),
            signatureFormat = "PAdES",
        )
    }

    fun revoke() = snapshot.close()

    override fun close() {
        snapshot.close()
        preview.close()
        file.close()
    }
}

internal class SignedCopy(val output: DocumentArtifact, val metadata: SigningReceiptData) : Closeable {
    /** Generate only on explicit request. The local record is NOT an acknowledgement by a portal. */
    fun localReceipt(context: Context): Pair<DocumentArtifact, String> {
        val receipt = SigningReceiptPdfGenerator.generateToBytes(metadata, receiptLabels(context))
        var transferred = false
        return try {
            val time = Instant.parse(metadata.signedAtUtcIso).toEpochMilli()
            val proof = ProofLedger.empty().append(ProofKind.RECEIPT, time, receipt.inputStream())
            val name = SigningReceiptFormatter.buildSafeFileName(metadata)
            val output = DocumentArtifact(name, PDF_TYPE, receipt)
            (output to proof.entries.single().fileHash).also { transferred = true }
        } finally {
            if (!transferred) receipt.fill(0)
        }
    }

    override fun close() = output.close()
}
