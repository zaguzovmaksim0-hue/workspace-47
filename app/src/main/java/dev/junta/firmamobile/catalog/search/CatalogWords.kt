package dev.junta.firmamobile.catalog.search

import dev.junta.firmamobile.catalog.normalizeCatalogSearch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Only for text. Addresses, identifiers and exact names are resolved before this path. */
internal object CatalogWords {
    private val separators = Regex("[^\\p{L}\\p{Nd}]+")
    private val filler = setOf(
        "a", "al", "de", "del", "el", "la", "las", "los", "en", "para", "por", "mi", "mis", "como", "quiero",
        "pedir", "puedo",
        "d", "l", "els", "les", "dels", "meva", "meves", "com", "per",
        "nola", "nire", "eta", "bat",
        "da", "do", "dos", "das", "os", "as", "o", "mina", "minas", "meus",
        "the", "my", "for", "to", "how", "of", "and", "can", "i",
    )
    private val protected = setOf(
        "clave", "importass", "dni", "dnie", "nie", "tie", "iva", "irpf", "aeat", "muface", "sepe", "dgt",
        "sepes", "fogasa", "tgss", "imserso", "redsara", "siraw", "reg", "sia",
    )
    private const val MIN_STEM = 5
    private const val MIN_FUZZY = 5
    private const val MAX_FUZZY = 28
    private const val SECOND_EDIT = 9

    fun tokens(text: String): List<String> {
        val normalized = normalizeCatalogSearch(text).replace("cl@ve", "clave").replace("import@ss", "importass")
        return separators.split(normalized).filter { it.isNotEmpty() && it !in filler }.distinct()
    }

    // Converge conservative plural and case endings; a stem is never a prefix search.
    fun stem(word: String): String {
        if (word in protected || word.any { !it.isLetter() }) return word
        val base = when {
            word.endsWith("ciones") -> word.removeSuffix("nes")
            word.endsWith("cions") -> word.removeSuffix("ns")
            word.endsWith("cion") -> word.removeSuffix("n")
            word.endsWith("ies") -> word.removeSuffix("ies") + "y"
            word.endsWith("ak") -> word.dropLast(1)
            word.endsWith("aren") -> word.removeSuffix("ren")
            word.endsWith('s') -> word.dropLast(1)
            else -> word
        }
        return if (base.length >= MIN_STEM) base else word
    }

    fun isCode(word: String): Boolean = word.any(Char::isDigit) || word in protected

    fun allowance(word: String): Int = when {
        word.length !in MIN_FUZZY..MAX_FUZZY || word in protected || word.any { it !in 'a'..'z' } -> 0
        word.length >= SECOND_EDIT -> 2
        else -> 1
    }
}

/**
 * Banded optimal-string-alignment variant of Damerau–Levenshtein. Adjacent transpositions
 * cost one. At most three rows are live, reused for all comparisons in this lookup only.
 */
internal class CatalogEditDistance(private val input: String, private val limit: Int) {
    private val over = limit + 1
    private val rows = Array(ROW_COUNT) { IntArray(input.length + 1) }

    fun to(word: String): Int = if (abs(input.length - word.length) > limit) over else calculate(word)

    private fun calculate(word: String): Int {
        var previous = rows[0]
        var current = rows[1]
        var older = rows[2]
        for (j in previous.indices) previous[j] = j
        for (i in 1..word.length) {
            val start = max(1, i - limit)
            val end = min(input.length, i + limit)
            current[start - 1] = if (start == 1) i else over
            if (end < input.length) current[end + 1] = over
            var least = current[start - 1]
            for (j in start..end) {
                val change = previous[j - 1] + if (input[j - 1] == word[i - 1]) 0 else 1
                val step = min(change, 1 + min(previous[j], current[j - 1]))
                current[j] = if (crossed(word, i, j)) min(step, older[j - 2] + 1) else step
                least = min(least, current[j])
            }
            if (least > limit) return over
            val next = older
            older = previous
            previous = current
            current = next
        }
        return min(previous.last(), over)
    }

    private fun crossed(word: String, i: Int, j: Int) =
        i > 1 && j > 1 && input[j - 1] == word[i - 2] && input[j - 2] == word[i - 1]

    private companion object {
        const val ROW_COUNT = 3
    }
}
