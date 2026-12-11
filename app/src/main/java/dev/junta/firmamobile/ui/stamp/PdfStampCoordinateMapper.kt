package dev.junta.firmamobile.ui.stamp

import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import kotlin.math.round
import kotlin.math.roundToInt

/** Preset positions for placing a visible PAdES signature stamp on a PDF page. */
internal enum class PdfStampPreset {
    BOTTOM_RIGHT,
    BOTTOM_LEFT,
    TOP_RIGHT,
    CUSTOM,
}

/** Resize handle corners on the interactive signature stamp overlay. */
internal enum class StampResizeCorner {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
}

/** PDF page dimensions in user-space points (72 pt = 1 inch). */
internal data class PdfPageSize(
    val widthPt: Float,
    val heightPt: Float,
) {
    init {
        require(widthPt.isFinite() && widthPt > 0f) { "widthPt must be positive and finite" }
        require(heightPt.isFinite() && heightPt > 0f) { "heightPt must be positive and finite" }
    }

    val aspectRatio: Float get() = widthPt / heightPt

    companion object {
        const val A4_WIDTH_PT = 595f
        const val A4_HEIGHT_PT = 842f
        val A4 = PdfPageSize(widthPt = A4_WIDTH_PT, heightPt = A4_HEIGHT_PT)
    }
}

/** Rendered PDF page box dimensions in Compose screen pixels. */
internal data class ScreenPageSize(
    val widthPx: Float,
    val heightPx: Float,
) {
    init {
        require(widthPx.isFinite() && widthPx > 0f) { "widthPx must be positive and finite" }
        require(heightPx.isFinite() && heightPx > 0f) { "heightPx must be positive and finite" }
    }
}

/** Screen-space rectangle with top-left origin in Compose pixels. */
internal data class ScreenStampRect(
    val xPx: Float,
    val yPx: Float,
    val widthPx: Float,
    val heightPx: Float,
)

/** Normalized `[0f..1f]` rectangle with top-left origin relative to the rendered PDF page. */
internal data class NormalizedStampRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/** PDF user-space rectangle with bottom-left origin in points (`llx < urx`, `lly < ury`). */
internal data class PdfStampRect(
    val llx: Float,
    val lly: Float,
    val urx: Float,
    val ury: Float,
) {
    val widthPt: Float get() = urx - llx
    val heightPt: Float get() = ury - lly
}

/**
 * Placement constraints in PDF user-space points aligned with [NativePadesVisiblePlacement].
 */
internal data class PdfStampConstraints(
    val marginPt: Float = DEFAULT_MARGIN_PT,
    val minWidthPt: Float = DEFAULT_MIN_WIDTH_PT,
    val minHeightPt: Float = DEFAULT_MIN_HEIGHT_PT,
    val maxWidthPt: Float = DEFAULT_MAX_WIDTH_PT,
    val maxHeightPt: Float = DEFAULT_MAX_HEIGHT_PT,
    val defaultWidthPt: Float = DEFAULT_STAMP_WIDTH_PT,
    val defaultHeightPt: Float = DEFAULT_STAMP_HEIGHT_PT,
) {
    init {
        require(marginPt.isFinite() && marginPt >= 0f) { "marginPt must be non-negative" }
        require(minWidthPt.isFinite() && minWidthPt > 0f) { "minWidthPt must be positive" }
        require(minHeightPt.isFinite() && minHeightPt > 0f) { "minHeightPt must be positive" }
        require(maxWidthPt.isFinite() && maxWidthPt >= minWidthPt) { "maxWidthPt must be >= minWidthPt" }
        require(maxHeightPt.isFinite() && maxHeightPt >= minHeightPt) { "maxHeightPt must be >= minHeightPt" }
        require(defaultWidthPt.isFinite() && defaultWidthPt in minWidthPt..maxWidthPt) {
            "defaultWidthPt must be within [minWidthPt, maxWidthPt]"
        }
        require(defaultHeightPt.isFinite() && defaultHeightPt in minHeightPt..maxHeightPt) {
            "defaultHeightPt must be within [minHeightPt, maxHeightPt]"
        }
    }

    companion object {
        const val DEFAULT_MARGIN_PT = 18f
        const val DEFAULT_MIN_WIDTH_PT = 100f
        const val DEFAULT_MIN_HEIGHT_PT = 24f
        const val DEFAULT_MAX_WIDTH_PT = 480f
        const val DEFAULT_MAX_HEIGHT_PT = 160f
        const val DEFAULT_STAMP_WIDTH_PT = 180f
        const val DEFAULT_STAMP_HEIGHT_PT = 54f
        const val DEFAULT_GRID_STEP_PT = 6f
        val Default = PdfStampConstraints()
    }
}

/**
 * Pure Kotlin coordinate mapper between Compose top-left screen/normalized coordinates
 * and PDF bottom-left user-space points (`llx, lly, urx, ury`).
 */
internal object PdfStampCoordinateMapper {
    private const val HALF = 2f
    private const val MAX_NATIVE_POINT = 14_400
    private const val NATIVE_MIN_WIDTH = 100
    private const val NATIVE_MAX_WIDTH = 480
    private const val NATIVE_MIN_HEIGHT = 24
    private const val NATIVE_MAX_HEIGHT = 160
    private const val NATIVE_MIN_ASPECT = 2
    private const val NATIVE_MAX_ASPECT = 8

    /** Converts a Compose pixel rect inside [screenSize] into a clamped PDF bottom-left rect. */
    fun screenToPdf(
        screenRect: ScreenStampRect,
        screenSize: ScreenPageSize,
        pageSize: PdfPageSize,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect {
        val normalized = screenToNormalized(screenRect, screenSize)
        return normalizedToPdf(normalized, pageSize, constraints)
    }

    /** Converts a PDF bottom-left rect into Compose pixels inside [screenSize]. */
    fun pdfToScreen(
        pdfRect: PdfStampRect,
        pageSize: PdfPageSize,
        screenSize: ScreenPageSize,
    ): ScreenStampRect {
        val normalized = pdfToNormalized(pdfRect, pageSize)
        return normalizedToScreen(normalized, screenSize)
    }

    /** Converts a top-left normalized rect into a clamped PDF bottom-left rect. */
    fun normalizedToPdf(
        normalized: NormalizedStampRect,
        pageSize: PdfPageSize,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect {
        val rawWidthPt = finiteOrZero(normalized.width) * pageSize.widthPt
        val rawHeightPt = finiteOrZero(normalized.height) * pageSize.heightPt
        val rawLlx = finiteOrZero(normalized.left) * pageSize.widthPt
        val rawUry = pageSize.heightPt - (finiteOrZero(normalized.top) * pageSize.heightPt)
        val rawLly = rawUry - rawHeightPt
        return clampPdfRect(
            pdfRect = PdfStampRect(
                llx = rawLlx,
                lly = rawLly,
                urx = rawLlx + rawWidthPt,
                ury = rawUry,
            ),
            pageSize = pageSize,
            constraints = constraints,
        )
    }

    /** Converts a PDF bottom-left rect into a top-left normalized `[0f..1f]` rect. */
    fun pdfToNormalized(
        pdfRect: PdfStampRect,
        pageSize: PdfPageSize,
    ): NormalizedStampRect {
        val left = (pdfRect.llx / pageSize.widthPt).coerceIn(0f, 1f)
        val top = ((pageSize.heightPt - pdfRect.ury) / pageSize.heightPt).coerceIn(0f, 1f)
        val width = (pdfRect.widthPt / pageSize.widthPt).coerceIn(0f, 1f - left)
        val height = (pdfRect.heightPt / pageSize.heightPt).coerceIn(0f, 1f - top)
        return NormalizedStampRect(left = left, top = top, width = width, height = height)
    }

    /** Converts screen pixels into a normalized top-left rect (unclamped). */
    fun screenToNormalized(
        screenRect: ScreenStampRect,
        screenSize: ScreenPageSize,
    ): NormalizedStampRect = NormalizedStampRect(
        left = finiteOrZero(screenRect.xPx) / screenSize.widthPx,
        top = finiteOrZero(screenRect.yPx) / screenSize.heightPx,
        width = finiteOrZero(screenRect.widthPx) / screenSize.widthPx,
        height = finiteOrZero(screenRect.heightPx) / screenSize.heightPx,
    )

    /** Converts a normalized top-left rect into screen pixels inside [screenSize]. */
    fun normalizedToScreen(
        normalized: NormalizedStampRect,
        screenSize: ScreenPageSize,
    ): ScreenStampRect = ScreenStampRect(
        xPx = normalized.left * screenSize.widthPx,
        yPx = normalized.top * screenSize.heightPx,
        widthPx = normalized.width * screenSize.widthPx,
        heightPx = normalized.height * screenSize.heightPx,
    )

    /**
     * Clamps [pdfRect] to enforce minimum/maximum stamp dimensions and strict page margins.
     * Never returns inverted bounds even on pages smaller than default margins or minimums.
     */
    fun clampPdfRect(
        pdfRect: PdfStampRect,
        pageSize: PdfPageSize,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect {
        val bounds = effectiveBounds(pageSize, constraints)
        val width = finiteOrZero(pdfRect.widthPt).coerceIn(bounds.minWidthPt, bounds.maxWidthPt)
        val height = finiteOrZero(pdfRect.heightPt).coerceIn(bounds.minHeightPt, bounds.maxHeightPt)
        val maxLlx = (bounds.maxX - width).coerceAtLeast(bounds.minX)
        val maxLly = (bounds.maxY - height).coerceAtLeast(bounds.minY)
        val llx = finiteOrZero(pdfRect.llx).coerceIn(bounds.minX, maxLlx)
        val lly = finiteOrZero(pdfRect.lly).coerceIn(bounds.minY, maxLly)
        return PdfStampRect(llx = llx, lly = lly, urx = llx + width, ury = lly + height)
    }

    /** Clamps a normalized rect using the page's PDF point constraints. */
    fun clampNormalizedRect(
        normalized: NormalizedStampRect,
        pageSize: PdfPageSize,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): NormalizedStampRect = pdfToNormalized(
        pdfRect = normalizedToPdf(normalized, pageSize, constraints),
        pageSize = pageSize,
    )

    /** Snaps origin and dimensions of [pdfRect] to multiples of [gridStepPt], then re-clamps inside margins. */
    fun snapToGrid(
        pdfRect: PdfStampRect,
        pageSize: PdfPageSize,
        gridStepPt: Float = PdfStampConstraints.DEFAULT_GRID_STEP_PT,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect {
        require(gridStepPt.isFinite() && gridStepPt > 0f) { "gridStepPt must be positive and finite" }
        val clamped = clampPdfRect(pdfRect, pageSize, constraints)
        val snappedLlx = round(clamped.llx / gridStepPt) * gridStepPt
        val snappedLly = round(clamped.lly / gridStepPt) * gridStepPt
        val snappedWidth = round(clamped.widthPt / gridStepPt) * gridStepPt
        val snappedHeight = round(clamped.heightPt / gridStepPt) * gridStepPt
        return clampPdfRect(
            pdfRect = PdfStampRect(
                llx = snappedLlx,
                lly = snappedLly,
                urx = snappedLlx + snappedWidth,
                ury = snappedLly + snappedHeight,
            ),
            pageSize = pageSize,
            constraints = constraints,
        )
    }

    /** Computes a clamped PDF rect for the requested [preset]. */
    fun presetPdfRect(
        preset: PdfStampPreset,
        pageSize: PdfPageSize,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
        currentRect: PdfStampRect? = null,
    ): PdfStampRect {
        val bounds = effectiveBounds(pageSize, constraints)
        val width = constraints.defaultWidthPt.coerceIn(bounds.minWidthPt, bounds.maxWidthPt)
        val height = constraints.defaultHeightPt.coerceIn(bounds.minHeightPt, bounds.maxHeightPt)
        val raw = when (preset) {
            PdfStampPreset.BOTTOM_RIGHT -> PdfStampRect(
                llx = bounds.maxX - width,
                lly = bounds.minY,
                urx = bounds.maxX,
                ury = bounds.minY + height,
            )
            PdfStampPreset.BOTTOM_LEFT -> PdfStampRect(
                llx = bounds.minX,
                lly = bounds.minY,
                urx = bounds.minX + width,
                ury = bounds.minY + height,
            )
            PdfStampPreset.TOP_RIGHT -> PdfStampRect(
                llx = bounds.maxX - width,
                lly = bounds.maxY - height,
                urx = bounds.maxX,
                ury = bounds.maxY,
            )
            PdfStampPreset.CUSTOM -> currentRect ?: PdfStampRect(
                llx = (pageSize.widthPt - width) / HALF,
                lly = (pageSize.heightPt - height) / HALF,
                urx = (pageSize.widthPt + width) / HALF,
                ury = (pageSize.heightPt + height) / HALF,
            )
        }
        return clampPdfRect(raw, pageSize, constraints)
    }

    /** Computes a clamped normalized rect for the requested [preset]. */
    fun presetNormalizedRect(
        preset: PdfStampPreset,
        pageSize: PdfPageSize,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
        currentNormalized: NormalizedStampRect? = null,
    ): NormalizedStampRect {
        val currentPdf = currentNormalized?.let { normalizedToPdf(it, pageSize, constraints) }
        return pdfToNormalized(
            pdfRect = presetPdfRect(preset, pageSize, constraints, currentPdf),
            pageSize = pageSize,
        )
    }

    /**
     * Resizes [normalized] by dragging [corner] by `(deltaX, deltaY)` in normalized page coordinates,
     * keeping the opposite corner anchored while enforcing minimum/maximum dimensions and margins.
     */
    fun resizeNormalizedByCorner(
        normalized: NormalizedStampRect,
        corner: StampResizeCorner,
        deltaX: Float,
        deltaY: Float,
        pageSize: PdfPageSize,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): NormalizedStampRect {
        val clamped = clampNormalizedRect(normalized, pageSize, constraints)
        val bounds = effectiveBounds(pageSize, constraints)
        val horizontal = resizeAxis(
            start = clamped.left,
            end = clamped.right,
            delta = finiteOrZero(deltaX),
            movesStart = corner == StampResizeCorner.TOP_LEFT || corner == StampResizeCorner.BOTTOM_LEFT,
            limits = AxisLimits(
                minPos = bounds.minX / pageSize.widthPt,
                maxPos = bounds.maxX / pageSize.widthPt,
                minSize = bounds.minWidthPt / pageSize.widthPt,
                maxSize = bounds.maxWidthPt / pageSize.widthPt,
            ),
        )
        val vertical = resizeAxis(
            start = clamped.top,
            end = clamped.bottom,
            delta = finiteOrZero(deltaY),
            movesStart = corner == StampResizeCorner.TOP_LEFT || corner == StampResizeCorner.TOP_RIGHT,
            limits = AxisLimits(
                minPos = bounds.minY / pageSize.heightPt,
                maxPos = 1f - (bounds.minY / pageSize.heightPt),
                minSize = bounds.minHeightPt / pageSize.heightPt,
                maxSize = bounds.maxHeightPt / pageSize.heightPt,
            ),
        )
        return NormalizedStampRect(
            left = horizontal.first,
            top = vertical.first,
            width = horizontal.second - horizontal.first,
            height = vertical.second - vertical.first,
        )
    }

    /**
     * Converts [pdfRect] into an integer [NativePadesVisiblePlacement] guaranteed to satisfy
     * AutoFirma/PAdES coordinate, size, and aspect-ratio invariants (`width in 100..480`,
     * `height in 24..160`, `2 <= width / height <= 8`).
     */
    fun toNativePadesVisiblePlacement(
        pdfRect: PdfStampRect,
        pageSize: PdfPageSize,
        page: Int,
    ): NativePadesVisiblePlacement {
        val maxPageX = pageSize.widthPt.toInt().coerceIn(NATIVE_MIN_WIDTH, MAX_NATIVE_POINT)
        val maxPageY = pageSize.heightPt.toInt().coerceIn(NATIVE_MIN_HEIGHT, MAX_NATIVE_POINT)
        val height = pdfRect.heightPt.roundToInt().coerceIn(NATIVE_MIN_HEIGHT, minOf(NATIVE_MAX_HEIGHT, maxPageY))
        val minAspectWidth = maxOf(NATIVE_MIN_WIDTH, height * NATIVE_MIN_ASPECT)
        val maxAspectWidth = minOf(NATIVE_MAX_WIDTH, height * NATIVE_MAX_ASPECT, maxPageX)
        val width = if (minAspectWidth <= maxAspectWidth) {
            pdfRect.widthPt.roundToInt().coerceIn(minAspectWidth, maxAspectWidth)
        } else {
            maxPageX
        }
        val adjustedHeight = height.coerceIn(
            maxOf(NATIVE_MIN_HEIGHT, (width + NATIVE_MAX_ASPECT - 1) / NATIVE_MAX_ASPECT),
            minOf(NATIVE_MAX_HEIGHT, width / NATIVE_MIN_ASPECT, maxPageY),
        )
        val llx = pdfRect.llx.roundToInt().coerceIn(0, (maxPageX - width).coerceAtLeast(0))
        val lly = pdfRect.lly.roundToInt().coerceIn(0, (maxPageY - adjustedHeight).coerceAtLeast(0))
        return NativePadesVisiblePlacement(
            page = page,
            lowerLeftX = llx,
            lowerLeftY = lly,
            upperRightX = llx + width,
            upperRightY = lly + adjustedHeight,
        )
    }

    private fun resizeAxis(
        start: Float,
        end: Float,
        delta: Float,
        movesStart: Boolean,
        limits: AxisLimits,
    ): Pair<Float, Float> = if (movesStart) {
        val minStart = maxOf(limits.minPos, end - limits.maxSize)
        val maxStart = (end - limits.minSize).coerceAtLeast(minStart)
        (start + delta).coerceIn(minStart, maxStart) to end
    } else {
        val maxEnd = minOf(limits.maxPos, start + limits.maxSize)
        val minEnd = (start + limits.minSize).coerceAtMost(maxEnd)
        start to (end + delta).coerceIn(minEnd, maxEnd)
    }

    private fun effectiveBounds(pageSize: PdfPageSize, constraints: PdfStampConstraints): EffectivePageBounds {
        val minWidth = constraints.minWidthPt.coerceAtMost(pageSize.widthPt)
        val minHeight = constraints.minHeightPt.coerceAtMost(pageSize.heightPt)
        val marginX = constraints.marginPt
            .coerceAtMost(((pageSize.widthPt - minWidth) / HALF).coerceAtLeast(0f))
        val marginY = constraints.marginPt
            .coerceAtMost(((pageSize.heightPt - minHeight) / HALF).coerceAtLeast(0f))
        val usableWidth = (pageSize.widthPt - marginX * HALF).coerceAtLeast(minWidth)
        val usableHeight = (pageSize.heightPt - marginY * HALF).coerceAtLeast(minHeight)
        val maxWidth = constraints.maxWidthPt.coerceAtMost(usableWidth).coerceAtLeast(minWidth)
        val maxHeight = constraints.maxHeightPt.coerceAtMost(usableHeight).coerceAtLeast(minHeight)
        return EffectivePageBounds(
            minX = marginX,
            minY = marginY,
            maxX = pageSize.widthPt - marginX,
            maxY = pageSize.heightPt - marginY,
            minWidthPt = minWidth,
            minHeightPt = minHeight,
            maxWidthPt = maxWidth,
            maxHeightPt = maxHeight,
        )
    }

    private fun finiteOrZero(value: Float): Float = if (value.isFinite()) value else 0f

    private data class AxisLimits(
        val minPos: Float,
        val maxPos: Float,
        val minSize: Float,
        val maxSize: Float,
    )

    private data class EffectivePageBounds(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val minWidthPt: Float,
        val minHeightPt: Float,
        val maxWidthPt: Float,
        val maxHeightPt: Float,
    )
}
