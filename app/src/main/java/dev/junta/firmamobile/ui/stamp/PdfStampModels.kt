package dev.junta.firmamobile.ui.stamp

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement

private const val ROTATION_QUARTER = 90
private const val ROTATION_THREE_QUARTERS = 270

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

/** Typed validation errors when a page cannot host a valid native PAdES visible stamp. */
internal enum class PlacementValidationError {
    PAGE_OUT_OF_RANGE,
    PAGE_TOO_SMALL,
    INVALID_PAGE_GEOMETRY,
}

/** Result of converting interactive placement state into a [NativePadesVisiblePlacement]. */
internal sealed interface NativePlacementResult {
    data class Valid(val placement: NativePadesVisiblePlacement) : NativePlacementResult
    data class Invalid(val error: PlacementValidationError) : NativePlacementResult
}

/** 2D point in PDF user-space points. */
@Immutable
internal data class PdfPoint(
    val xPt: Float = 0f,
    val yPt: Float = 0f,
) {
    companion object {
        val Zero = PdfPoint(xPt = 0f, yPt = 0f)
    }
}

/** PDF page dimensions in user-space points (72 pt = 1 inch). */
@Immutable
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

/**
 * Unrotated PDF page size, CropBox/MediaBox origin, and page rotation (0/90/180/270),
 * aligned with [dev.junta.firmamobile.afirma.servlet.NativePadesGeometry].
 */
@Immutable
internal data class PdfPageGeometry(
    val pageSizePt: PdfPageSize,
    val cropOriginPt: PdfPoint = PdfPoint.Zero,
    val rotationDegrees: Int = 0,
) {
    val isSideways: Boolean
        get() = rotationDegrees == ROTATION_QUARTER || rotationDegrees == ROTATION_THREE_QUARTERS

    val displaySizePt: PdfPageSize
        get() = if (isSideways) {
            PdfPageSize(widthPt = pageSizePt.heightPt, heightPt = pageSizePt.widthPt)
        } else {
            pageSizePt
        }

    val displayOriginPt: PdfPoint
        get() = if (isSideways) {
            PdfPoint(xPt = cropOriginPt.yPt, yPt = cropOriginPt.xPt)
        } else {
            cropOriginPt
        }
}

/**
 * Atomic snapshot of a rendered PDF page preview so bitmap, page index, and page geometry
 * cannot desync during fast page switching.
 */
@Immutable
internal data class PdfPagePreviewSnapshot(
    val documentDigest: String,
    val pageIndex: Int,
    val pageSizePt: PdfPageSize,
    val cropOriginPt: PdfPoint = PdfPoint.Zero,
    val rotationDegrees: Int = 0,
    val bitmap: Bitmap? = null,
    val isLoading: Boolean = false,
) {
    val pageGeometry: PdfPageGeometry
        get() = PdfPageGeometry(
            pageSizePt = pageSizePt,
            cropOriginPt = cropOriginPt,
            rotationDegrees = rotationDegrees,
        )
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
@Immutable
internal data class NormalizedStampRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height

    companion object {
        val Empty = NormalizedStampRect(left = 0f, top = 0f, width = 0f, height = 0f)
    }
}

/** PDF user-space rectangle with bottom-left origin in points (`llx < urx`, `lly < ury`). */
@Immutable
internal data class PdfStampRect(
    val llx: Float,
    val lly: Float,
    val urx: Float,
    val ury: Float,
) {
    val widthPt: Float get() = urx - llx
    val heightPt: Float get() = ury - lly
}

internal data class StampResizeDelta(val deltaX: Float, val deltaY: Float)

/**
 * Placement constraints in PDF user-space points aligned with [NativePadesVisiblePlacement].
 */
@Immutable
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
