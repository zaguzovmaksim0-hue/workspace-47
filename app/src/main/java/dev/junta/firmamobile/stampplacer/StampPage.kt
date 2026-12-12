package dev.junta.firmamobile.stampplacer

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import dev.junta.firmamobile.afirma.servlet.NativePadesRect
import kotlin.math.abs

internal const val MAX_STAMP_POINT = 14_400
private const val MAX_AREAS = 16_384
private const val MAX_PARENT_DEPTH = 48
private const val RECT_VALUES = 4
private const val TOP = 3
private const val QUARTER_TURN = 90

internal data class StampPage(
    val media: NativePadesRect,
    val crop: NativePadesRect,
    val occupied: List<NativePadesRect>,
)

/** Don't let missing or malformed PDF geometry silently fall back to letter size or zero rotation. */
internal fun measurePage(page: PDPage, content: PageOccupancy): StampPage? {
    val dictionary = page.cosObject
    validatePageTree(dictionary)
    val media = requiredBox(PDPageTree.getInheritableAttribute(dictionary, COSName.MEDIA_BOX))
    val rawCrop = PDPageTree.getInheritableAttribute(dictionary, COSName.CROP_BOX)
    val crop = if (rawCrop == null) media else requiredBox(rawCrop)
    val visible = NativePadesRect(
        maxOf(crop.left, media.left), maxOf(crop.bottom, media.bottom),
        minOf(crop.right, media.right), minOf(crop.top, media.top),
    )
    require(visible.valid() && media == NativePadesRect.from(page.mediaBox))
    require(visible == NativePadesRect.from(page.cropBox))
    val annotations = dictionary.getDictionaryObject(COSName.ANNOTS) ?: COSArray()
    require(annotations is COSArray)
    val sets = listOf(content.text, content.previousStamps, content.reserved)
    if (sets.sumOf { it.size.toLong() } + annotations.size() > MAX_AREAS) return null
    val occupied = buildList {
        addVisible(content.text, visible)
        addVisible(content.previousStamps, visible, allowInvisible = true)
        addVisible(content.reserved, visible)
        for (index in 0 until annotations.size()) {
            val box = readAnnotation(annotations.getObject(index)) ?: continue
            if (visible.intersects(box)) add(box)
        }
    }
    return StampPage(media, visible, occupied)
}

private fun MutableList<NativePadesRect>.addVisible(
    boxes: List<NativePadesRect>,
    crop: NativePadesRect,
    allowInvisible: Boolean = false,
) {
    for (box in boxes) {
        require(box.isBounded())
        if (allowInvisible && box.isPoint()) continue
        require(box.valid())
        if (crop.intersects(box)) add(box)
    }
}

private fun NativePadesRect.isPoint() = width == 0f && height == 0f

private fun validatePageTree(page: COSDictionary) {
    // PDFBox resolves inherited attributes recursively. Bound that traversal before invoking it.
    var current: COSDictionary? = page
    var depth = 0
    while (current != null) {
        require(++depth <= MAX_PARENT_DEPTH)
        current = current.getDictionaryObject(COSName.PARENT, COSName.P) as? COSDictionary
    }
    val rotation = PDPageTree.getInheritableAttribute(page, COSName.ROTATE)
    if (rotation != null) {
        require(rotation is COSInteger)
        val degrees = rotation.longValue()
        require(degrees in Int.MIN_VALUE..Int.MAX_VALUE && degrees % QUARTER_TURN == 0L)
    }
    val unit = page.getDictionaryObject(COSName.getPDFName("UserUnit"))
    require(unit == null || unit is COSNumber && unit.floatValue() == 1f)
}

private fun requiredBox(raw: COSBase?): NativePadesRect = readBox(raw).also {
    require(it.valid() && it.left >= 0 && it.bottom >= 0)
}

private fun readAnnotation(raw: COSBase?): NativePadesRect? {
    require(raw is COSDictionary)
    // Annotation /Rect may give any two diagonally opposite corners, as in PDRectangle(COSArray).
    val corners = readBox(raw.getDictionaryObject(COSName.RECT))
    val box = NativePadesRect(
        minOf(corners.left, corners.right), minOf(corners.bottom, corners.top),
        maxOf(corners.left, corners.right), maxOf(corners.bottom, corners.top),
    )
    // A signature may be invisible. A line or a broken rectangle isn't a zero-sized widget.
    if (box.isPoint() && raw.getDictionaryObject(COSName.SUBTYPE) == COSName.WIDGET) {
        return null
    }
    require(box.valid())
    return box
}

private fun readBox(raw: COSBase?): NativePadesRect {
    require(raw is COSArray && raw.size() == RECT_VALUES)
    val sides = FloatArray(RECT_VALUES) { index ->
        requireNotNull(raw.getObject(index) as? COSNumber).floatValue()
    }
    return NativePadesRect(sides[0], sides[1], sides[2], sides[TOP]).also { require(it.isBounded()) }
}

private fun NativePadesRect.isBounded(): Boolean =
    abs(left) <= MAX_STAMP_POINT && abs(bottom) <= MAX_STAMP_POINT &&
        abs(right) <= MAX_STAMP_POINT && abs(top) <= MAX_STAMP_POINT
