package dev.junta.firmamobile.scaleaudit

/** Half-open edges in root pixels. A collapsed box is a valid observation, never a visible element. */
internal data class PxBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite())
        require(left <= right && top <= bottom)
    }

    val hasArea: Boolean get() = left < right && top < bottom
    val widthPx: Double get() = right.toDouble() - left
    val heightPx: Double get() = bottom.toDouble() - top

    fun intersect(other: PxBounds): PxBounds {
        val x = maxOf(left, other.left)
        val y = maxOf(top, other.top)
        val end = minOf(right, other.right)
        val base = minOf(bottom, other.bottom)
        return if (x < end && y < base) PxBounds(x, y, end, base) else EMPTY
    }

    // Compare numeric edges, not boxed Float equality: -0f and +0f are the same pixel boundary.
    fun contains(other: PxBounds): Boolean =
        left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom

    private companion object {
        val EMPTY = PxBounds(0f, 0f, 0f, 0f)
    }
}

/** Capture the actual viewport after insets. Font scale describes the measurement, not a multiplier for sp. */
internal data class ScaleFrame(val viewport: PxBounds, val density: Float, val fontScale: Float) {
    init {
        require(viewport.hasArea)
        require(density.isFinite() && density > 0f)
        require(fontScale.isFinite() && fontScale > 0f)
    }

    val isCompactAtLargeText: Boolean
        get() = viewport.widthPx <= COMPACT_DP * density + HALF_PIXEL && fontScale >= LARGE_TEXT

    private companion object {
        const val COMPACT_DP = 320.0
        const val HALF_PIXEL = 0.5
        const val LARGE_TEXT = 2f
    }
}

/**
 * Measured nonblank line boxes before clipping, in the same root as the element. Do not pass text or PII.
 * [omittedTail] means a known missing range (e.g. maxLines), not just a renderer overflow flag.
 * An expected label without any measured line is a loss. Omit this sample for an icon-only action.
 */
internal data class MeasuredText(
    val lines: List<PxBounds>,
    val ellipsized: Boolean = false,
    val omittedTail: Boolean = false,
    val hasVisualOverflow: Boolean = false,
)

/**
 * One peer per stable test tag. Combine a control and its label; do not include decorative parents or other layers.
 * [bounds] is its visual box and label clip. [target] is its actual hit box, including touch expansion.
 * [ancestorClip] is the intersection of clipping ancestors, or null if unconstrained beyond the viewport.
 */
internal data class ScaleElement(
    val tag: String,
    val bounds: PxBounds,
    val ancestorClip: PxBounds? = null,
    val target: PxBounds? = null,
    val text: MeasuredText? = null,
)
