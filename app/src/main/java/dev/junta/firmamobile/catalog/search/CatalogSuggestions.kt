package dev.junta.firmamobile.catalog.search

import dev.junta.firmamobile.catalog.CATALOG_SEARCH_CHARS
import dev.junta.firmamobile.catalog.PortalCatalogItem
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.normalizeCatalogSearch
import java.util.Locale

/** Only bundled wording can be displayed. No edit, destination, or personal search history is retained. */
internal class CatalogSuggestions(routes: List<CatalogRoute>) {
    private class Hint(val text: String, val route: CatalogRoute) {
        val folded = normalizeCatalogSearch(text)
        fun startsWord(key: String) = folded.startsWith(key) || folded.contains(" $key")
    }

    private val byLanguage = routes.flatMap { route ->
        route.labels.flatMap { (language, labels) -> labels.map { language to Hint(it, route) } }
    }.groupBy({ it.first }, { it.second })

    fun completions(query: String, locale: Locale): List<String> {
        val hints = byLanguage[locale.language] ?: byLanguage.getValue("es")
        if (query.isBlank()) {
            return popular.mapNotNull { key -> hints.firstOrNull { it.route.key == key }?.text }
        }
        return prefix(query)?.let { key ->
            hints.asSequence().filter { it.folded != key && it.startsWord(key) }
                .distinctBy { it.folded }
                .sortedByDescending { it.folded.startsWith(key) }
                .take(MAX_HINTS)
                .map { it.text }
                .toList()
        }.orEmpty()
    }

    /** Explain an existing literal hit only. A fragment must never add, rerank or open a destination. */
    fun explanations(query: String, matches: List<PortalCatalogItem>): Map<PortalId, CatalogMatchReason> {
        val key = prefix(query) ?: return emptyMap()
        val candidates = matches.filterNot {
            key in normalizeCatalogSearch(it.displayName) || key in normalizeCatalogSearch(it.organization)
        }.mapTo(mutableSetOf()) { it.portalId }
        return buildMap {
            if (candidates.isEmpty()) return@buildMap
            for (language in byLanguage.values) {
                for (hint in language) {
                    if (!hint.startsWord(key)) continue
                    for (id in hint.route.targets) {
                        if (id in candidates) putIfAbsent(id, hint.route.reason)
                    }
                }
            }
        }
    }

    private fun prefix(query: String): String? {
        if (query.length > CATALOG_SEARCH_CHARS) return null
        val value = normalizeCatalogSearch(query)
        return value.takeIf { key ->
            key.length >= MIN_CHARS && key.all { it.isLetter() || it in " -'" }
        }
    }

    private companion object {
        const val MIN_CHARS = 2
        const val MAX_HINTS = 4
        val popular = listOf("history", "taxes", "immigration", "town-register", "driving")
    }
}
