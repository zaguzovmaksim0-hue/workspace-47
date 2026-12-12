package dev.junta.firmamobile.stampplacer

/**
 * Sweep forbidden rectangles in ORIGIN space, from the bottom row up. A row cannot change
 * between an obstacle entering and one leaving. A range-count tree keeps overlapping blocks
 * independent; no per-pixel bitmap, arbitrary search stride, or omitted narrow interior slots.
 */
internal class OriginSweep(private val columns: IntRange, private val rows: IntRange) {
    private val events = mutableListOf<Change>()

    fun exclude(horizontal: IntRange, vertical: IntRange) {
        val x = columns.clip(horizontal)
        val y = rows.clip(vertical)
        if (!x.isEmpty() && !y.isEmpty()) {
            events.add(Change(y.first, x, 1))
            if (y.last < rows.last) events.add(Change(y.last + 1, x, -1))
        }
    }

    fun bottomRight(): Pair<Int, Int>? {
        val active = ColumnCoverage(columns)
        events.sortBy { it.row }
        var row = rows.first
        var i = 0
        while (true) {
            while (i < events.size && events[i].row == row) {
                active.applyChange(events[i++])
            }
            val right = active.rightmost()
            if (right != null) return right to row
            if (i == events.size) return null
            row = events[i].row
        }
    }

    private fun IntRange.clip(other: IntRange) = maxOf(first, other.first)..minOf(last, other.last)
}

private data class Change(val row: Int, val columns: IntRange, val delta: Int)

private class ColumnCoverage(private val domain: IntRange) {
    private val layers = IntArray(TREE_FACTOR * (domain.last - domain.first + 1))
    private val covered = BooleanArray(layers.size)

    fun applyChange(change: Change, low: Int = domain.first, high: Int = domain.last, node: Int = 1) {
        val columns = change.columns
        if (columns.first <= low && columns.last >= high) {
            layers[node] += change.delta
        } else {
            val middle = (low + high) / 2
            if (columns.first <= middle) applyChange(change, low, middle, node * 2)
            if (columns.last > middle) applyChange(change, middle + 1, high, node * 2 + 1)
        }
        covered[node] = layers[node] > 0 || low != high && covered[node * 2] && covered[node * 2 + 1]
    }

    fun rightmost(): Int? {
        if (covered[1]) return null
        var low = domain.first
        var high = domain.last
        var node = 1
        while (low < high) {
            val middle = (low + high) / 2
            node *= 2
            if (covered[node + 1]) {
                high = middle
            } else {
                low = middle + 1
                node++
            }
        }
        return low
    }

    private companion object {
        const val TREE_FACTOR = 4
    }
}
