package dev.junta.firmamobile.ui.stamp

import androidx.compose.runtime.Immutable

/** Signer metadata rendered inside the live visible signature stamp preview. */
@Immutable
internal data class PdfStampPreviewInfo(
    val signerCommonName: String,
    val signerIdentifier: String,
    val formattedDate: String,
)

/**
 * Immutable Compose state holder for interactive PDF visible signature placement.
 *
 * [pageIndex] is 0-based for UI previews; [toNativePadesVisiblePlacement] converts it to 1-based
 * PAdES page numbering and returns [NativePlacementResult.Invalid] if the page violates native
 * bounds or page-count limits.
 */
@Immutable
internal data class PdfStampPlacementState(
    val documentDigest: String = "",
    val pageIndex: Int,
    val pageCount: Int,
    val pageGeometry: PdfPageGeometry,
    val normalizedBox: NormalizedStampRect,
    val preset: PdfStampPreset,
    val previewInfo: PdfStampPreviewInfo,
    val constraints: PdfStampConstraints = PdfStampConstraints.Default,
    val validationError: PlacementValidationError? = null,
) {
    init {
        require(pageCount >= 1) { "pageCount must be >= 1" }
        require(pageIndex in 0 until pageCount) { "pageIndex must be within 0 until pageCount" }
    }

    val pageSizePt: PdfPageSize get() = pageGeometry.pageSizePt
    val cropOriginPt: PdfPoint get() = pageGeometry.cropOriginPt
    val rotationDegrees: Int get() = pageGeometry.rotationDegrees
    val oneBasedPageNumber: Int get() = pageIndex + 1
    val canGoPrevPage: Boolean get() = pageIndex > 0
    val canGoNextPage: Boolean get() = pageIndex < pageCount - 1

    /** Returns the current box mapped to exact integer PDF bottom-left points, or `null` if invalid. */
    fun toPdfRect(): PdfStampRect? = if (validationError != null) {
        null
    } else {
        PdfStampCoordinateMapper.normalizedToPdf(
            normalized = normalizedBox,
            geometry = pageGeometry,
            constraints = constraints,
        )
    }

    /** Returns the current placement as a validated [NativePlacementResult]. */
    fun toNativePadesVisiblePlacement(): NativePlacementResult =
        PdfStampCoordinateMapper.toNativePadesVisiblePlacement(
            pdfRect = toPdfRect(),
            geometry = pageGeometry,
            page = oneBasedPageNumber,
            pageCount = pageCount,
        )

    /** Applies a placement preset and updates the normalized stamp box accordingly. */
    fun selectPreset(target: PdfStampPreset): PdfStampPlacementState {
        val nextNormalized = if (validationError != null) {
            null
        } else {
            presetNormalizedStampRect(
                preset = target,
                geometry = pageGeometry,
                constraints = constraints,
                currentNormalized = normalizedBox,
            )
        }
        return if (nextNormalized != null) {
            copy(normalizedBox = nextNormalized, preset = target)
        } else {
            copy(preset = target)
        }
    }

    /** Moves the stamp box by normalized deltas `(deltaX, deltaY)` with strict margin clamping. */
    fun moveByNormalized(deltaX: Float, deltaY: Float): PdfStampPlacementState {
        val clampedPdf = if (validationError == null) {
            val moved = NormalizedStampRect(
                left = normalizedBox.left + deltaX,
                top = normalizedBox.top + deltaY,
                width = normalizedBox.width,
                height = normalizedBox.height,
            )
            PdfStampCoordinateMapper.normalizedToPdf(moved, pageGeometry, constraints)
        } else {
            null
        }
        return if (clampedPdf != null) {
            copy(
                normalizedBox = PdfStampCoordinateMapper.pdfToNormalized(clampedPdf, pageGeometry),
                preset = PdfStampPreset.CUSTOM,
            )
        } else {
            this
        }
    }

    /** Resizes the stamp box by dragging a specific corner handle while anchoring the opposite corner. */
    fun resizeByCorner(
        corner: StampResizeCorner,
        deltaX: Float,
        deltaY: Float,
    ): PdfStampPlacementState {
        val resized = if (validationError == null) {
            resizeNormalizedStampByCorner(
                normalized = normalizedBox,
                corner = corner,
                delta = StampResizeDelta(deltaX = deltaX, deltaY = deltaY),
                geometry = pageGeometry,
                constraints = constraints,
            )
        } else {
            null
        }
        return if (resized != null) {
            copy(normalizedBox = resized, preset = PdfStampPreset.CUSTOM)
        } else {
            this
        }
    }

    /** Snaps the current box to [gridStepPt] while enforcing page margins and native dimensions. */
    fun snapToGrid(gridStepPt: Float = PdfStampConstraints.DEFAULT_GRID_STEP_PT): PdfStampPlacementState {
        val snappedPdf = toPdfRect()?.let { currentPdf ->
            PdfStampCoordinateMapper.snapToGrid(
                pdfRect = currentPdf,
                geometry = pageGeometry,
                gridStepPt = gridStepPt,
                constraints = constraints,
            )
        }
        return if (snappedPdf != null) {
            copy(
                normalizedBox = PdfStampCoordinateMapper.pdfToNormalized(snappedPdf, pageGeometry),
                preset = PdfStampPreset.CUSTOM,
            )
        } else {
            this
        }
    }

    /** Switches the active page and re-validates / re-clamps for [newPageGeometry]. */
    fun withPage(
        newPageIndex: Int,
        newPageGeometry: PdfPageGeometry = pageGeometry,
    ): PdfStampPlacementState {
        val safeIndex = newPageIndex.coerceIn(0, pageCount - 1)
        val nextError = PdfStampPlacementValidator.validatePlacementTarget(
            page = safeIndex + 1,
            pageCount = pageCount,
            geometry = newPageGeometry,
            constraints = constraints,
        )
        val updatedNormalized = if (nextError != null) {
            NormalizedStampRect.Empty
        } else if (preset == PdfStampPreset.CUSTOM) {
            clampNormalizedStampRect(normalizedBox, newPageGeometry, constraints) ?: NormalizedStampRect.Empty
        } else {
            presetNormalizedStampRect(preset, newPageGeometry, constraints) ?: NormalizedStampRect.Empty
        }
        return copy(
            pageIndex = safeIndex,
            pageGeometry = newPageGeometry,
            normalizedBox = updatedNormalized,
            validationError = nextError,
        )
    }

    /** Atomically synchronizes document digest, page index, and page geometry from [snapshot]. */
    fun withSnapshot(snapshot: PdfPagePreviewSnapshot): PdfStampPlacementState =
        withPage(newPageIndex = snapshot.pageIndex, newPageGeometry = snapshot.pageGeometry)
            .copy(documentDigest = snapshot.documentDigest)

    companion object {
        fun initial(
            previewInfo: PdfStampPreviewInfo,
            pageCount: Int = 1,
            initialPageIndex: Int = (pageCount - 1).coerceAtLeast(0),
            pageGeometry: PdfPageGeometry = PdfPageGeometry(PdfPageSize.A4),
            initialPreset: PdfStampPreset = PdfStampPreset.BOTTOM_RIGHT,
        ): PdfStampPlacementState {
            val safeCount = pageCount.coerceAtLeast(1)
            val safeIndex = initialPageIndex.coerceIn(0, safeCount - 1)
            val constraints = PdfStampConstraints.Default
            val error = PdfStampPlacementValidator.validatePlacementTarget(
                page = safeIndex + 1,
                pageCount = safeCount,
                geometry = pageGeometry,
                constraints = constraints,
            )
            val initialBox = if (error != null) {
                NormalizedStampRect.Empty
            } else {
                presetNormalizedStampRect(
                    preset = initialPreset,
                    geometry = pageGeometry,
                    constraints = constraints,
                ) ?: NormalizedStampRect.Empty
            }
            return PdfStampPlacementState(
                pageIndex = safeIndex,
                pageCount = safeCount,
                pageGeometry = pageGeometry,
                normalizedBox = initialBox,
                preset = initialPreset,
                previewInfo = previewInfo,
                constraints = constraints,
                validationError = error,
            )
        }
    }
}
