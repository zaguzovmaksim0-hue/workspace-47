package dev.junta.firmamobile.pdfdiff

/**
 * Maximum-weight ordered matches. A zero score forbids a match. Resolve ties by pairing the
 * earliest available indices, then dropping from the left. Both dimensions are capped by callers.
 */
internal fun align(
    left: Int,
    right: Int,
    weight: (Int, Int) -> Int,
): List<Pair<Int, Int>> {
    val best = Array(left + 1) { IntArray(right + 1) }
    for (a in left - 1 downTo 0) {
        for (b in right - 1 downTo 0) {
            best[a][b] = maxOf(best[a + 1][b], best[a][b + 1], weight(a, b) + best[a + 1][b + 1])
        }
    }
    val pairs = mutableListOf<Pair<Int, Int>>()
    var a = 0
    var b = 0
    while (a < left && b < right) {
        val score = weight(a, b)
        when {
            score > 0 && best[a][b] == score + best[a + 1][b + 1] -> {
                pairs += a to b
                a++
                b++
            }
            best[a + 1][b] >= best[a][b + 1] -> a++
            else -> b++
        }
    }
    return pairs
}
