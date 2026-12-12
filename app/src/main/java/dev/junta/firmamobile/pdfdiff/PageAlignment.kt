package dev.junta.firmamobile.pdfdiff

internal enum class PageChange { REMOVED, INSERTED, CHANGED, NO_CHANGE_DETECTED }

/** Page numbers are one-based in their respective documents. No extracted words does not imply a blank page. */
internal data class PageRef(val number: Int, val hasExtractedWords: Boolean)

/** Rows and columns are zero-based, from the displayed top left. Each of the 12 × 12 cells has 144 samples. */
internal data class GridCell(val row: Int, val column: Int, val samples: Int) {
    companion object {
        const val SIDE = 12
        const val CELL_EDGE = 12
        const val RASTER_EDGE = SIDE * CELL_EDGE
    }
}

internal data class PageDelta(
    val before: PageRef?,
    val after: PageRef?,
    val text: List<WordEdit> = emptyList(),
    val regions: List<GridCell> = emptyList(),
    val geometryChanged: Boolean = false,
) {
    val kind: PageChange
        get() = when {
            before == null -> PageChange.INSERTED
            after == null -> PageChange.REMOVED
            geometryChanged || text.isNotEmpty() || regions.isNotEmpty() -> PageChange.CHANGED
            else -> PageChange.NO_CHANGE_DETECTED
        }
}

internal data class PageGeometry(val x: Float, val y: Float, val width: Float, val height: Float, val rotation: Int)

internal class PageSample(text: String, val pixels: IntArray, val geometry: PageGeometry) {
    val tokens = words(text)
    val counts = tokens.groupingBy { it }.eachCount()

    init {
        withinLimit(tokens.size <= MAX_WORDS)
        require(pixels.size == GridCell.RASTER_EDGE * GridCell.RASTER_EDGE)
    }

    fun ref(index: Int) = PageRef(index + 1, tokens.isNotEmpty())
}

private const val FULL_MATCH = 100_000
private const val SCORE_SCALE = 100
private const val TEXT_WEIGHT = 3

/**
 * One exact anchor outweighs even 24 partial matches. Between anchors prefer similar pages over
 * position alone. A move can look like a deletion and an insertion; identical copies are ambiguous.
 */
internal fun comparePages(before: List<PageSample>, after: List<PageSample>): List<PageDelta> {
    withinLimit(before.size <= MAX_PAGES && after.size <= MAX_PAGES)
    val matches = align(before.size, after.size) { a, b -> before[a].similarity(after[b]) }
    val result = mutableListOf<PageDelta>()
    var i = 0
    var j = 0
    for ((left, right) in matches + (before.size to after.size)) {
        for (a in i until left) result += PageDelta(before[a].ref(a), null)
        for (b in j until right) result += PageDelta(null, after[b].ref(b))
        if (left < before.size) {
            val old = before[left]
            val new = after[right]
            result += PageDelta(
                old.ref(left), new.ref(right), wordDiff(old.tokens, new.tokens),
                gridDiff(old.pixels, new.pixels), old.geometry != new.geometry,
            )
        }
        i = left + 1
        j = right + 1
    }
    return result
}

private fun PageSample.similarity(other: PageSample): Int {
    if (geometry == other.geometry && tokens == other.tokens && pixels.contentEquals(other.pixels)) {
        return FULL_MATCH
    }
    val total = tokens.size + other.tokens.size
    val overlap = counts.entries.sumOf { (word, n) -> minOf(n, other.counts[word] ?: 0) }
    val text = if (total == 0) 0 else 2 * SCORE_SCALE * overlap / total
    return 1 + text * TEXT_WEIGHT + inkOverlap(pixels, other.pixels)
}

// Common white borders are not evidence that two unrelated scans belong together.
private fun inkOverlap(left: IntArray, right: IntArray): Int {
    if (left.contentEquals(right)) return SCORE_SCALE
    var area = 0
    var common = 0
    for (i in left.indices) {
        if (left[i] != -1 || right[i] != -1) {
            area++
            if (left[i] == right[i]) common++
        }
    }
    return common * SCORE_SCALE / area
}

private fun gridDiff(left: IntArray, right: IntArray): List<GridCell> {
    val cells = IntArray(GridCell.SIDE * GridCell.SIDE)
    for (i in left.indices) {
        if (left[i] != right[i]) {
            val row = i / GridCell.RASTER_EDGE / GridCell.CELL_EDGE
            val column = i % GridCell.RASTER_EDGE / GridCell.CELL_EDGE
            cells[row * GridCell.SIDE + column]++
        }
    }
    return cells.indices.filter { cells[it] > 0 }.map {
        GridCell(it / GridCell.SIDE, it % GridCell.SIDE, cells[it])
    }
}
