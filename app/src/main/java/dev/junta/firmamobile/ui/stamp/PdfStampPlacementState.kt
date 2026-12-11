package dev.junta.firmamobile.ui.stamp

import androidx.compose.runtime.Immutable
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement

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
 * PAdES page numbering.
 */
@Immutable
internal data class PdfStampPlacementState(
    val pageIndex: Int,
    val pageCount: Int,
    val pageSizePt: PdfPageSize,
    val normalizedBox: NormalizedStampRect,
    val preset: PdfStampPreset,
    val previewInfo: PdfStampPreviewInfo,
    val constraints: PdfStampConstraints = PdfStampConstraints.Default,
) {
    init {
        require(pageCount >= 1) { "pageCount must be >= 1" }
        require(pageIndex in 0 until pageCount) { "pageIndex must be within 0 until pageCount" }
    }

    val oneBasedPageNumber: Int get() = pageIndex + 1
    val canGoPrevPage: Boolean get() = pageIndex > 0
    val canGoNextPage: Boolean get() = pageIndex < pageCount - 1

    /** Returns the current box mapped to PDF bottom-left user-space points. */
    fun toPdfRect(): PdfStampRect = PdfStampCoordinateMapper.normalizedToPdf(
        normalized = normalizedBox,
        pageSize = pageSizePt,
        constraints = constraints,
    )

    /** Returns the current placement as a validated [NativePadesVisiblePlacement]. */
    fun toNativePadesVisiblePlacement(): NativePadesVisiblePlacement =
        PdfStampCoordinateMapper.toNativePadesVisiblePlacement(
            pdfRect = toPdfRect(),
            pageSize = pageSizePt,
            page = oneBasedPageNumber,
        )

    /** Applies a placement preset and updates the normalized stamp box accordingly. */
    fun selectPreset(target: PdfStampPreset): PdfStampPlacementState {
        val nextNormalized = PdfStampCoordinateMapper.presetNormalizedRect(
            preset = target,
            pageSize = pageSizePt,
            constraints = constraints,
            currentNormalized = normalizedBox,
        )
        return copy(normalizedBox = nextNormalized, preset = target)
    }

    /** Moves the stamp box by normalized deltas `(deltaX, deltaY)` with strict margin clamping. */
    fun moveByNormalized(deltaX: Float, deltaY: Float): PdfStampPlacementState {
        val moved = NormalizedStampRect(
            left = normalizedBox.left + deltaX,
            top = normalizedBox.top + deltaY,
            width = normalizedBox.width,
            height = normalizedBox.height,
        )
        val clampedPdf = PdfStampCoordinateMapper.normalizedToPdf(moved, pageSizePt, constraints)
        return copy(
            normalizedBox = PdfStampCoordinateMapper.pdfToNormalized(clampedPdf, pageSizePt),
            preset = PdfStampPreset.CUSTOM,
        )
    }

    /** Resizes the stamp box by dragging a specific corner handle while anchoring the opposite corner. */
    fun resizeByCorner(
        corner: StampResizeCorner,
        deltaX: Float,
        deltaY: Float,
    ): PdfStampPlacementState {
        val resized = PdfStampCoordinateMapper.resizeNormalizedByCorner(
            normalized = normalizedBox,
            corner = corner,
            deltaX = deltaX,
            deltaY = deltaY,
            pageSize = pageSizePt,
            constraints = constraints,
        )
        return copy(
            normalizedBox = resized,
            preset = PdfStampPreset.CUSTOM,
        )
    }

    /** Snaps the current box to [gridStepPt] while enforcing page margins and dimensions. */
    fun snapToGrid(gridStepPt: Float = PdfStampConstraints.DEFAULT_GRID_STEP_PT): PdfStampPlacementState {
        val snappedPdf = PdfStampCoordinateMapper.snapToGrid(
            pdfRect = toPdfRect(),
            pageSize = pageSizePt,
            gridStepPt = gridStepPt,
            constraints = constraints,
        )
        return copy(
            normalizedBox = PdfStampCoordinateMapper.pdfToNormalized(snappedPdf, pageSizePt),
            preset = PdfStampPreset.CUSTOM,
        )
    }

    /** Switches the active page and re-clamps (or re-applies the active preset) for [newPageSizePt]. */
    fun withPage(
        newPageIndex: Int,
        newPageSizePt: PdfPageSize = pageSizePt,
    ): PdfStampPlacementState {
        val safeIndex = newPageIndex.coerceIn(0, pageCount - 1)
        val updatedNormalized = if (preset == PdfStampPreset.CUSTOM) {
            PdfStampCoordinateMapper.clampNormalizedRect(normalizedBox, newPageSizePt, constraints)
        } else {
            PdfStampCoordinateMapper.presetNormalizedRect(preset, newPageSizePt, constraints)
        }
        return copy(
            pageIndex = safeIndex,
            pageSizePt = newPageSizePt,
            normalizedBox = updatedNormalized,
        )
    }

    companion object {
        fun initial(
            previewInfo: PdfStampPreviewInfo,
            pageCount: Int = 1,
            initialPageIndex: Int = (pageCount - 1).coerceAtLeast(0),
            pageSizePt: PdfPageSize = PdfPageSize.A4,
            initialPreset: PdfStampPreset = PdfStampPreset.BOTTOM_RIGHT,
            constraints: PdfStampConstraints = PdfStampConstraints.Default,
        ): PdfStampPlacementState {
            val safeCount = pageCount.coerceAtLeast(1)
            val safeIndex = initialPageIndex.coerceIn(0, safeCount - 1)
            val initialBox = PdfStampCoordinateMapper.presetNormalizedRect(
                preset = initialPreset,
                pageSize = pageSizePt,
                constraints = constraints,
            )
            return PdfStampPlacementState(
                pageIndex = safeIndex,
                pageCount = safeCount,
                pageSizePt = pageSizePt,
                normalizedBox = initialBox,
                preset = initialPreset,
                previewInfo = previewInfo,
                constraints = constraints,
            )
        }
    }
}
