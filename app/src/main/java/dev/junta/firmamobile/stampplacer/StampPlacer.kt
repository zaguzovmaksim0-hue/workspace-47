package dev.junta.firmamobile.stampplacer

import com.tom_roush.pdfbox.pdmodel.PDPage
import dev.junta.firmamobile.afirma.servlet.NativePadesGeometry
import dev.junta.firmamobile.afirma.servlet.NativePadesRect
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement

/** Dimensions in visual points. Margin is measured from the crop and gap from each occupied box. */
internal data class StampSize(
    val width: Int = 180,
    val height: Int = 60,
    val margin: Int = 12,
    val gap: Int = 4,
)

/**
 * Full measurements on ONE page, in absolute, unrotated PDF user space (not screen coordinates).
 * Include earlier stamps not in /Annots, including placements reserved for pending co-signers.
 * Supply conservative boxes for images, scans and other protected content in [reserved].
 * Empty lists mean known empty space. Pass null to [suggestStamp] for an incomplete measurement.
 */
internal data class PageOccupancy(
    val text: List<NativePadesRect>,
    val previousStamps: List<NativePadesRect>,
    val reserved: List<NativePadesRect> = emptyList(),
)

internal sealed interface StampSuggestion {
    data class Available(
        val placement: NativePadesVisiblePlacement,
        val geometry: NativePadesGeometry,
    ) : StampSuggestion

    /** Valid space in original PDF coordinates, but no request the current signer can apply. */
    data class PreviewOnly(val geometry: NativePadesGeometry) : StampSuggestion

    data object NoRoom : StampSuggestion
    data object Unmeasured : StampSuggestion
    data object InvalidInput : StampSuggestion
    data object TooManyAreas : StampSuggestion
}

/**
 * Suggests, never applies, a NEW visible stamp on a single one-based page. Never use to move an
 * explicit portal instruction. Pass the page and measurements from the same immutable snapshot.
 * The measured content plus the page's annotation rectangles must cover all occupied regions.
 * Prefer the lowest visual row, then its rightmost position. No shrinking or page substitution.
 */
internal fun suggestStamp(
    page: PDPage,
    pageNumber: Int,
    content: PageOccupancy?,
    size: StampSize = StampSize(),
): StampSuggestion {
    if (content == null) return StampSuggestion.Unmeasured
    return try {
        require(pageNumber > 0 && size.margin in 0..MAX_STAMP_POINT && size.gap in 0..MAX_STAMP_POINT)
        // Delegate the dimensions, aspect ratio and page number policy to the real signer.
        val origin = NativePadesVisiblePlacement(pageNumber, 0, 0, size.width, size.height)
        val layout = measurePage(page, content)
        if (layout == null) StampSuggestion.TooManyAreas else layout.locate(page, size, origin)
    } catch (_: IllegalArgumentException) {
        StampSuggestion.InvalidInput
    }
}

private fun StampPage.locate(
    page: PDPage,
    size: StampSize,
    origin: NativePadesVisiblePlacement,
): StampSuggestion {
    val axes = StampAxes(media, page.rotation, size)
    val (left, bottom) = bestPosition(axes, size) ?: return StampSuggestion.NoRoom
    val rect = axes.rectangle(left, bottom)
    require(rect.valid() && rect == NativePadesRect.from(rect.pdf()))
    require(rect.keepsMargin(crop, size.margin))
    require(occupied.none { rect.tooClose(it, size.gap) })
    return if (previewOnly) {
        StampSuggestion.PreviewOnly(NativePadesGeometry(origin.page - 1, page.rotation, rect))
    } else {
        val request = NativePadesVisiblePlacement(origin.page, left, bottom, left + size.width, bottom + size.height)
        val geometry = NativePadesGeometry.resolve(page, request.page - 1, request)
        require(geometry.rect == rect)
        StampSuggestion.Available(request, geometry)
    }
}

private fun StampPage.bestPosition(axes: StampAxes, size: StampSize): Pair<Int, Int>? {
    val x = axes.x
    val y = axes.y
    val columns = x.inside(crop, size.margin)
    val rows = y.inside(crop, size.margin)
    if (columns.isEmpty() || rows.isEmpty()) return null

    val sweep = OriginSweep(columns, rows)
    for (column in columns) if (!x.roundTrips(column)) sweep.exclude(column..column, rows)
    for (row in rows) if (!y.roundTrips(row)) sweep.exclude(columns, row..row)
    for (area in occupied) {
        sweep.exclude(x.colliding(area, size.gap), y.colliding(area, size.gap))
    }
    return sweep.bottomRight()
}

private fun NativePadesRect.keepsMargin(crop: NativePadesRect, margin: Int) =
    left.toDouble() - crop.left >= margin && bottom.toDouble() - crop.bottom >= margin &&
        crop.right.toDouble() - right >= margin && crop.top.toDouble() - top >= margin

private fun NativePadesRect.tooClose(other: NativePadesRect, gap: Int) =
    left.toDouble() - other.right < gap && other.left.toDouble() - right < gap &&
        bottom.toDouble() - other.top < gap && other.bottom.toDouble() - top < gap
