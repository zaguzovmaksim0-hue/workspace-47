package dev.junta.firmamobile.pagehygiene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.rendering.PageDrawer
import com.tom_roush.pdfbox.rendering.PageDrawerParameters
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

/** One bounded bitmap per page. The PDF renderer applies /Rotate to its canvas, not the glyph matrix. */
internal class ReviewRenderer(document: PDDocument, private val budget: PageBudget) : PDFRenderer(document) {
    private val direction = TextDirection()

    init {
        isSubsamplingAllowed = true
    }

    fun inspect(index: Int, comparison: PageComparison): PageCheck {
        val page = document.getPage(index)
        val scale = budget.scale(page)
        val box = page.cropBox
        val sideways = page.rotation % HALF_TURN != 0
        val width = ((if (sideways) box.height else box.width) * scale).roundToInt()
        val height = ((if (sideways) box.width else box.height) * scale).roundToInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            direction.clear()
            bitmap.eraseColor(Color.WHITE)
            renderPageToGraphics(index, Paint().apply { color = Color.WHITE }, Canvas(bitmap), scale)
            val pixels = IntArray(width * height)
            try {
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                return comparison.add(width, height, pixels, page.rotation, direction.correction(page.rotation))
            } finally {
                pixels.fill(0)
            }
        } finally {
            bitmap.recycle()
        }
    }

    override fun createPageDrawer(parameters: PageDrawerParameters): PageDrawer =
        ReviewDrawer(parameters, budget, direction)
}

private class ReviewDrawer(
    parameters: PageDrawerParameters,
    private val budget: PageBudget,
    private val direction: TextDirection,
) : PageDrawer(parameters) {
    private val crop = parameters.page.cropBox

    override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
        budget.operator(level, graphicsStackSize)
        super.processOperator(operator, operands)
    }

    override fun operatorException(operator: Operator, operands: MutableList<COSBase>, error: IOException) {
        // A partially rendered page must not get an empty-page or duplicate hint.
        throw error
    }

    override fun drawImage(source: PDImage) {
        budget.image(source)
        super.drawImage(source)
    }

    override fun showGlyph(matrix: Matrix, font: PDFont, code: Int, displacement: Vector) {
        budget.glyph()
        if (candidate(matrix, font) && font.toUnicode(code)?.any { it.isLetterOrDigit() } == true) {
            direction.observe(matrix)
        }
        super.showGlyph(matrix, font, code, displacement)
    }

    private fun candidate(matrix: Matrix, font: PDFont): Boolean =
        !font.isVertical && crop.contains(matrix.translateX, matrix.translateY) && visibleMode()

    private fun visibleMode(): Boolean {
        val mode = graphicsState.textState.renderingMode
        return mode.isFill && graphicsState.nonStrokeAlphaConstant > 0 ||
            mode.isStroke && graphicsState.alphaConstant > 0
    }
}

private const val HALF_TURN = 180
private const val FULL_TURN = 360
private const val QUARTER_TURN = 90
private const val CARDINALS = 4
private const val MIN_GLYPHS = 12
private const val MIN_DOMINANCE = 0.80
private const val SKEW_LIMIT = 0.10f

/** Keep counts, never text. Oblique, mirrored and mixed-direction content may be indeterminate. */
private class TextDirection {
    private val counts = IntArray(CARDINALS)
    private var seen = 0

    fun clear() {
        seen = 0
        counts.fill(0)
    }

    fun observe(matrix: Matrix) {
        seen++
        val x = matrix.scaleX
        val y = matrix.shearY
        if (x * matrix.scaleY <= y * matrix.shearX) return
        when {
            abs(y) <= abs(x) * SKEW_LIMIT -> counts[if (x > 0) 0 else 2]++
            abs(x) <= abs(y) * SKEW_LIMIT -> counts[if (y > 0) 1 else CARDINALS - 1]++
        }
    }

    fun correction(rotation: Int): Int? {
        val index = counts.indices.maxBy { counts[it] }
        if (counts[index] < MIN_GLYPHS || counts[index] < seen * MIN_DOMINANCE) return null
        return (index * QUARTER_TURN - rotation + FULL_TURN) % FULL_TURN
    }
}
