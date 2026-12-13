package dev.junta.firmamobile.ui.documents

import android.content.Context
import dev.junta.firmamobile.R
import dev.junta.firmamobile.acroform.AcroFormInspector
import dev.junta.firmamobile.acroform.FormInspection
import dev.junta.firmamobile.pagehygiene.PageHygiene
import dev.junta.firmamobile.pagehygiene.PageReview
import dev.junta.firmamobile.pagehygiene.PreviewInk
import dev.junta.firmamobile.pdfacheck.PdfAPreflight
import dev.junta.firmamobile.pdfacheck.PdfAVerdict
import dev.junta.firmamobile.pdfdiff.PageChange
import dev.junta.firmamobile.pdfdiff.PdfDiff
import dev.junta.firmamobile.pdfdiff.PdfDiffResult
import dev.junta.firmamobile.signatureverify.CsvReview

private const val DETAIL_LIMIT = 40
private const val LABEL_LIMIT = 100

internal suspend fun Context.reviewPages(pdf: ByteArray): String {
    val report = PageHygiene.inspect(pdf) as? PageReview.Report ?: return getString(R.string.dv_unavailable)
    val blank = report.pages.filter { it.ink != PreviewInk.PRESENT }
    val duplicate = report.pages.filter { it.match != null }
    val rotate = report.pages.filter { (it.correctClockwise ?: 0) != 0 }
    return listOf(
        getString(R.string.dv_count, report.pages.size),
        getString(R.string.dv_blank, blank.joinToString { it.number.toString() }.ifEmpty { "—" }),
        getString(R.string.dv_repeated, duplicate.joinToString { it.number.toString() }.ifEmpty { "—" }),
        getString(R.string.dv_turn, rotate.joinToString { it.number.toString() }.ifEmpty { "—" }),
    ).joinToString("\n")
}

internal fun Context.formReview(bytes: ByteArray): ToolReport {
    val inspection = bytes.inputStream().use { AcroFormInspector.inspect(it) }
    val message = when (inspection) {
        FormInspection.NoForm -> getString(R.string.dv_no_form)
        FormInspection.UnsupportedXfa -> getString(R.string.dv_xfa)
        is FormInspection.Preview -> {
            val required = inspection.fields.filter { it.required }
            val summary = getString(R.string.dv_form_count, inspection.fields.size, required.size)
            val names = required.take(DETAIL_LIMIT).map { (it.label ?: it.name).take(LABEL_LIMIT) }
            (listOf(summary) + names).joinToString("\n")
        }
        else -> getString(R.string.dv_unavailable)
    }
    return ToolReport(message)
}

internal fun Context.preflight(bytes: ByteArray): ToolReport {
    val report = PdfAPreflight.inspect(bytes)
    val label = when (report.verdict) {
        PdfAVerdict.NO_ISSUES_DETECTED -> R.string.dv_preflight_clear
        PdfAVerdict.CANNOT_ASSESS -> R.string.dv_unavailable
        PdfAVerdict.ISSUES_FOUND -> R.string.dv_preflight_found
    }
    val limits = getString(R.string.dv_preflight_count, report.issues.size, report.gaps.size)
    return ToolReport(getString(label) + "\n" + limits)
}

internal suspend fun Context.compareFiles(files: List<DocumentFile>): ToolReport {
    val compared = PdfDiff.compare(files.first().bytes, files.last().bytes) as? PdfDiffResult.Compared
        ?: return ToolReport(getString(R.string.dv_unavailable))
    val changed = compared.pages.filterNot { it.kind == PageChange.NO_CHANGE_DETECTED }
    val pages = changed.take(DETAIL_LIMIT).map { page ->
        val left = page.before?.number?.toString() ?: "—"
        val right = page.after?.number?.toString() ?: "—"
        val amountsOrDates = page.text.count { it.hints.isNotEmpty() }
        getString(R.string.dv_delta, left, right, page.text.size, amountsOrDates, page.regions.size)
    }
    return ToolReport((listOf(getString(R.string.dv_differences, changed.size)) + pages).joinToString("\n"))
}

internal fun Context.reviewCodes(bytes: ByteArray): ToolReport {
    val codes = CsvReview.inspect(bytes).codes
    val rows = codes.map { code ->
        listOfNotNull("${code.kind} · ${code.code}", code.checkerHint.officialUrl).joinToString("\n")
    }
    return ToolReport((listOf(getString(R.string.dv_codes_found, rows.size)) + rows).joinToString("\n"))
}
