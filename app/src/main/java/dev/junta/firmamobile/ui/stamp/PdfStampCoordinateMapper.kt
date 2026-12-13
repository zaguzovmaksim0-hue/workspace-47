package dev.junta.firmamobile.ui.stamp

import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Pure Kotlin coordinate mapper between Compose top-left screen/normalized coordinates
 * and PDF bottom-left user-space points (`llx, lly, urx, ury`) aligned with
 * [NativePadesVisiblePlacement] and [dev.junta.firmamobile.afirma.servlet.NativePadesGeometry].
 */
internal object PdfStampCoordinateMapper {
    private const val HALF = 2f
    private val ZERO_MARGIN_CONSTRAINTS = PdfStampConstraints(marginPt = 0f)

    /** Converts a Compose pixel rect inside [screenSize] into a clamped integer PDF bottom-left rect. */
    fun screenToPdf(
        screenRect: ScreenStampRect,
        screenSize: ScreenPageSize,
        geometry: PdfPageGeometry,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect? {
        val normalized = screenToNormalized(screenRect, screenSize)
        return normalizedToPdf(normalized, geometry, constraints)
    }

    /** Converts a PDF bottom-left rect into Compose pixels inside [screenSize]. */
    fun pdfToScreen(
        pdfRect: PdfStampRect,
        geometry: PdfPageGeometry,
        screenSize: ScreenPageSize,
    ): ScreenStampRect {
        val normalized = pdfToNormalized(pdfRect, geometry)
        return normalizedToScreen(normalized, screenSize)
    }

    /** Converts a top-left normalized rect into a clamped integer PDF bottom-left rect. */
    fun normalizedToPdf(
        normalized: NormalizedStampRect,
        geometry: PdfPageGeometry,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect? {
        val display = geometry.displaySizePt
        val origin = geometry.displayOriginPt
        val rawWidthPt = PdfStampPlacementValidator.finiteOrZero(normalized.width) * display.widthPt
        val rawHeightPt = PdfStampPlacementValidator.finiteOrZero(normalized.height) * display.heightPt
        val rawLlx = origin.xPt + PdfStampPlacementValidator.finiteOrZero(normalized.left) * display.widthPt
        val rawUry = origin.yPt + display.heightPt -
            (PdfStampPlacementValidator.finiteOrZero(normalized.top) * display.heightPt)
        val rawLly = rawUry - rawHeightPt
        return clampPdfRect(
            pdfRect = PdfStampRect(
                llx = rawLlx,
                lly = rawLly,
                urx = rawLlx + rawWidthPt,
                ury = rawUry,
            ),
            geometry = geometry,
            constraints = constraints,
        )
    }

    /** Converts a PDF bottom-left rect into a top-left normalized `[0f..1f]` rect. */
    fun pdfToNormalized(
        pdfRect: PdfStampRect,
        geometry: PdfPageGeometry,
    ): NormalizedStampRect {
        val display = geometry.displaySizePt
        val origin = geometry.displayOriginPt
        val left = ((pdfRect.llx - origin.xPt) / display.widthPt).coerceIn(0f, 1f)
        val top = ((origin.yPt + display.heightPt - pdfRect.ury) / display.heightPt).coerceIn(0f, 1f)
        val width = (pdfRect.widthPt / display.widthPt).coerceIn(0f, 1f - left)
        val height = (pdfRect.heightPt / display.heightPt).coerceIn(0f, 1f - top)
        return NormalizedStampRect(left = left, top = top, width = width, height = height)
    }

    /** Converts screen pixels into a normalized top-left rect (unclamped). */
    fun screenToNormalized(
        screenRect: ScreenStampRect,
        screenSize: ScreenPageSize,
    ): NormalizedStampRect = NormalizedStampRect(
        left = PdfStampPlacementValidator.finiteOrZero(screenRect.xPx) / screenSize.widthPx,
        top = PdfStampPlacementValidator.finiteOrZero(screenRect.yPx) / screenSize.heightPx,
        width = PdfStampPlacementValidator.finiteOrZero(screenRect.widthPx) / screenSize.widthPx,
        height = PdfStampPlacementValidator.finiteOrZero(screenRect.heightPx) / screenSize.heightPx,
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

    /** Clamps [pdfRect] to exact integer native PAdES bounds, dimensions, and aspect ratio 2..8. */
    fun clampPdfRect(
        pdfRect: PdfStampRect,
        geometry: PdfPageGeometry,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect? {
        val bounds = PdfStampPlacementValidator.computeNativeBounds(geometry, constraints)
        return bounds?.let { PdfStampPlacementValidator.clampNativePdfRect(pdfRect, it) }
    }

    /** Snaps origin and dimensions of [pdfRect] to multiples of [gridStepPt], then re-clamps inside margins. */
    fun snapToGrid(
        pdfRect: PdfStampRect,
        geometry: PdfPageGeometry,
        gridStepPt: Float = PdfStampConstraints.DEFAULT_GRID_STEP_PT,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
    ): PdfStampRect? {
        require(gridStepPt.isFinite() && gridStepPt > 0f) { "gridStepPt must be positive and finite" }
        val clamped = clampPdfRect(pdfRect, geometry, constraints)
        return clamped?.let { rect ->
            val snappedLlx = round(rect.llx / gridStepPt) * gridStepPt
            val snappedLly = round(rect.lly / gridStepPt) * gridStepPt
            val snappedWidth = round(rect.widthPt / gridStepPt) * gridStepPt
            val snappedHeight = round(rect.heightPt / gridStepPt) * gridStepPt
            clampPdfRect(
                pdfRect = PdfStampRect(
                    llx = snappedLlx,
                    lly = snappedLly,
                    urx = snappedLlx + snappedWidth,
                    ury = snappedLly + snappedHeight,
                ),
                geometry = geometry,
                constraints = constraints,
            )
        }
    }

    /** Computes a clamped integer PDF rect for the requested [preset], or `null` if no stamp fits. */
    fun presetPdfRect(
        preset: PdfStampPreset,
        geometry: PdfPageGeometry,
        constraints: PdfStampConstraints = PdfStampConstraints.Default,
        currentRect: PdfStampRect? = null,
    ): PdfStampRect? {
        val bounds = PdfStampPlacementValidator.computeNativeBounds(geometry, constraints) ?: return null
        val (width, height) = PdfStampPlacementValidator.clampNativeDimensions(
            rawWidthPt = constraints.defaultWidthPt,
            rawHeightPt = constraints.defaultHeightPt,
            bounds = bounds,
        )
        val centerX = (bounds.minX + bounds.maxX - width) / HALF
        val centerY = (bounds.minY + bounds.maxY - height) / HALF
        val raw = when (preset) {
            PdfStampPreset.BOTTOM_RIGHT -> PdfStampRect(
                llx = (bounds.maxX - width).toFloat(),
                lly = bounds.minY.toFloat(),
                urx = bounds.maxX.toFloat(),
                ury = (bounds.minY + height).toFloat(),
            )
            PdfStampPreset.BOTTOM_LEFT -> PdfStampRect(
                llx = bounds.minX.toFloat(),
                lly = bounds.minY.toFloat(),
                urx = (bounds.minX + width).toFloat(),
                ury = (bounds.minY + height).toFloat(),
            )
            PdfStampPreset.TOP_RIGHT -> PdfStampRect(
                llx = (bounds.maxX - width).toFloat(),
                lly = (bounds.maxY - height).toFloat(),
                urx = bounds.maxX.toFloat(),
                ury = bounds.maxY.toFloat(),
            )
            PdfStampPreset.CUSTOM -> currentRect ?: PdfStampRect(
                llx = centerX,
                lly = centerY,
                urx = centerX + width,
                ury = centerY + height,
            )
        }
        return PdfStampPlacementValidator.clampNativePdfRect(raw, bounds)
    }

    /**
     * Converts [pdfRect] into a validated [NativePlacementResult] whose coordinates match
     * the clamped integer preview rect without silent coercion.
     */
    fun toNativePadesVisiblePlacement(
        pdfRect: PdfStampRect?,
        geometry: PdfPageGeometry,
        page: Int,
        pageCount: Int = page,
    ): NativePlacementResult {
        val error = PdfStampPlacementValidator.validatePlacementTarget(
            page = page,
            pageCount = pageCount,
            geometry = geometry,
            constraints = ZERO_MARGIN_CONSTRAINTS,
        )
        val bounds = if (error == null) {
            PdfStampPlacementValidator.computeNativeBounds(geometry, ZERO_MARGIN_CONSTRAINTS)
        } else {
            null
        }
        val validated = if (bounds != null && pdfRect != null) {
            PdfStampPlacementValidator.clampNativePdfRect(pdfRect, bounds)
        } else {
            null
        }
        return when {
            error != null -> NativePlacementResult.Invalid(error)
            validated == null -> NativePlacementResult.Invalid(PlacementValidationError.PAGE_TOO_SMALL)
            else -> NativePlacementResult.Valid(
                NativePadesVisiblePlacement(
                    page = page,
                    lowerLeftX = validated.llx.roundToInt(),
                    lowerLeftY = validated.lly.roundToInt(),
                    upperRightX = validated.urx.roundToInt(),
                    upperRightY = validated.ury.roundToInt(),
                ),
            )
        }
    }
}
