package dev.junta.firmamobile.formcatalog

import java.text.Normalizer
import java.util.Locale

/**
 * Offline finder, not a CNAE/IAE conversion table. Display the book, code and level alongside each
 * suggestion and retain the source notice. Compact codes can legitimately identify several rows.
 * The first lookup builds the corresponding index; call from a worker, not during composition.
 */
internal object ActivityCatalog {
    private const val MAX_QUERY_CHARS = 160
    private const val DEFAULT_RESULTS = 25
    private val prefix = Regex("^(cnae(?:[- ]2009)?|iae)(?:\\s*:\\s*|\\s+|$)")
    private val rows by lazy { activityRows() }
    private val byNumber by lazy { rows.groupBy { it.code.replace(".", "") } }
    private val vocabulary by lazy { ActivityVocabulary(rows) }

    fun entries(book: ActivityBook): List<CatalogActivity> = rows.filter { it.book == book }

    /**
     * A dot is significant (22.11 vs 221.1); a compact number is always matched in full.
     * Text searches use word prefixes in any order. Optional prefixes: CNAE-2009: or IAE:.
     */
    fun search(
        query: String,
        book: ActivityBook? = null,
        limit: Int = DEFAULT_RESULTS,
    ): List<CatalogActivity> {
        if (query.length > MAX_QUERY_CHARS || limit <= 0) return emptyList()
        val text = query.trim().lowercase(Locale.ROOT)
        val header = prefix.find(text)
        val value = text.drop(header?.value?.length ?: 0)
        val scope = header?.groupValues?.get(1)
        val candidates = if (value.firstOrNull()?.isDigit() == true) {
            byNumber[value.replace(".", "")].orEmpty().asSequence().filter { '.' !in value || it.code == value }
        } else {
            vocabulary.find(value)
        }
        return candidates.filter { (book == null || it.book == book) && it.book.matches(scope) }.take(limit).toList()
    }

    private fun ActivityBook.matches(scope: String?): Boolean = when (scope) {
        null -> true
        "iae" -> this != ActivityBook.CNAE_2009
        else -> this == ActivityBook.CNAE_2009
    }
}

private const val PREFIX_SIZE = 2
private val marks = Regex("\\p{M}+")
private val separators = Regex("[^\\p{L}\\p{N}]+")
private val stopWords = setOf("al", "de", "del", "el", "en", "la", "las", "los", "para", "por", "un", "una")

private fun terms(text: String): List<String> {
    val folded = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(marks, "")
    return folded.split(separators).filter { it.length >= PREFIX_SIZE && it !in stopWords }
}

private class IndexedActivity(val item: CatalogActivity) {
    private val label = terms(item.label)
    val words = (label + terms(item.parentLabel.orEmpty())).distinct()

    fun relevance(query: List<String>): Int = when {
        query == label -> 0
        query.matchesAll(label) -> 1
        else -> 2
    }
}

private fun List<String>.matchesAll(words: List<String>) = all { term -> words.any { it.startsWith(term) } }

/** Start with the rarest posting list. Stable ties keep source order, never an inferred tax preference. */
private class ActivityVocabulary(rows: List<CatalogActivity>) {
    private val postings = buildMap<String, MutableList<IndexedActivity>> {
        for (row in rows) {
            val entry = IndexedActivity(row)
            for (key in entry.words.map { it.take(PREFIX_SIZE) }.distinct()) {
                getOrPut(key) { mutableListOf() }.add(entry)
            }
        }
    }

    fun find(value: String): Sequence<CatalogActivity> {
        val query = terms(value)
        val shortest = query.map { postings[it.take(PREFIX_SIZE)].orEmpty() }.minByOrNull { it.size }
        return shortest.orEmpty().asSequence()
            .filter { query.matchesAll(it.words) }
            .sortedBy { it.relevance(query) }
            .map { it.item }
    }
}
