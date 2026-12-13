package dev.junta.firmamobile.ui.documents

import android.content.Context
import dev.junta.firmamobile.R
import dev.junta.firmamobile.paperqr.PaperReading
import dev.junta.firmamobile.paperqr.inspectPaperCode
import dev.junta.firmamobile.pdfcompress.PdfCompression
import dev.junta.firmamobile.pdfcompress.PdfCompressor
import dev.junta.firmamobile.pdfcompress.PdfUploadLimit
import dev.junta.firmamobile.safeshare.SafeShare
import dev.junta.firmamobile.safeshare.SafeSharePage
import dev.junta.firmamobile.safeshare.SafeShareRequest
import dev.junta.firmamobile.pdfcompress.readStrictPdf
import dev.junta.firmamobile.pdfcompress.SignatureEvidenceException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import dev.junta.firmamobile.ui.offlineverification.checkArchivedTimestamp
import dev.junta.firmamobile.ui.offlineverification.inspectCertificateClaim
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.LocalDate

internal const val PDF_TYPE = "application/pdf"
private const val MAX_PROTECTED_PAGES = 6
private const val CERTIFICATE_LIMIT = 64 * 1024

internal class DocumentTask(
    val action: DocumentAction,
    val files: List<DocumentFile>,
    val text: String,
    val limit: PdfUploadLimit,
)

internal suspend fun Context.runTool(task: DocumentTask, clock: Clock = Clock.systemDefaultZone()): ToolReport {
    val files = task.files
    val text = task.text.trim()
    require(files.size in task.action.slots)
    require(task.action.field == null || text.isNotEmpty())
    return when (task.action) {
        DocumentAction.COMPRESS -> compress(files.single().bytes, task.limit)
        DocumentAction.CHECK_PAGES -> ToolReport(reviewPages(files.single().bytes))
        DocumentAction.PREFLIGHT -> preflight(files.single().bytes)
        DocumentAction.COMPARE -> compareFiles(files)
        DocumentAction.FIELDS -> formReview(files.single().bytes)
        DocumentAction.PROTECTED_COPY -> watermarked(files.single().bytes, text, LocalDate.now(clock))
        DocumentAction.CODES -> reviewCodes(files.single().bytes)
        DocumentAction.PAPER -> decodePaper(text)
        DocumentAction.TIMESTAMP -> timestamp(files)
        DocumentAction.CERTIFICATE -> issuer(files.single(), clock)
        else -> runArchiveTool(task, text, clock)
    }
}

private suspend fun Context.runArchiveTool(task: DocumentTask, text: String, clock: Clock): ToolReport {
    val files = task.files
    return when (task.action) {
        DocumentAction.COORDINATE -> JointReview(files).next(this)
        DocumentAction.ZIP -> archive(files, clock)
        DocumentAction.FIND -> findDocuments(files, text)
        DocumentAction.FILE_COPY -> fileCopy(files.single(), text, LocalDate.now(clock))
        DocumentAction.ACTIVITY -> activityReport(text)
        else -> error("Unsupported action")
    }
}

internal suspend fun Context.compress(bytes: ByteArray, limit: PdfUploadLimit): ToolReport {
    return when (val result = PdfCompressor.compress(bytes, limit)) {
        PdfCompression.AlreadyFits -> ToolReport(getString(R.string.dv_fits))
        is PdfCompression.Copy -> ToolReport(
            getString(R.string.dv_size, bytes.size, result.bytes.size),
            DocumentArtifact("compacto.pdf", PDF_TYPE, result.bytes),
        )
        PdfCompression.Rejected.SIGNATURE -> ToolReport(getString(R.string.dv_signed))
        else -> ToolReport(getString(R.string.dv_unavailable))
    }
}

private suspend fun Context.watermarked(pdf: ByteArray, recipient: String, date: LocalDate): ToolReport {
    val job = currentCoroutineContext()
    val pages = try {
        readStrictPdf(pdf, { job.ensureActive() }) { document ->
            require(document.numberOfPages in 1..MAX_PROTECTED_PAGES)
            List(document.numberOfPages) { SafeSharePage(it, emptyList()) }
        }
    } catch (_: SignatureEvidenceException) {
        return ToolReport(getString(R.string.dv_signed))
    }
    val request = SafeShareRequest(recipient, date, pages, grayscale = true)
    val output = checkNotNull(SafeShare.protect(pdf, request))
    return ToolReport(getString(R.string.dv_check_copy), DocumentArtifact("copia.pdf", PDF_TYPE, output))
}

private fun Context.decodePaper(value: String): ToolReport {
    val message = when (val code = inspectPaperCode(value)) {
        is PaperReading.Invoice -> getString(R.string.dv_invoice, code.issued.toString(), code.total.toPlainString())
        is PaperReading.Reference -> getString(R.string.dv_reference, code.revealCode())
        else -> getString(R.string.dv_unavailable)
    }
    return ToolReport(message)
}

private fun Context.timestamp(files: List<DocumentFile>): ToolReport {
    val token = files.last().bytes
    val verified = checkArchivedTimestamp(files.first().bytes, token)
    val message = if (verified != null) {
        getString(R.string.dv_time_found, verified.toString())
    } else {
        getString(R.string.dv_unavailable)
    }
    return ToolReport(message)
}

internal fun DocumentFile.certificate(): X509Certificate {
    require(bytes.size in 1..CERTIFICATE_LIMIT)
    return bytes.inputStream().use { source ->
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(source)
        require(source.available() == 0)
        certificate as X509Certificate
    }
}

private fun Context.issuer(file: DocumentFile, clock: Clock): ToolReport {
    val label = inspectCertificateClaim(file.certificate(), clock.instant())
    return ToolReport(getString(label))
}
