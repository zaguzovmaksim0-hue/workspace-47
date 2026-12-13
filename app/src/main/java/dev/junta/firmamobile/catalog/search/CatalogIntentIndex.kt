package dev.junta.firmamobile.catalog.search

import dev.junta.firmamobile.catalog.CATALOG_SEARCH_CHARS
import dev.junta.firmamobile.catalog.PortalCatalogItem
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.canonicalCatalogSearch

internal class CatalogMatches(
    val cards: List<PortalCatalogItem>,
    val reasons: Map<PortalId, CatalogMatchReason> = emptyMap(),
)

/** A phrase selects existing entries. Unconsumed words must describe that same authority or territory. */
internal class CatalogIntentIndex(
    private val base: CitizenCatalogSearch,
    val taxonomy: CatalogTaxonomy,
) {
    private class Phrase(val terms: Set<String>, val route: CatalogRoute) {
        // A complete, more specific phrase beats a generic one, then a direct topic beats a related agency.
        val weight = 2 * terms.size + if (route.reason.related) 0 else 1
    }

    val suggestions = CatalogSuggestions(taxonomy.routes)
    private val similar = CatalogMatchReason(taxonomy.copy)
    private val phrases = taxonomy.routes.flatMap { route -> route.phrases.map { Phrase(it, route) } }
    private val anchors = phrases.groupBy { it.terms.first() }
    private val vocabulary = CatalogLexicon(base.knownWords + phrases.flatMap { it.terms })

    fun find(text: String, region: Int?): CatalogMatches {
        val literal = base.lookup(text, region)
        if (text.isBlank() || text.length > CATALOG_SEARCH_CHARS) return CatalogMatches(literal.cards)
        val key = canonicalCatalogSearch(text)
        val words = if (base.canExpand(key)) CatalogWords.tokens(key) else emptyList()
        val hits = recognize(words, literal.precise)
        val explanations = suggestions.explanations(text, literal.cards)
        return if (hits.isEmpty()) {
            val reasons = if (literal.precise) emptyMap() else literal.cards.associate { it.portalId to similar }
            CatalogMatches(literal.cards, reasons + explanations)
        } else {
            val preserved = literal.cards.filter { base.isExact(it.portalId, key, words) }
            val routes = base.find("", region).filter { it.portalId in hits }
                .sortedByDescending { hits.getValue(it.portalId).weight }
            val ordered = (preserved + routes + literal.cards).distinctBy { it.portalId }
            CatalogMatches(ordered, explanations + hits.mapValues { it.value.route.reason })
        }
    }

    private fun recognize(words: List<String>, precise: Boolean): Map<PortalId, Phrase> {
        if (words.isEmpty() || words.size > MAX_WORDS) return emptyMap()
        val hasNumber = words.any { it.any(Char::isDigit) }
        val terms = if (precise || hasNumber) words.toSet() else vocabulary.resolve(words, true).orEmpty()
        val hits = mutableMapOf<PortalId, Phrase>()
        for (word in terms) {
            for (phrase in anchors[word].orEmpty()) {
                if (terms.containsAll(phrase.terms)) match(hits, terms, phrase, hasNumber)
            }
        }
        return hits
    }

    private fun match(hits: MutableMap<PortalId, Phrase>, terms: Set<String>, phrase: Phrase, numeric: Boolean) {
        val extra = terms - phrase.terms
        if (numeric && extra.isNotEmpty()) return
        for (id in phrase.route.targets) {
            if (base.acceptsQualifier(id, extra) && phrase.weight > (hits[id]?.weight ?: 0)) hits[id] = phrase
        }
    }

    private companion object {
        const val MAX_WORDS = 12
    }
}
