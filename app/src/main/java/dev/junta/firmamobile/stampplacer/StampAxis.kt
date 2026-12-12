package dev.junta.firmamobile.stampplacer

import dev.junta.firmamobile.afirma.servlet.NativePadesRect

private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val THREE_QUARTERS = 270

/** Visual (+right, +up) axes in the clockwise-rotated MediaBox; not CropBox-relative. */
internal fun stampAxes(media: NativePadesRect, rotation: Int, size: StampSize): Pair<StampAxis, StampAxis> {
    val sideways = rotation == QUARTER_TURN || rotation == THREE_QUARTERS
    return StampAxis(media, size.width, useX = !sideways, reversed = rotation >= HALF_TURN) to
        StampAxis(media, size.height, useX = sideways, reversed = rotation == QUARTER_TURN || rotation == HALF_TURN)
}

/**
 * Convert a box to an exact interval of integer origins, NOT integer-rounded obstacle edges.
 * The signer's Float translation matters at fractional MediaBox origins. Project each candidate
 * edge back with the same operations; on a reversed axis negate both frames so edges increase.
 */
internal class StampAxis(
    media: NativePadesRect,
    private val size: Int,
    private val useX: Boolean,
    private val reversed: Boolean,
) {
    private val start = if (useX) media.left else media.bottom
    private val length = if (useX) media.width else media.height

    fun inside(crop: NativePadesRect, margin: Int): IntRange {
        val first = lowerBound { edge(it) >= low(crop) + margin }
        val end = lowerBound { edge(it + size) > high(crop) - margin }
        return first until end
    }

    fun colliding(area: NativePadesRect, gap: Int): IntRange {
        // Exact contact with the requested clearance is permitted, including zero-gap touching.
        val first = lowerBound { edge(it + size) > low(area) - gap }
        val end = lowerBound { edge(it) >= high(area) + gap }
        return first until end
    }

    // NativePadesRect.pdf() passes (start, end - start) to PDRectangle, which adds them back.
    // Even a one-ULP change can overlap a neighbouring box or fail the signer's exact match.
    fun roundTrips(origin: Int): Boolean {
        val first = edge(origin).toFloat()
        val last = edge(origin + size).toFloat()
        val low = if (reversed) -last else first
        val high = if (reversed) -first else last
        return low + (high - low) == high
    }

    private fun low(rect: NativePadesRect) = if (reversed) -endOf(rect).toDouble() else startOf(rect).toDouble()
    private fun high(rect: NativePadesRect) = if (reversed) -startOf(rect).toDouble() else endOf(rect).toDouble()
    private fun startOf(rect: NativePadesRect) = if (useX) rect.left else rect.bottom
    private fun endOf(rect: NativePadesRect) = if (useX) rect.right else rect.top

    private fun edge(position: Int): Double {
        val relative = position - start
        return if (reversed) -(length - relative + start).toDouble() else (relative + start).toDouble()
    }

    private inline fun lowerBound(reached: (Int) -> Boolean): Int {
        var lower = 0
        var upper = MAX_STAMP_POINT - size + 1
        while (lower < upper) {
            val middle = (lower + upper) / 2
            if (reached(middle)) upper = middle else lower = middle + 1
        }
        return lower
    }
}
