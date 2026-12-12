package dev.junta.firmamobile.docintel

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.Writer
import java.nio.CharBuffer

/** Bound work before PDFBox accumulates and sorts the page, not just at the output writer. */
internal class BoundedTextStripper(
    private val budget: PdfReadBudget,
    private val outputPage: BoundedPageWriter,
) : PDFTextStripper() {
    private var pageGlyphs = 0
    private var glyphs = 0

    init {
        sortByPosition = true
        setShouldSeparateByBeads(false)
        lineSeparator = "\n"
        pageEnd = ""
    }

    override fun startPage(page: PDPage) {
        budget.checkpoint()
        if (currentPageNo !in 1..PdfLimits.PAGES) throw PdfReadStop()
        pageGlyphs = 0
        super.startPage(page)
    }

    override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
        budget.checkpoint()
        super.processOperator(operator, operands)
    }

    override fun processTextPosition(text: TextPosition) {
        budget.checkpoint()
        pageGlyphs++
        glyphs++
        if (pageGlyphs > PdfLimits.PAGE_CHARS || glyphs > PdfLimits.TOTAL_CHARS) throw PdfReadStop()
        super.processTextPosition(text)
    }

    override fun endPage(page: PDPage) {
        super.endPage(page)
        budget.checkpoint()
        outputPage.deliver(currentPageNo)
    }
}

internal class BoundedPageWriter(private val sink: (Int, CharSequence) -> Unit) : Writer() {
    private val chars = CharArray(PdfLimits.PAGE_CHARS)
    private var used = 0
    private var total = 0
    var textPages = 0
        private set

    override fun write(input: CharArray, offset: Int, length: Int) {
        if (length > chars.size - used || length > PdfLimits.TOTAL_CHARS - total) throw PdfReadStop()
        input.copyInto(chars, used, offset, offset + length)
        used += length
        total += length
    }

    fun deliver(page: Int) {
        try {
            val view = CharBuffer.wrap(chars, 0, used).asReadOnlyBuffer()
            // A scanned page can retain only a selectable page counter. It is still unread.
            if (view.any { it.isLetterOrDigit() } && !isOnlyCounter(view)) {
                sink(page, view)
                textPages++
            }
        } finally {
            clear()
        }
    }

    private fun isOnlyCounter(page: CharSequence): Boolean =
        page.length <= MAX_COUNTER && PAGE_COUNTER.matches(page)

    override fun flush() = Unit
    override fun close() = clear()

    private fun clear() {
        chars.fill('\u0000', 0, used)
        used = 0
    }

    private companion object {
        const val MAX_COUNTER = 64
        val PAGE_COUNTER = Regex(
            """\s*(?:(?:p[áàa](?:gina|xina|g[.]?)|page)\s*)?[0-9]{1,4}""" +
                """(?:\s*(?:de|of|/)\s*[0-9]{1,4}|[.]?\s*orrialdea)?\s*""",
            RegexOption.IGNORE_CASE,
        )
    }
}
