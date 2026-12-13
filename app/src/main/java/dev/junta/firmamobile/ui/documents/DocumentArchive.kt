package dev.junta.firmamobile.ui.documents

import android.content.Context
import dev.junta.firmamobile.R
import dev.junta.firmamobile.docfiling.ArchiveFormat
import dev.junta.firmamobile.docfiling.DocumentFiling
import dev.junta.firmamobile.expediente.ExpedienteArchive
import dev.junta.firmamobile.expediente.ExpedienteDocument
import dev.junta.firmamobile.gestorledger.FiledProcedure
import dev.junta.firmamobile.gestorledger.FilingKey
import dev.junta.firmamobile.gestorledger.FilingStatus
import dev.junta.firmamobile.gestorledger.GestorLedger
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.vaultindex.VaultIndex
import dev.junta.firmamobile.vaultindex.VaultTag
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

private const val MAX_ARCHIVE_BYTES = 26_000_000L
private const val COLUMNS = 4

internal suspend fun Context.archive(files: List<DocumentFile>, clock: Clock): ToolReport {
    val entries = files.map {
        ExpedienteDocument(ExpedienteDocument.Kind.DOCUMENT, it.name, it.bytes.size.toLong()) {
            it.bytes.inputStream()
        }
    }
    val task = currentCoroutineContext()
    val output = ExpedienteArchive(cacheDir, clock).withVerifiedArchive(entries, { !task.isActive }) { input, length ->
        require(length in 1..MAX_ARCHIVE_BYTES)
        input.readBytes().also { check(it.size.toLong() == length) }
    }
    return ToolReport(
        getString(R.string.dv_zip_ready, entries.size),
        DocumentArtifact("expediente.zip", "application/zip", output),
    )
}

/** No disk catalogue. Search only user-selected display names; discard the key when the operation ends. */
internal fun Context.findDocuments(files: List<DocumentFile>, query: String): ToolReport {
    val seed = ByteArray(VaultTag.SIZE).also { SecureRandom().nextBytes(it) }
    val key = try {
        SecretKeySpec(seed, "HmacSHA256")
    } finally {
        seed.fill(0)
    }
    var index = VaultIndex.empty(key)
    val names = mutableMapOf<UUID, String>()
    for (file in files) {
        val addition = index.add(key, file.name)
        names[addition.id] = file.name
        index = addition.index
    }
    val results = index.fragmentCandidates(key, query).mapNotNull(names::get).filter {
        VaultIndex.matchesFragments(it, query)
    }
    return ToolReport((listOf(getString(R.string.dv_results, results.size)) + results).joinToString("\n"))
}

internal fun Context.fileCopy(file: DocumentFile, agency: String, date: LocalDate): ToolReport {
    require(PdfPreviewSource.isPdf(file.bytes))
    val plan = DocumentFiling("Local", date, agency, file.name.substringBeforeLast('.'), ArchiveFormat.PDF)
    val destination = plan.preview()
    return ToolReport(
        getString(R.string.dv_new_name, destination.fileName),
        DocumentArtifact(destination.fileName, PDF_TYPE, file.bytes.copyOf()),
    )
}

/** Only explicitly transcribed filings; file names, creation dates and PDFs are never proof of submission. */
internal fun Context.activityReport(records: String): ToolReport {
    val ledger = GestorLedger()
    val rows = records.lines().filter(String::isNotBlank)
    rows.forEach { row ->
        val cells = row.split('|').map(String::trim)
        require(cells.size == COLUMNS)
        val (date, agency, reference) = cells
        val title = cells.last()
        val whenFiled = LocalDate.parse(date).atStartOfDay().toInstant(ZoneOffset.UTC)
        val key = FilingKey("local", reference)
        ledger.record(FiledProcedure(key, whenFiled, agency, title, FilingStatus.UNKNOWN))
    }
    val output = ledger.report("local").toCsvUtf8()
    return ToolReport(
        getString(R.string.dv_results, rows.size),
        DocumentArtifact("tramites.csv", "text/csv", output),
    )
}
