package dev.junta.firmamobile

/**
 * Visit both real sizes for each locale or viewport. Start each pair at the last
 * scale of the previous pair, avoiding a redundant global setting change.
 * The caller still verifies the system setting and rendered size on every visit.
 */
internal class InstrumentedFontMatrix(private val setScale: (Float) -> Unit) {
    private var last: Float? = null

    fun visitBoth(exercise: (Float) -> Unit) {
        val first = last ?: 1f
        if (last == null) setScale(first)
        exercise(first)
        val second = if (first == 1f) 2f else 1f
        setScale(second)
        exercise(second)
        last = second
    }
}
