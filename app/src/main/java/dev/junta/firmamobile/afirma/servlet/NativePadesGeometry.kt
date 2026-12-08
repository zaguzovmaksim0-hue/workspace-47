package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle

/** The request uses the rotated MediaBox coordinate frame (AutoFirma/iText).
 * Never clip or move the requested rectangle. All comparisons use default user space. */
internal data class NativePadesRect(val left: Float, val bottom: Float, val right: Float, val top: Float) {
    val width get() = right - left
    val height get() = top - bottom
    fun valid() = listOf(left, bottom, right, top).all { it.isFinite() } &&
        width.isFinite() && height.isFinite() && width > 0 && height > 0
    fun inside(box: NativePadesRect) = left >= box.left && bottom >= box.bottom &&
        right <= box.right && top <= box.top
    fun intersects(other: NativePadesRect) = left < other.right && right > other.left &&
        bottom < other.top && top > other.bottom
    fun pdf() = PDRectangle(left, bottom, width, height)

    companion object {
        fun from(rect: PDRectangle) = NativePadesRect(rect.lowerLeftX, rect.lowerLeftY,
            rect.upperRightX, rect.upperRightY)
    }
}

internal data class NativePadesGeometry(val pageIndex: Int, val rotation: Int, val rect: NativePadesRect) {
    private val sideways get() = rotation == QUARTER || rotation == THREE_QUARTERS
    val displayWidth get() = if (sideways) rect.height else rect.width
    val displayHeight get() = if (sideways) rect.width else rect.height

    fun matrix(width: Float, height: Float): List<Float> = when (rotation) {
        QUARTER -> listOf(0f, 1f, -1f, 0f, height, 0f)
        HALF -> listOf(-1f, 0f, 0f, -1f, width, height)
        THREE_QUARTERS -> listOf(0f, -1f, 1f, 0f, 0f, width)
        else -> listOf(1f, 0f, 0f, 1f, 0f, 0f)
    }

    companion object {
        private const val RECT_COORDINATES = 4
        private const val TOP_INDEX = 3
        private const val QUARTER = 90
        private const val HALF = 180
        private const val THREE_QUARTERS = 270

        fun resolve(page: PDPage, index: Int, placement: NativePadesVisiblePlacement): NativePadesGeometry {
            validateRawGeometry(page)
            val media = NativePadesRect.from(page.mediaBox)
            val crop = NativePadesRect.from(page.cropBox)
            require(media.valid() && crop.valid() && media.left >= 0 && media.bottom >= 0 &&
                crop.left >= 0 && crop.bottom >= 0)
            val rotation = page.rotation
            require(rotation in setOf(0, QUARTER, HALF, THREE_QUARTERS))
            val sideways = rotation == QUARTER || rotation == THREE_QUARTERS
            val x = if (sideways) media.bottom else media.left
            val y = if (sideways) media.left else media.bottom
            val request = NativePadesRect(placement.lowerLeftX - x, placement.lowerLeftY - y,
                placement.upperRightX - x, placement.upperRightY - y)
            val relative = unrotate(request, media, rotation)
            val rect = NativePadesRect(relative.left + media.left, relative.bottom + media.bottom,
                relative.right + media.left, relative.top + media.bottom)
            require(rect.valid() && rect.inside(media) && rect.inside(crop))
            return NativePadesGeometry(index, rotation, rect)
        }

        private fun validateRawGeometry(page: PDPage) {
            // PDFBox may normalize malformed rotations, units or clipped CropBox origins.
            val unit = page.cosObject.getDictionaryObject(COSName.getPDFName("UserUnit"))
            require(unit == null || unit is COSNumber && unit.floatValue() == 1f)
            val rawRotation = PDPageTree.getInheritableAttribute(page.cosObject, COSName.ROTATE)
            require(rawRotation == null || rawRotation is COSInteger && rawRotation.longValue() % QUARTER == 0L)
            for (key in listOf(COSName.MEDIA_BOX, COSName.CROP_BOX)) {
                val raw = PDPageTree.getInheritableAttribute(page.cosObject, key) ?: continue
                require(raw is COSArray && raw.size() == RECT_COORDINATES)
                val values = (0 until raw.size()).map { requireNotNull(raw.getObject(it) as? COSNumber).floatValue() }
                require(values.all { it.isFinite() && it >= 0f })
                require(NativePadesRect(values[0], values[1], values[2], values[TOP_INDEX]).valid())
            }
        }

        private fun unrotate(r: NativePadesRect, box: NativePadesRect, rotation: Int): NativePadesRect =
            when (rotation) {
                QUARTER -> NativePadesRect(box.width - r.top, r.left, box.width - r.bottom, r.right)
                HALF -> NativePadesRect(box.width - r.right, box.height - r.top,
                    box.width - r.left, box.height - r.bottom)
                THREE_QUARTERS -> NativePadesRect(r.bottom, box.height - r.right, r.top, box.height - r.left)
                else -> r
            }
    }
}
