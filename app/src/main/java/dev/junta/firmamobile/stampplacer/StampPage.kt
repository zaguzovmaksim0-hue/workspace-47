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
    val previewOnly: Boolean,
)

/** Don't let missing or malformed PDF geometry silently fall back to letter size or zero rotation. */
internal fun measurePage(page: PDPage, content: PageOccupancy): StampPage? {
    val dictionary = page.cosObject
    validatePageTree(dictionary)
    // PDFBox dereferences COSNull as absent. A null CropBox inherits; Annots is page-local.
    val rawMedia = readBox(PDPageTree.getInheritableAttribute(dictionary, COSName.MEDIA_BOX))
    val rawCrop = PDPageTree.getInheritableAttribute(dictionary, COSName.CROP_BOX)?.let(::readBox) ?: rawMedia
    val media = rawMedia.pageBox()
    val crop = rawCrop.pageBox()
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
    return StampPage(media, visible, occupied, previewOnly = !rawMedia.signable() || !rawCrop.signable())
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

// The signer rejects negative and backwards raw page boxes, even when PDFBox can display them.
private fun NativePadesRect.signable() = left >= 0f && bottom >= 0f && valid()

private fun NativePadesRect.pageBox() = normalized().also {
    require(it.valid() && it.width <= MAX_STAMP_POINT && it.height <= MAX_STAMP_POINT)
}

// A PDF rectangle may give any two diagonally opposite corners. Keep absolute PDF coordinates.
private fun NativePadesRect.normalized() = NativePadesRect(
    minOf(left, right), minOf(bottom, top), maxOf(left, right), maxOf(bottom, top),
)

private fun readAnnotation(raw: COSBase?): NativePadesRect? {
    require(raw is COSDictionary)
    // Only ignore zero area after validating every coordinate, irrespective of annotation subtype.
    val box = readBox(raw.getDictionaryObject(COSName.RECT)).normalized()
    return box.takeUnless { it.width == 0f || it.height == 0f }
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
