package dev.junta.firmamobile.pagehygiene

import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt

/** White at preview resolution is not proof that a page is empty at the source resolution. */
internal enum class PreviewInk { WHITE, SPARSE, PRESENT }

internal enum class Resemblance { IDENTICAL_PREVIEW, SIMILAR_PREVIEW }

/** Rotation to line up two previews, NOT a recommendation to turn either page right-side up. */
internal data class PageMatch(val earlierPage: Int, val kind: Resemblance, val alignClockwise: Int?)

/** One-based. Null correction means unknown; 0 means evidence of upright text. */
internal data class PageCheck(
    val number: Int,
    val ink: PreviewInk,
    val match: PageMatch?,
    val declaredClockwise: Int,
    val correctClockwise: Int?,
    val lineAxis: LineAxis?,
)

private const val TURN = 90
private const val ROTATIONS = 4
private const val GRID = 32
private const val HALF = 0.5
private const val CELLS = GRID * GRID
private const val GEOMETRY_TOLERANCE = 0.03
private const val MAX_HASH_DISTANCE = 72
private const val MIN_FEATURES = 12
private const val MAX_RELATIVE_DIFFERENCE = 0.18

/** Per-document only. Retains compact signatures, never the original bitmap. */
internal class PageComparison {
    private val pages = mutableListOf<Fingerprint?>()

    fun add(
        width: Int,
        height: Int,
        pixels: IntArray,
        rotation: Int = 0,
        correction: Int? = null,
    ): PageCheck {
        require(width in MIN_PREVIEW_SIDE..MAX_PREVIEW_SIDE && height in MIN_PREVIEW_SIDE..MAX_PREVIEW_SIDE)
        require(width * height == pixels.size)
        require(pages.size < MAX_REVIEW_PAGES)
        val ink = InkMap(width, height, pixels)
        val signature = if (ink.kind == PreviewInk.PRESENT) fingerprint(ink, pixels) else null
        val match = signature?.let(::compare)
        pages.add(signature)
        return PageCheck(pages.size, ink.kind, match, rotation, correction.takeIf { signature != null }, ink.axis)
    }

    private fun compare(current: Fingerprint): PageMatch? {
        val exact = pages.indexOfFirst { it != null && it.digest.contentEquals(current.digest) }
        if (exact >= 0) return PageMatch(exact + 1, Resemblance.IDENTICAL_PREVIEW, 0)
        val turns = generateSequence(current.view) { it.rotate() }.take(ROTATIONS).toList()
        return pages.withIndex().firstNotNullOfOrNull { (index, earlier) ->
            if (earlier == null || !current.tone.similar(earlier.tone)) return@firstNotNullOfOrNull null
            val similar = turns.indices.filter { earlier.view.resembles(turns[it]) }
            if (similar.isEmpty()) null else {
                val degrees = similar.singleOrNull()?.times(TURN)
                PageMatch(index + 1, Resemblance.SIMILAR_PREVIEW, degrees)
            }
        }
    }
}

private class Fingerprint(val digest: ByteArray, val view: DensityGrid, val tone: InkTone)

private fun fingerprint(ink: InkMap, pixels: IntArray): Fingerprint {
    val hash = MessageDigest.getInstance("SHA-256")
    val row = ByteBuffer.allocate(ink.width * Int.SIZE_BYTES)
    hash.update(row.putInt(ink.width).putInt(ink.height).array(), 0, Int.SIZE_BYTES * 2)
    for (y in 0 until ink.height) {
        row.clear()
        row.asIntBuffer().put(pixels, y * ink.width, ink.width)
        hash.update(row.array())
    }
    row.array().fill(0)
    val view = DensityGrid(ink.width.toDouble() / ink.height, ink.center, density(ink, pixels))
    return Fingerprint(hash.digest(), view, ink.tone)
}

/** Centre ink before binning, then compare the original centres too. Allows small scanner feed shifts. */
private fun density(ink: InkMap, pixels: IntArray): IntArray {
    val grid = DoubleArray(CELLS)
    val center = ink.center
    val xOffset = GRID * (HALF - center.x) - HALF
    val yOffset = GRID * (HALF - center.y) - HALF
    for (y in 0 until ink.height) {
        val row = ((y + HALF) * GRID / ink.height + yOffset).coerceIn(0.0, GRID - 1.0)
        for (x in 0 until ink.width) {
            val weight = inkStrength(pixels[y * ink.width + x])
            if (weight > 0) {
                val col = ((x + HALF) * GRID / ink.width + xOffset).coerceIn(0.0, GRID - 1.0)
                grid.deposit(row, col, weight)
            }
        }
    }
    return IntArray(CELLS) { (grid[it] * CELLS / pixels.size).roundToInt() }
}

private fun DoubleArray.deposit(row: Double, col: Double, weight: Int) {
    val x = col.toInt()
    val y = row.toInt()
    val right = minOf(GRID - 1, x + 1)
    val bottom = minOf(GRID - 1, y + 1)
    val fx = col - x
    val fy = row - y
    this[y * GRID + x] += weight * (1 - fx) * (1 - fy)
    this[y * GRID + right] += weight * fx * (1 - fy)
    this[bottom * GRID + x] += weight * (1 - fx) * fy
    this[bottom * GRID + right] += weight * fx * fy
}

/** Rotational average hash for candidate selection, then compare grid differences relative to total ink. */
private class DensityGrid(private val aspect: Double, private val center: Center, private val cells: IntArray) {
    private val mass = cells.sum()
    private val hash = LongArray(CELLS / Long.SIZE_BITS).apply {
        for (i in cells.indices) {
            if (cells[i] * CELLS > mass) {
                val word = i / Long.SIZE_BITS
                this[word] = this[word] or (1L shl (i % Long.SIZE_BITS))
            }
        }
    }
    private val features = hash.sumOf { it.countOneBits() }

    fun rotate(): DensityGrid = DensityGrid(
        1.0 / aspect, Center(1 - center.y, center.x),
        IntArray(CELLS) { index -> cells[(GRID - 1 - index % GRID) * GRID + index / GRID] },
    )

    fun resembles(other: DensityGrid): Boolean {
        if (!compatible(other)) return false
        val distance = hash.indices.sumOf { (hash[it] xor other.hash[it]).countOneBits() }
        val allowance = MAX_RELATIVE_DIFFERENCE * maxOf(mass, other.mass)
        return distance <= MAX_HASH_DISTANCE && cells.indices.sumOf { abs(cells[it] - other.cells[it]) } <= allowance
    }

    private fun compatible(other: DensityGrid): Boolean =
        features in MIN_FEATURES..CELLS - MIN_FEATURES && other.features in MIN_FEATURES..CELLS - MIN_FEATURES &&
            abs(center.x - other.center.x) <= GEOMETRY_TOLERANCE &&
            abs(center.y - other.center.y) <= GEOMETRY_TOLERANCE &&
            abs(aspect - other.aspect) <= GEOMETRY_TOLERANCE * minOf(aspect, other.aspect)
}
