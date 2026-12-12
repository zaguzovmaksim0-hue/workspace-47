package dev.junta.firmamobile.safeshare

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.rendering.PageDrawer
import com.tom_roush.pdfbox.rendering.PageDrawerParameters
import com.tom_roush.pdfbox.rendering.RenderDestination
import java.io.IOException

private const val PDF_QUARTER_TURN = 90
private const val PDF_HALF_TURN = 180
private const val MAX_OPERATORS = 120_000
private const val MAX_GRAPHICS_DEPTH = 64
private const val MAX_FORM_DEPTH = 12
private const val MAX_IMAGE_PIXELS = 3_000_000L
private const val MAX_IMAGE_SIDE = 6_000
private const val IMAGE_BUDGET = 8_000_000L
private const val MAX_COMPONENT_BITS = 8
private const val MAX_ANNOTATIONS = 256

internal fun renderSelectedPdf(bytes: ByteArray, plans: List<SafeSharePage>, writer: ProtectedPages) {
    PDDocument.load(bytes, "", null, null, safeShareMemory()).use { doc ->
        require(!doc.isEncrypted && doc.numberOfPages in 1..SafeSharePage.MAX_SOURCE_PAGES)
        require(plans.all { it.index < doc.numberOfPages })
        val renderer = BudgetRenderer(doc, writer.checkpoint)
        for (plan in plans) {
            writer.checkpoint()
            val page = doc.getPage(plan.index)
            val annotations = page.annotations
            require(annotations.size <= MAX_ANNOTATIONS)
            // Pending redaction annotations may not have been applied to the underlying content.
            require(annotations.none { it.subtype == "Redact" })
            val box = page.cropBox
            val swap = page.rotation % PDF_HALF_TURN == PDF_QUARTER_TURN
            val width = if (swap) box.height else box.width
            val height = if (swap) box.width else box.height
            writer.append(plan, width, height) { target ->
                val sx = target.width / width
                val sy = target.height / height
                renderer.renderPageToGraphics(
                    plan.index, Paint().apply { color = Color.WHITE }, Canvas(target), sx, sy, RenderDestination.VIEW,
                )
            }
        }
    }
}

/**
 * A small visible page does not imply small image resources. Check embedded and inline images
 * before drawing them, count repeated uses too, and stop rather than accepting a partial page.
 * The parser's scratch limit is separate from these rendering limits.
 */
private class BudgetRenderer(document: PDDocument, private val checkpoint: () -> Unit) : PDFRenderer(document) {
    private var imagePixels = IMAGE_BUDGET
    private var remainingOperators = MAX_OPERATORS

    override fun createPageDrawer(parameters: PageDrawerParameters): PageDrawer = object : PageDrawer(parameters) {
        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            checkpoint()
            require(--remainingOperators >= 0)
            require(graphicsStackSize <= MAX_GRAPHICS_DEPTH && level <= MAX_FORM_DEPTH)
            super.processOperator(operator, operands)
        }

        override fun drawImage(image: PDImage) {
            require(image.width in 1..MAX_IMAGE_SIDE && image.height in 1..MAX_IMAGE_SIDE)
            require(image.bitsPerComponent in 1..MAX_COMPONENT_BITS)
            val area = image.width.toLong() * image.height
            require(area <= MAX_IMAGE_PIXELS && area <= imagePixels)
            imagePixels -= area
            val dictionary = image.cosObject as? COSDictionary
            // Mask streams are independently decoded by PDFBox, outside this drawImage hook.
            require(dictionary?.getDictionaryObject(COSName.SMASK) !is COSDictionary)
            require(dictionary?.getDictionaryObject(COSName.MASK) !is COSDictionary)
            if (image.suffix == "jpg") image.checkJpegBounds()
            super.drawImage(image)
        }

        override fun operatorException(operator: Operator, operands: MutableList<COSBase>, exception: IOException) {
            throw exception
        }
    }
}

/** PDFBox decodes JPEG bytes using BitmapFactory, not the dimensions declared by the PDF. */
private fun PDImage.checkJpegBounds() {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    createInputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outMimeType == "image/jpeg" && bounds.outWidth == width && bounds.outHeight == height)
}
