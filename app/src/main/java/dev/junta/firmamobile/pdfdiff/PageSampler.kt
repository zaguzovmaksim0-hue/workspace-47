package dev.junta.firmamobile.pdfdiff

import android.graphics.Bitmap
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.rendering.PageDrawer
import com.tom_roush.pdfbox.rendering.PageDrawerParameters
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.IOException
import java.io.StringWriter

private const val MAX_EDGE = 4_096f
private const val MAX_ASPECT = 8f
private const val MAX_PAGE_TEXT = 8_192
private const val MAX_OPERATORS = 200_000
private const val MAX_NESTING = 16
private const val MAX_IMAGE_PIXELS = 16_000_000L
private const val TOTAL_IMAGE_PIXELS = 64_000_000L
private const val MAX_COLOR_KEY_VALUES = 64

internal class ReadingBudget(private val poll: () -> Unit) {
    private var operators = 0
    private var remainingPixels = TOTAL_IMAGE_PIXELS

    fun operator(level: Int) {
        poll()
        withinLimit(++operators <= MAX_OPERATORS && level <= MAX_NESTING)
    }

    fun image(image: PDImage) {
        charge(image.width, image.height)
        val dictionary = image.cosObject as? COSDictionary ?: return
        for (key in listOf(COSName.SMASK, COSName.MASK)) {
            when (val mask = dictionary.getDictionaryObject(key)) {
                null, COSName.NONE -> Unit
                is COSStream -> chargeMask(image, mask)
                is COSArray -> {
                    supported(key == COSName.MASK)
                    withinLimit(mask.size() <= MAX_COLOR_KEY_VALUES)
                }
                else -> throw ComparisonFailure(PdfDiffResult.Unavailable.UNSUPPORTED)
            }
        }
    }

    private fun chargeMask(image: PDImage, mask: COSStream) {
        supported(!mask.containsKey(COSName.SMASK) && !mask.containsKey(COSName.MASK))
        val width = mask.getInt(COSName.WIDTH)
        val height = mask.getInt(COSName.HEIGHT)
        supported(width > 0 && height > 0)
        // PDFBox scales each axis to the larger dimension, even when subsampling the source.
        charge(maxOf(image.width, width), maxOf(image.height, height))
    }

    private fun charge(width: Int, height: Int) {
        supported(width > 0 && height > 0)
        val pixels = width.toLong() * height
        remainingPixels -= pixels
        withinLimit(pixels <= MAX_IMAGE_PIXELS && remainingPixels >= 0)
    }
}

/** Page numbers rather than separators keep blank and image-only pages in their original slots. */
internal class PageWords(count: Int, private val budget: ReadingBudget) : PDFTextStripper() {
    private val pages = MutableList(count) { "" }
    private var characters = 0

    fun extract(pdf: PDDocument): List<String> {
        sortByPosition = true
        setShouldSeparateByBeads(false)
        writeText(pdf, StringWriter())
        return pages
    }

    override fun startPage(page: PDPage) {
        characters = 0
        output = StringWriter()
    }

    override fun processTextPosition(text: TextPosition) {
        characters += maxOf(1, text.unicode?.length ?: 0)
        withinLimit(characters <= MAX_PAGE_TEXT)
        super.processTextPosition(text)
    }

    override fun endPage(page: PDPage) {
        val text = output.toString()
        withinLimit(text.length <= MAX_PAGE_TEXT)
        pages[currentPageNo - 1] = text
    }

    override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
        budget.operator(level)
        super.processOperator(operator, operands)
    }

    override fun operatorException(operator: Operator, operands: MutableList<COSBase>, cause: IOException) {
        throw cause
    }
}

internal class PageSampler(pdf: PDDocument, private val budget: ReadingBudget) : PDFRenderer(pdf) {
    init {
        isSubsamplingAllowed = true
    }

    override fun createPageDrawer(parameters: PageDrawerParameters): PageDrawer =
        BudgetDrawer(parameters, budget).also { it.annotationFilter = annotationsFilter }

    fun capture(number: Int, text: String): PageSample {
        val page = document.getPage(number)
        val box = page.cropBox
        val long = maxOf(box.width, box.height)
        val short = minOf(box.width, box.height)
        withinLimit(short >= 1f && long <= MAX_EDGE && long / short <= MAX_ASPECT)
        supported(box.lowerLeftX.isFinite() && box.lowerLeftY.isFinite() && page.userUnit == 1f)
        val geometry = PageGeometry(box.lowerLeftX, box.lowerLeftY, box.width, box.height, page.rotation)
        val bitmap = renderImage(number, GridCell.RASTER_EDGE / long)
        try {
            return PageSample(text, bitmap.sampleGrid(), geometry)
        } finally {
            bitmap.recycle()
        }
    }
}

private class BudgetDrawer(
    parameters: PageDrawerParameters,
    private val budget: ReadingBudget,
) : PageDrawer(parameters) {
    override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
        budget.operator(level)
        super.processOperator(operator, operands)
    }

    override fun drawImage(pdImage: PDImage) {
        budget.image(pdImage)
        super.drawImage(pdImage)
    }

    override fun operatorException(operator: Operator, operands: MutableList<COSBase>, cause: IOException) {
        throw cause
    }
}

private fun Bitmap.sampleGrid(): IntArray {
    val size = GridCell.RASTER_EDGE
    val raster = IntArray(width * height)
    getPixels(raster, 0, width, 0, 0, width, height)
    return IntArray(size * size) { index ->
        val x = (index % size) * width / size
        val y = (index / size) * height / size
        raster[y * width + x]
    }
}
