package dev.junta.firmamobile.pagehygiene

import kotlin.math.abs

/** A scan with rows can still be upside down. An axis never implies a reading direction. */
internal enum class LineAxis { HORIZONTAL, VERTICAL }
internal data class Center(val x: Double, val y: Double)

private const val PAPER_NOISE = 14
private const val CHANNEL = 255
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val SPARSE_AREA_RATIO = 6_000
private const val MIN_INK_PIXELS = 4
private const val MIN_BANDS = 4
private const val BAND_COVERAGE = 0.15
private const val MAX_COLOUR_DRIFT = 0.10

internal fun inkStrength(rgb: Int): Int {
    val darkest = minOf(rgb ushr RED_SHIFT and CHANNEL, rgb ushr GREEN_SHIFT and CHANNEL, rgb and CHANNEL)
    return (CHANNEL - darkest - PAPER_NOISE).coerceAtLeast(0)
}

internal class InkTone {
    private var red = 0
    private var green = 0
    private var blue = 0

    fun record(pixel: Int) {
        red += CHANNEL - (pixel ushr RED_SHIFT and CHANNEL)
        green += CHANNEL - (pixel ushr GREEN_SHIFT and CHANNEL)
        blue += CHANNEL - (pixel and CHANNEL)
    }

    fun similar(other: InkTone): Boolean {
        val mass = (red + green + blue).toDouble()
        val ref = (other.red + other.green + other.blue).toDouble()
        return abs(red / mass - other.red / ref) <= MAX_COLOUR_DRIFT &&
            abs(green / mass - other.green / ref) <= MAX_COLOUR_DRIFT &&
            abs(blue / mass - other.blue / ref) <= MAX_COLOUR_DRIFT
    }
}

/** One pass over an opaque, white-backed preview, including the original margins. */
internal class InkMap(val width: Int, val height: Int, pixels: IntArray) {
    private val rows = IntArray(height)
    private val cols = IntArray(width)
    private var marked = 0
    private var white = true
    val tone = InkTone()

    init {
        for ((index, pixel) in pixels.withIndex()) {
            if (pixel != -1) white = false
            if (inkStrength(pixel) > 0) {
                marked++
                rows[index / width]++
                cols[index % width]++
                tone.record(pixel)
            }
        }
    }

    val kind: PreviewInk = when {
        white -> PreviewInk.WHITE
        marked <= maxOf(MIN_INK_PIXELS, width * height / SPARSE_AREA_RATIO) -> PreviewInk.SPARSE
        else -> PreviewInk.PRESENT
    }

    val center: Center get() = Center(cols.midpoint(), rows.midpoint())

    val axis: LineAxis?
        get() {
            val horizontal = rows.bands(width)
            val vertical = cols.bands(height)
            return when {
                horizontal >= MIN_BANDS && horizontal > 2 * vertical -> LineAxis.HORIZONTAL
                vertical >= MIN_BANDS && vertical > 2 * horizontal -> LineAxis.VERTICAL
                else -> null
            }
        }

    private fun IntArray.midpoint(): Double {
        val start = indexOfFirst { it > 0 }
        val end = indexOfLast { it > 0 }
        return (start + end + 1) / (2.0 * size)
    }

    private fun IntArray.bands(span: Int): Int {
        val threshold = span * BAND_COVERAGE
        return indices.count { this[it] >= threshold && (it == 0 || this[it - 1] < threshold) }
    }
}
