package dev.junta.firmamobile.ui.stamp

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val MAX_NATIVE_PAGES = 2_000
private const val MAX_NATIVE_POINT = 14_400
private const val NATIVE_MIN_WIDTH = 100
private const val NATIVE_MAX_WIDTH = 480
private const val NATIVE_MIN_HEIGHT = 24
private const val NATIVE_MAX_HEIGHT = 160
private const val NATIVE_MIN_ASPECT = 2
private const val NATIVE_MAX_ASPECT = 8
private const val HALF_INT = 2
private const val ROTATION_0 = 0
private const val ROTATION_90 = 90
private const val ROTATION_180 = 180
private const val ROTATION_270 = 270
private val VALID_ROTATIONS = setOf(ROTATION_0, ROTATION_90, ROTATION_180, ROTATION_270)

internal data class NativePageBounds(
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int,
    val minWidthPt: Int,
    val maxWidthPt: Int,
    val minHeightPt: Int,
    val maxHeightPt: Int,
)

/**
 * Validates page geometry and enforces exact integer native PAdES placement invariants
 * (bounds, size, aspect ratio 2..8, and max page <= 2000).
 */
internal object PdfStampPlacementValidator {

    fun validatePlacementTarget(
        page: Int,
        pageCount: Int,
        geometry: PdfPageGeometry,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PlacementValidationError? {
        val pageInvalid = page !in 1..MAX_NATIVE_PAGES || pageCount !in 1..MAX_NATIVE_PAGES || page > pageCount
        return when {
            pageInvalid -> PlacementValidationError.PAGE_OUT_OF_RANGE
            !hasValidGeometry(geometry) -> PlacementValidationError.INVALID_PAGE_GEOMETRY
            computeNativeBounds(geometry, constraints) == null -> PlacementValidationError.PAGE_TOO_SMALL
            else -> null
        }
    }

    fun computeNativeBounds(
        geometry: PdfPageGeometry,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): NativePageBounds? {
        if (!hasValidGeometry(geometry)) return null
        val origin = geometry.displayOriginPt
        val display = geometry.displaySizePt
        val minPageX = ceil(origin.xPt).toInt().coerceAtLeast(0)
        val minPageY = ceil(origin.yPt).toInt().coerceAtLeast(0)
        val maxPageX = minOf(MAX_NATIVE_POINT, floor(origin.xPt + display.widthPt).toInt())
        val maxPageY = minOf(MAX_NATIVE_POINT, floor(origin.yPt + display.heightPt).toInt())
        val spanX = maxPageX - minPageX
        val spanY = maxPageY - minPageY
        val minW = maxOf(NATIVE_MIN_WIDTH, ceil(constraints.minWidthPt).toInt())
        val minH = maxOf(NATIVE_MIN_HEIGHT, ceil(constraints.minHeightPt).toInt())
        val marginX = minOf(floor(constraints.marginPt).toInt(), (spanX - minW) / HALF_INT).coerceAtLeast(0)
        val marginY = minOf(floor(constraints.marginPt).toInt(), (spanY - minH) / HALF_INT).coerceAtLeast(0)
        val maxW = minOf(NATIVE_MAX_WIDTH, floor(constraints.maxWidthPt).toInt(), spanX - marginX * HALF_INT)
        val maxH = minOf(NATIVE_MAX_HEIGHT, floor(constraints.maxHeightPt).toInt(), spanY - marginY * HALF_INT)
        val feasibleMinH = maxOf(minH, (minW + NATIVE_MAX_ASPECT - 1) / NATIVE_MAX_ASPECT)
        val feasibleMaxH = minOf(maxH, maxW / NATIVE_MIN_ASPECT)
        val fits = spanX >= minW && spanY >= minH && feasibleMinH <= feasibleMaxH
        return if (fits) {
            NativePageBounds(
                minX = minPageX + marginX,
                minY = minPageY + marginY,
                maxX = maxPageX - marginX,
                maxY = maxPageY - marginY,
                minWidthPt = minW,
                maxWidthPt = maxW,
                minHeightPt = minH,
                maxHeightPt = maxH,
            )
        } else {
            null
        }
    }

    fun clampNativeDimensions(
        rawWidthPt: Float,
        rawHeightPt: Float,
        bounds: NativePageBounds,
    ): Pair<Int, Int> {
        val feasibleMinH = maxOf(bounds.minHeightPt, (bounds.minWidthPt + NATIVE_MAX_ASPECT - 1) / NATIVE_MAX_ASPECT)
        val feasibleMaxH = minOf(bounds.maxHeightPt, bounds.maxWidthPt / NATIVE_MIN_ASPECT)
        val height = finiteOrZero(rawHeightPt).roundToInt().coerceIn(feasibleMinH, feasibleMaxH)
        val aspectMinW = maxOf(bounds.minWidthPt, height * NATIVE_MIN_ASPECT)
        val aspectMaxW = minOf(bounds.maxWidthPt, height * NATIVE_MAX_ASPECT)
        val width = finiteOrZero(rawWidthPt).roundToInt().coerceIn(aspectMinW, aspectMaxW)
        return width to height
    }

    fun clampNativePdfRect(
        pdfRect: PdfStampRect,
        bounds: NativePageBounds,
    ): PdfStampRect {
        val (width, height) = clampNativeDimensions(pdfRect.widthPt, pdfRect.heightPt, bounds)
        val maxLlx = (bounds.maxX - width).coerceAtLeast(bounds.minX)
        val maxLly = (bounds.maxY - height).coerceAtLeast(bounds.minY)
        val llx = finiteOrZero(pdfRect.llx).roundToInt().coerceIn(bounds.minX, maxLlx)
        val lly = finiteOrZero(pdfRect.lly).roundToInt().coerceIn(bounds.minY, maxLly)
        return PdfStampRect(
            llx = llx.toFloat(),
            lly = lly.toFloat(),
            urx = (llx + width).toFloat(),
            ury = (lly + height).toFloat(),
        )
    }

    fun resizeNativePdfRect(
        pdfRect: PdfStampRect,
        corner: StampResizeCorner,
        deltaPt: StampResizeDelta,
        bounds: NativePageBounds,
    ): PdfStampRect {
        val clamped = clampNativePdfRect(pdfRect, bounds)
        val llx = clamped.llx.roundToInt()
        val lly = clamped.lly.roundToInt()
        val urx = clamped.urx.roundToInt()
        val ury = clamped.ury.roundToInt()
        val movesLeft = corner == StampResizeCorner.TOP_LEFT || corner == StampResizeCorner.BOTTOM_LEFT
        val movesBottom = corner == StampResizeCorner.BOTTOM_LEFT || corner == StampResizeCorner.BOTTOM_RIGHT
        val dx = finiteOrZero(deltaPt.deltaX)
        val dy = finiteOrZero(deltaPt.deltaY)
        val availW = minOf(bounds.maxWidthPt, if (movesLeft) urx - bounds.minX else bounds.maxX - llx)
        val availH = minOf(bounds.maxHeightPt, if (movesBottom) ury - bounds.minY else bounds.maxY - lly)
        val rawW = if (movesLeft) (urx - llx) - dx else (urx - llx) + dx
        val rawH = if (movesBottom) (ury - lly) - dy else (ury - lly) + dy
        val anchoredBounds = bounds.copy(maxWidthPt = availW, maxHeightPt = availH)
        val (width, height) = clampNativeDimensions(rawW, rawH, anchoredBounds)
        val newLlx = if (movesLeft) urx - width else llx
        val newLly = if (movesBottom) ury - height else lly
        return PdfStampRect(
            llx = newLlx.toFloat(),
            lly = newLly.toFloat(),
            urx = (newLlx + width).toFloat(),
            ury = (newLly + height).toFloat(),
        )
    }

    fun finiteOrZero(value: Float): Float = if (value.isFinite()) value else 0f

    private fun hasValidGeometry(geometry: PdfPageGeometry): Boolean {
        val origin = geometry.cropOriginPt
        val originFinite = origin.xPt.isFinite() && origin.yPt.isFinite()
        val originInBounds = origin.xPt in 0f..MAX_NATIVE_POINT.toFloat() &&
            origin.yPt in 0f..MAX_NATIVE_POINT.toFloat()
        return geometry.rotationDegrees in VALID_ROTATIONS && originFinite && originInBounds
    }
}

internal fun clampNormalizedStampRect(
    normalized: NormalizedStampRect,
    geometry: PdfPageGeometry,
    constraints: PdfStampConstraints = PdfStampConstraints.Default,
): NormalizedStampRect? = PdfStampCoordinateMapper.normalizedToPdf(normalized, geometry, constraints)?.let { pdf ->
    PdfStampCoordinateMapper.pdfToNormalized(pdf, geometry)
}

internal fun presetNormalizedStampRect(
    preset: PdfStampPreset,
    geometry: PdfPageGeometry,
    constraints: PdfStampConstraints = PdfStampConstraints.Default,
    currentNormalized: NormalizedStampRect? = null,
): NormalizedStampRect? {
    val currentPdf = currentNormalized?.let {
        PdfStampCoordinateMapper.normalizedToPdf(it, geometry, constraints)
    }
    return PdfStampCoordinateMapper.presetPdfRect(preset, geometry, constraints, currentPdf)?.let { pdf ->
        PdfStampCoordinateMapper.pdfToNormalized(pdf, geometry)
    }
}

internal fun resizeNormalizedStampByCorner(
    normalized: NormalizedStampRect,
    corner: StampResizeCorner,
    delta: StampResizeDelta,
    geometry: PdfPageGeometry,
    constraints: PdfStampConstraints = PdfStampConstraints.Default,
): NormalizedStampRect? {
    val bounds = PdfStampPlacementValidator.computeNativeBounds(geometry, constraints)
    val currentPdf = if (bounds != null) {
        PdfStampCoordinateMapper.normalizedToPdf(normalized, geometry, constraints)
    } else {
        null
    }
    return if (bounds != null && currentPdf != null) {
        val display = geometry.displaySizePt
        val deltaPt = StampResizeDelta(
            deltaX = PdfStampPlacementValidator.finiteOrZero(delta.deltaX) * display.widthPt,
            deltaY = -PdfStampPlacementValidator.finiteOrZero(delta.deltaY) * display.heightPt,
        )
        val resizedPdf = PdfStampPlacementValidator.resizeNativePdfRect(currentPdf, corner, deltaPt, bounds)
        PdfStampCoordinateMapper.pdfToNormalized(resizedPdf, geometry)
    } else {
        null
    }
}
