package dev.junta.firmamobile.ui.stamp

import android.graphics.Bitmap
import android.graphics.Color
import dev.junta.firmamobile.afirma.servlet.NativePadesRect
import dev.junta.firmamobile.signatureverify.openInMemory
import dev.junta.firmamobile.stampplacer.PageOccupancy
import dev.junta.firmamobile.stampplacer.StampSize
import dev.junta.firmamobile.stampplacer.StampSuggestion
import dev.junta.firmamobile.stampplacer.measurePage
import dev.junta.firmamobile.stampplacer.suggestStamp
import dev.junta.firmamobile.ui.SessionPage
import kotlin.math.abs

internal class StampPageReview(
    val initial: PdfStampPlacementState,
    val snapshot: PdfPagePreviewSnapshot,
    val suggestion: PdfStampPlacementState?,
)

private const val MIN_ASPECT = 0.5f
private const val MAX_ASPECT = 2f
private const val ROUNDING_TOLERANCE = 0.01f
private const val GRID = 32
private const val QUARTER = 90
private const val HALF = 180
private const val THREE_QUARTERS = 270

/** Preview and signing agree on the displayed MediaBox. Reject a cropped or stretched overlay. */
internal fun stampPage(
    pdf: ByteArray,
    digest: String,
    pageIndex: Int,
    rendered: SessionPage<Bitmap>,
    preview: PdfStampPreviewInfo,
): StampPageReview = openInMemory(pdf).use { document ->
    require(!document.isEncrypted && document.numberOfPages == rendered.pageCount)
    val page = document.getPage(pageIndex)
    val layout = checkNotNull(measurePage(page, PageOccupancy(emptyList(), emptyList())))
    val area = layout.media
    require(!layout.previewOnly && area == layout.crop)
    val size = PdfPageSize(area.width, area.height)
    val bitmap = rendered.image
    val snapshot = PdfPagePreviewSnapshot(
        digest, pageIndex, size, PdfPoint(area.left, area.bottom), page.rotation, bitmap,
    )
    val geometry = snapshot.pageGeometry
    val aspect = geometry.displaySizePt.aspectRatio
    require(aspect in MIN_ASPECT..MAX_ASPECT)
    require(abs(aspect - bitmap.width.toFloat() / bitmap.height) < ROUNDING_TOLERANCE)
    val state = PdfStampPlacementState.initial(preview, rendered.pageCount, pageIndex, geometry)
        .copy(documentDigest = digest)
    val occupied = PageOccupancy(emptyList(), emptyList(), occupiedCells(bitmap, area, page.rotation))
    // Use the same dimensions and margins as the editor. Re-clamping a 12 pt solver position
    // into an 18 pt editing margin would move the suggestion onto unmeasured content.
    val stamp = with(state.constraints) {
        StampSize(defaultWidthPt.toInt(), defaultHeightPt.toInt(), marginPt.toInt())
    }
    val suggestion = suggestStamp(page, pageIndex + 1, occupied, stamp) as? StampSuggestion.Available
    StampPageReview(state, snapshot, suggestion?.let { state.moveTo(it) })
}

private fun PdfStampPlacementState.moveTo(candidate: StampSuggestion.Available): PdfStampPlacementState? {
    val p = candidate.placement
    val rect = PdfStampRect(
        p.lowerLeftX.toFloat(), p.lowerLeftY.toFloat(), p.upperRightX.toFloat(), p.upperRightY.toFloat(),
    )
    val moved = copy(
        normalizedBox = PdfStampCoordinateMapper.pdfToNormalized(rect, pageGeometry),
        preset = PdfStampPreset.CUSTOM,
    )
    return moved.takeIf { (it.toNativePadesVisiblePlacement() as? NativePlacementResult.Valid)?.placement == p }
}

/** Conservatively reserve every non-white preview tile; the solver also checks PDF annotations.
 * This is only a visual aid. Manual inspection and separate signature approval are still required.
 */
internal fun occupiedCells(bitmap: Bitmap, box: NativePadesRect, rotation: Int): List<NativePadesRect> {
    val used = BooleanArray(GRID * GRID)
    val line = IntArray(bitmap.width)
    for (y in 0 until bitmap.height) {
        bitmap.getPixels(line, 0, bitmap.width, 0, y, bitmap.width, 1)
        for (x in line.indices) {
            if (line[x] != Color.WHITE) used[(y * GRID / bitmap.height) * GRID + x * GRID / bitmap.width] = true
        }
    }
    return used.indices.filter { used[it] }.map { index ->
        val column = index % GRID
        val row = index / GRID
        val (x, y) = when (rotation) {
            QUARTER -> row to column
            HALF -> (GRID - 1 - column) to row
            THREE_QUARTERS -> (GRID - 1 - row) to (GRID - 1 - column)
            else -> column to (GRID - 1 - row)
        }
        NativePadesRect(
            box.left + box.width * x / GRID,
            box.bottom + box.height * y / GRID,
            box.left + box.width * (x + 1) / GRID,
            box.bottom + box.height * (y + 1) / GRID,
        )
    }
}
