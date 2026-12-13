package dev.junta.firmamobile.pdfdiff

/** Cues for manual review, not validation of an amount or a calendar date. */
internal enum class EditHint { POSSIBLE_DATE, POSSIBLE_AMOUNT }

/** Zero-based offsets in whitespace-normalized words. Empty before/after means insertion/deletion. */
internal data class WordEdit(
    val beforeIndex: Int,
    val afterIndex: Int,
    val before: String,
    val after: String,
    val hints: Set<EditHint>,
) {
    override fun toString(): String = "WordEdit($beforeIndex,$afterIndex,$hints)"
}

internal const val MAX_WORDS = 1_024
private val separators = Regex("""[\s\p{Z}]+""")
private val date = Regex("""(?<!\d)(?:\d{4}-\d\d-\d\d|\d{1,2}([./-])\d{1,2}\1\d{4})(?!\d)""")
private val decimal = Regex("""(?<![\d.,])[-+−]?\d{1,12}(?:\.\d{3}){0,3}[.,]\d{2}(?!\d)""")
private val currency = Regex("""€|(?<![a-z])EUR(?![a-z])""", RegexOption.IGNORE_CASE)
private const val DATE_WORDS = 5
private val written = Regex(
    """\d{1,2} de (?:enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|""" +
        """setiembre|octubre|noviembre|diciembre) del? \d{4}[.,;:]?""",
    RegexOption.IGNORE_CASE,
)
private val number = Regex("""[-+−]?\d{1,12}(?:\.\d{3}){0,3}""")

internal fun words(value: String): List<String> = separators.split(value.trim()).filter(String::isNotEmpty)

internal fun wordDiff(before: List<String>, after: List<String>): List<WordEdit> {
    require(before.size <= MAX_WORDS && after.size <= MAX_WORDS)
    if (before == after) return emptyList()
    val matches = align(before.size, after.size) { a, b -> if (before[a] == after[b]) 1 else 0 }
    val edits = mutableListOf<WordEdit>()
    var i = 0
    var j = 0
    for ((a, b) in matches + (before.size to after.size)) {
        if (i != a || j != b) {
            val removed = before.subList(i, a).joinToString(" ")
            val added = after.subList(j, b).joinToString(" ")
            edits += WordEdit(i, j, removed, added, before.hints(i, a) + after.hints(j, b))
        }
        i = a + 1
        j = b + 1
    }
    return edits
}

private fun List<String>.hints(start: Int, end: Int): Set<EditHint> = buildSet {
    for (index in start until end) {
        val token = this@hints[index]
        when {
            date.containsMatchIn(token) || writtenDateAt(index) -> add(EditHint.POSSIBLE_DATE)
            decimal.containsMatchIn(token) || pricedToken(index) -> add(EditHint.POSSIBLE_AMOUNT)
        }
    }
}

private fun List<String>.writtenDateAt(index: Int): Boolean {
    val first = maxOf(0, index + 1 - DATE_WORDS)
    val last = minOf(index, size - DATE_WORDS)
    return (first..last).any { i ->
        this[i + 1].equals("de", ignoreCase = true) &&
            written.matches(subList(i, i + DATE_WORDS).joinToString(" "))
    }
}

private fun List<String>.pricedToken(index: Int): Boolean {
    fun bare(value: String) = value.trim('(', ')', ',', ';', ':', '.')
    val token = bare(this[index])
    val neighbor = listOfNotNull(getOrNull(index - 1), getOrNull(index + 1)).map(::bare)
    return when {
        currency.containsMatchIn(token) -> token.any(Char::isDigit) || neighbor.any(number::matches)
        number.matches(token) -> neighbor.any(currency::matches)
        else -> false
    }
}
