package dev.junta.firmamobile.catalog.search

import dev.junta.firmamobile.catalog.CATALOG_SEARCH_CHARS
import dev.junta.firmamobile.catalog.CatalogSearchIndex
import dev.junta.firmamobile.catalog.CatalogTaskAliases
import dev.junta.firmamobile.catalog.PortalCatalogItem
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionResolver
import dev.junta.firmamobile.catalog.PortalServiceCapability
import dev.junta.firmamobile.catalog.canonicalCatalogSearch
import dev.junta.firmamobile.catalog.catalogSearchAliases
import dev.junta.firmamobile.catalog.discoveryBadges
import dev.junta.firmamobile.catalog.normalizeCatalogSearch

/** Deliberately no purpose, limitations, protocol or evidence fields: these include QA diagnostics. */
internal class CatalogDocument(val card: PortalCatalogItem, otherNames: List<String>) {
    private val names = (otherNames + card.displayName).distinct()
    private val region = PortalRegionResolver.searchNames(card.regionCode) + card.territory
    private val services = catalogSearchAliases(card.portalId) + card.discoveryBadges().map {
        when (it) {
            PortalServiceCapability.CERTIFICATE_ACCESS -> "certificado"
            PortalServiceCapability.ELECTRONIC_SIGNATURE -> "firma electrónica"
        }
    }
    private val id = card.portalId.value
    val fields = names + services + card.organization + region
    val exact = names.map(::normalizeCatalogSearch) + id
    val qualifiers = (region + card.organization).flatMap(CatalogWords::tokens).toSet()
    val weights = buildMap {
        fun addPhrase(phrase: String, weight: Int) {
            for (token in CatalogWords.tokens(phrase)) put(token, maxOf(get(token) ?: 0, weight))
        }
        region.forEach { addPhrase(it, GEOGRAPHY) }
        services.forEach { addPhrase(it, SERVICE) }
        addPhrase(card.organization, AGENCY)
        names.forEach { addPhrase(it, TITLE) }
    }

    private companion object {
        const val GEOGRAPHY = 1
        const val SERVICE = 3
        const val AGENCY = 5
        const val TITLE = 8
    }
}

/** Search only returns the repository's immutable card instances, never a derived launch URL. */
internal class CitizenCatalogSearch(documents: List<CatalogDocument>) {
    private val records = documents.associateBy { it.card.portalId }
    private val direct = CatalogSearchIndex(documents.map { document ->
        val card = document.card
        CatalogSearchIndex.Row(
            card.portalId.value, card.regionCode.ordinal, card.displayName, document.fields, card,
        )
    })

    private val tasks = buildMap<Set<String>, MutableSet<PortalId>> {
        for (intent in CatalogTaskAliases.taskIntents) {
            val words = intent.words.toList()
            val tokens = CatalogWords.tokens(words.joinToString(" ")).toSet()
            for (id in records.keys) {
                if (intent.matches(id.value, words, emptyList())) getOrPut(tokens, ::mutableSetOf).add(id)
            }
        }
    }
    val knownWords = documents.flatMap { it.weights.keys }.toSet() + tasks.keys.flatten()
    private val lexicon = CatalogLexicon(knownWords)

    class Lookup(val cards: List<PortalCatalogItem>, val precise: Boolean = true)

    fun acceptsQualifier(id: PortalId, extra: Set<String>): Boolean =
        records.getValue(id).qualifiers.containsAll(extra)

    fun isExact(id: PortalId, key: String, words: List<String>): Boolean =
        key in records.getValue(id).exact || id in tasks[words.toSet()].orEmpty()

    fun find(text: String, region: Int?): List<PortalCatalogItem> = lookup(text, region).cards

    fun lookup(text: String, region: Int?): Lookup {
        val literal = direct.find(text, region)
        if (text.isBlank() || text.length > CATALOG_SEARCH_CHARS) return Lookup(literal)
        val key = canonicalCatalogSearch(text)
        return if (canExpand(key)) expand(key, literal, region) else Lookup(literal)
    }

    private fun expand(key: String, literal: List<PortalCatalogItem>, region: Int?): Lookup {
        val tokens = CatalogWords.tokens(key)
        val codes = tokens.filter(CatalogWords::isCode)
        val authorized = tasks[tokens.toSet()].orEmpty()
        val precise = if (codes.isEmpty()) literal else literal.filter { card ->
            val record = records.getValue(card.portalId)
            key in record.exact || codes.all { it in record.weights } || card.portalId in authorized
        }
        if (precise.isNotEmpty() || tokens.isEmpty() || tokens.size > MAX_WORDS) return Lookup(precise)
        val resolved = lexicon.resolve(tokens, allowEdits = codes.isEmpty())
        return Lookup(resolved?.let { ranked(it, region) }.orEmpty(), precise = false)
    }

    private fun ranked(terms: Set<String>, region: Int?): List<PortalCatalogItem> {
        val intents = tasks[terms].orEmpty()
        return direct.find("", region).mapNotNull { card ->
            val weights = records.getValue(card.portalId).weights
            val score = if (card.portalId in intents) INTENT_SCORE else {
                terms.sumOf { weights[it] ?: return@mapNotNull null }
            }
            card to score
        }.sortedByDescending { it.second }.map { it.first }
    }

    fun canExpand(key: String): Boolean {
        val withoutBrands = key.replace("cl@ve", "").replace("import@ss", "")
        return withoutBrands.none { it in "@.:#=\\&" }
    }

    private companion object {
        const val MAX_WORDS = 12
        const val INTENT_SCORE = 128
    }
}

/** Exact words win globally. Correct at most one unknown word, never a code or an ambiguous typo. */
internal class CatalogLexicon(private val known: Set<String>) {
    private val byStem = known.groupBy(CatalogWords::stem)
    private val byLength = known.filter { CatalogWords.allowance(it) > 0 }.groupBy(String::length)

    fun resolve(words: List<String>, allowEdits: Boolean): Set<String>? {
        val result = mutableSetOf<String>()
        var canEdit = allowEdits
        for (word in words) {
            val exact = if (word in known) word else byStem[CatalogWords.stem(word)]?.singleOrNull()
            if (exact != null) {
                result.add(exact)
            } else {
                val correction = if (canEdit) nearest(word) else null
                result.add(correction ?: return null)
                canEdit = false
            }
        }
        return result
    }

    private fun nearest(word: String): String? {
        val allowed = CatalogWords.allowance(word)
        if (allowed == 0) return null
        val distance = CatalogEditDistance(word, allowed)
        var best = allowed + 1
        var target: String? = null
        for (length in word.length - allowed..word.length + allowed) {
            for (candidate in byLength[length].orEmpty()) {
                val edits = distance.to(candidate)
                if (edits < best) {
                    best = edits
                    target = candidate
                } else if (edits == best) {
                    target = null
                }
            }
        }
        return target
    }
}
