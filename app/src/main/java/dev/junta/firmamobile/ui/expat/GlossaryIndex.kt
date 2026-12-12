package dev.junta.firmamobile.ui.expat

import java.text.Normalizer
import java.util.Locale

internal const val MAX_GLOSSARY_LABEL = 96

private val spacing = Regex("[\\t\\n\\r \\u00a0\\u202f]+")
private val alternateDash = Regex("[‐‑–—]")
private val spanishKey = Regex("[a-z0-9ñº .@¿?\\-]+")

/** Same conservative folding as the page matcher. Never remove words, numbers, punctuation or ñ. */
internal fun glossaryKey(raw: String): String? {
    if (raw.length !in 1..MAX_GLOSSARY_LABEL) return null
    val plain = Normalizer.normalize(raw, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        .replace(spacing, " ").trim(' ').replace(alternateDash, "-")
        .replace('á', 'a').replace('é', 'e').replace('í', 'i')
        .replace('ó', 'o').replace('ú', 'u').replace('ü', 'u')
    return plain.takeIf { spanishKey.matches(it) }
}

internal enum class GlossaryLanguage(val code: String, val nativeName: String) {
    EN("en", "English"),
    RU("ru", "Русский"),
    UK("uk", "Українська");

    companion object {
        fun forDevice(language: String): GlossaryLanguage = entries.find { it.code == language } ?: EN
    }
}

internal class GlossaryEntry(
    val id: Int,
    val spanish: String,
    val aliases: List<String>,
    private val explanations: Map<GlossaryLanguage, String>,
) {
    fun explain(language: GlossaryLanguage): String = explanations.getValue(language)
}

/** The only index used by the overlay is [exact]. Partial matching is strictly for manual lookup. */
internal class GlossaryIndex(entries: List<GlossaryEntry>) {
    val exact: Map<String, Int> = buildMap {
        entries.forEach { entry ->
            (listOf(entry.spanish) + entry.aliases).forEach { word ->
                val key = requireNotNull(glossaryKey(word))
                require(put(key, entry.id) == null)
            }
        }
    }
    private val byId = entries.associateBy { it.id }
    private val alphabetical = entries.sortedBy { glossaryKey(it.spanish) }

    fun search(query: String): List<GlossaryEntry> {
        if (query.length <= MAX_GLOSSARY_LABEL && query.isBlank()) return alphabetical
        return glossaryKey(query)?.let(::searchKey).orEmpty()
    }

    private fun searchKey(key: String): List<GlossaryEntry> {
        val leading = mutableSetOf<Int>()
        val containing = mutableSetOf<Int>()
        for ((label, id) in exact) {
            when {
                label.startsWith(key) -> leading += id
                label.contains(key) -> containing += id
            }
        }
        val first = exact[key]?.let(byId::get)
        return buildList {
            if (first != null) add(first)
            addAll(alphabetical.filter { it.id in leading && it.id != first?.id })
            addAll(alphabetical.filter { it.id in containing && it.id !in leading })
        }
    }
}
