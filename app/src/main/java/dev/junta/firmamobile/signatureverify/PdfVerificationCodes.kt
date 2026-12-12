package dev.junta.firmamobile.signatureverify

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.Writer
import java.nio.CharBuffer
import java.util.concurrent.CancellationException

private const val MAX_PAGES = 16
private const val MAX_PAGE_CHARS = 16_384
private const val MAX_OPERATORS = 65_536
private const val MAX_EXTRACTION_NANOS = 5_000_000_000L

/** Only decoded page text. Never scrape raw bytes, annotations, metadata or embedded URLs.
 * PDFBox resources are initialized by the app. Exceeding a budget discards all candidates. */
internal fun readCodePages(document: PDDocument, collector: CodeCollector) {
    require(!document.isEncrypted)
    if (document.numberOfPages !in 1..MAX_PAGES) throw CodeLimit()
    CodePageBuffer(collector).use { target -> CodeStripper(target).writeText(document, target) }
}

private class CodeStripper(private val target: CodePageBuffer) : PDFTextStripper() {
    private val started = System.nanoTime()
    private var operations = 0
    private var pageGlyphs = 0
    private var glyphs = 0

    init {
        setShouldSeparateByBeads(false)
        sortByPosition = true
        lineSeparator = "\n"
        pageEnd = ""
    }

    override fun startPage(page: PDPage) {
        checkpoint()
        if (currentPageNo !in 1..MAX_PAGES) throw CodeLimit()
        pageGlyphs = 0
        super.startPage(page)
    }

    override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
        checkpoint()
        if (++operations > MAX_OPERATORS) throw CodeLimit()
        super.processOperator(operator, operands)
    }

    override fun processTextPosition(text: TextPosition) {
        checkpoint()
        if (++pageGlyphs > MAX_PAGE_CHARS || ++glyphs > CsvReview.MAX_TEXT) throw CodeLimit()
        super.processTextPosition(text)
    }

    override fun endPage(page: PDPage) {
        super.endPage(page)
        checkpoint()
        target.deliver(currentPageNo)
    }

    private fun checkpoint() {
        if (Thread.currentThread().isInterrupted) throw CancellationException()
        if (System.nanoTime() - started >= MAX_EXTRACTION_NANOS) throw CodeLimit()
    }
}

private class CodePageBuffer(private val collector: CodeCollector) : Writer() {
    private val buffer = CharArray(MAX_PAGE_CHARS)
    private var used = 0

    override fun write(input: CharArray, offset: Int, length: Int) {
        if (length > buffer.size - used) throw CodeLimit()
        input.copyInto(buffer, used, offset, offset + length)
        used += length
    }

    fun deliver(page: Int) {
        try {
            collector.accept(CharBuffer.wrap(buffer, 0, used), page)
        } finally {
            clear()
        }
    }

    override fun close() = clear()
    override fun flush() = Unit

    private fun clear() {
        buffer.fill('\u0000', 0, used)
        used = 0
    }
}
