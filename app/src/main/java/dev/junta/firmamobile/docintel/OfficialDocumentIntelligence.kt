package dev.junta.firmamobile.docintel

import java.text.Normalizer
import java.util.Locale

internal object OfficialDocumentIntelligence {
    suspend fun read(source: OfficialPdfSource): DocumentReading {
        val collector = OfficialPageCollector()
        return when (val result = OfficialPdfReader.inspect(source, collector::accept)) {
            is PdfRead.Complete -> collector.finish(result)
            is PdfRead.Refusal -> DocumentReading.Unavailable(result)
        }
    }
}

/** One per read. Only exact headings and bounded structured findings survive each borrowed page. */
internal class OfficialPageCollector {
    private val headings = mutableSetOf<OfficialHeading>()
    private val references = mutableListOf<OfficialReference>()
    private val terms = mutableListOf<LiteralTerm>()
    private var omitted = false
    private val exceptions = SpanishTerms.ExceptionCheck()
    private var possibleException = false

    fun accept(page: Int, text: CharSequence) {
        require(page in 1..PdfLimits.PAGES && text.length <= PdfLimits.PAGE_CHARS)
        text.lineSequence().forEachIndexed { index, raw ->
            if (raw.length > MAX_LINE || raw.any(::isControl)) {
                omitted = true
            } else {
                val line = Normalizer.normalize(raw, Normalizer.Form.NFC).trim().replace(SPACES, " ")
                if (page == 1 && index < HEADER_LINES) heading(line)?.let { headings.add(it) }
                OfficialReferences.parse(line, page)?.let(::record)
                collectTerms(line, page)
            }
        }
    }

    fun finish(coverage: PdfRead.Complete): DocumentReading.Summary =
        DocumentReading.Summary(
            coverage, headings.singleOrNull(), references.toList(), terms.toList(), omitted, possibleException,
        )

    private fun collectTerms(line: String, page: Int) {
        if (!possibleException && exceptions.matches(line)) possibleException = true
        val recognized = SpanishTerms.recognize(line, page).toList()
        if (SpanishTerms.hasUnmatchedTerm(line, recognized)) omitted = true
        recognized.forEach(::record)
    }

    private fun record(item: OfficialReference) {
        if (references.any { it.field == item.field && it.value == item.value }) return
        if (references.size < MAX_REFERENCES) references += item else omitted = true
    }

    private fun record(term: LiteralTerm) {
        if (terms.size < MAX_TERMS) terms += term else omitted = true
    }

    private fun heading(line: String): OfficialHeading? = when (line.uppercase(Locale.ROOT)) {
        "JUSTIFICANTE DE REGISTRO", "JUSTIFICANTE DE REGISTRO DE ENTRADA",
        "RECIBO DE PRESENTACIÓN", "JUSTIFICANTE DE PRESENTACIÓN" -> OfficialHeading.FILING_RECEIPT
        "JUSTIFICANTE DE PAGO", "JUSTIFICANTE DE INGRESO" -> OfficialHeading.PAYMENT_RECEIPT
        "REQUERIMIENTO", "REQUERIMIENTO DE SUBSANACIÓN" -> OfficialHeading.REQUIREMENT
        "NOTIFICACIÓN", "NOTIFICACIÓN ELECTRÓNICA" -> OfficialHeading.NOTIFICATION
        "RESOLUCIÓN", "RESOLUCION" -> OfficialHeading.DECISION
        "CERTIFICADO" -> OfficialHeading.CERTIFICATE
        else -> null
    }

    private fun isControl(char: Char): Boolean =
        char.category == CharCategory.FORMAT || (char.isISOControl() && char != '\t')

    private companion object {
        const val MAX_LINE = 480
        const val HEADER_LINES = 12
        const val MAX_REFERENCES = 12
        const val MAX_TERMS = 8
        val SPACES = Regex("[ \\t\\p{Zs}]+")
    }
}
