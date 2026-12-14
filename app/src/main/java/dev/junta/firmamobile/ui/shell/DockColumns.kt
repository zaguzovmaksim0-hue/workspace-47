package dev.junta.firmamobile.ui.shell

/**
 * Give long translated labels their minimum before dividing the remaining pixels evenly.
 * Widths never depend on selection: changing tabs must not move the next touch target.
 * null means that even a non-uniform row needs the accessible icon-only presentation.
 */
internal fun dockColumns(available: Int, minimums: List<Int>): List<Int>? {
    if (minimums.sum() > available) return null
    val widths = MutableList(minimums.size) { 0 }
    var remaining = available
    minimums.indices.sortedByDescending { minimums[it] }.forEachIndexed { index, slot ->
        val share = remaining / (minimums.size - index)
        widths[slot] = maxOf(share, minimums[slot])
        remaining -= widths[slot]
    }
    return widths
}
