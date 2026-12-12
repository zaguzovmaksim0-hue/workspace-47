package dev.junta.firmamobile.pagehygiene

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage

internal const val MAX_REVIEW_PAGES = 64
internal const val MAX_PREVIEW_SIDE = 512
internal const val MIN_PREVIEW_SIDE = 32

internal class ReviewLimit : RuntimeException()

internal fun limit(allowed: Boolean) {
    if (!allowed) throw ReviewLimit()
}

/** Document-wide cumulative budgets; do not accept one very busy page for every place in the queue. */
internal class PageBudget(private val active: () -> Unit) {
    private var operators = 0
    private var glyphs = 0
    private var decodedPixels = 0L

    fun scale(page: PDPage): Float {
        val box = page.cropBox
        limit(box.width in 1f..MAX_SIDE_POINTS && box.height in 1f..MAX_SIDE_POINTS)
        val scale = MAX_PREVIEW_SIDE / maxOf(box.width, box.height)
        limit(minOf(box.width, box.height) * scale >= MIN_PREVIEW_SIDE)
        return scale
    }

    fun operator(level: Int, stack: Int) {
        limit(++operators <= MAX_OPERATORS && level <= MAX_RECURSION && stack <= MAX_STACK)
        if (operators % CHECK_INTERVAL == 0) active()
    }

    fun glyph() {
        limit(++glyphs <= MAX_GLYPHS)
        if (glyphs % CHECK_INTERVAL == 0) active()
    }

    fun image(source: PDImage) {
        active()
        reserve(source.width, source.height)
        require(!source.isEmpty)
        // A separate alpha or stencil image is decoded by PDFBox without a second drawImage callback.
        val image = source.cosObject as? COSDictionary ?: return
        reserveMask(image, COSName.SMASK)
        reserveMask(image, COSName.MASK)
    }

    private fun reserveMask(image: COSDictionary, key: COSName) {
        val mask = image.getDictionaryObject(key) as? COSStream ?: return
        reserve(mask.getInt(COSName.WIDTH), mask.getInt(COSName.HEIGHT))
        require(mask.length > 0)
        limit(!mask.containsKey(COSName.SMASK) && !mask.containsKey(COSName.MASK))
    }

    private fun reserve(width: Int, height: Int) {
        val size = width.toLong() * height
        limit(width > 0 && height > 0 && size <= MAX_IMAGE_PIXELS)
        decodedPixels += size
        limit(decodedPixels <= MAX_TOTAL_PIXELS)
    }

    private companion object {
        const val MAX_SIDE_POINTS = 14_400f
        const val MAX_OPERATORS = 300_000
        const val MAX_GLYPHS = 200_000
        const val CHECK_INTERVAL = 256
        const val MAX_RECURSION = 12
        const val MAX_STACK = 128
        const val MAX_IMAGE_PIXELS = 16_000_000
        const val MAX_TOTAL_PIXELS = 96_000_000
    }
}
