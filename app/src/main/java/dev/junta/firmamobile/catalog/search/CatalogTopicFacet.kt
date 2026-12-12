package dev.junta.firmamobile.catalog.search

import java.util.Locale

/** An independent facet: callers keep their original query, collection, scope and recent order. */
internal class CatalogTopicFacet(
    private val taxonomy: CatalogTaxonomy,
    val selected: CatalogTopic? = null,
) {
    fun applyTo(hits: CatalogMatches): CatalogMatches {
        val allowed = selected?.let { taxonomy.topics.getValue(it) } ?: return hits
        val cards = hits.cards.filter { it.portalId in allowed }
        return CatalogMatches(cards, hits.reasons.filterKeys { it in allowed })
    }

    fun label(topic: CatalogTopic, locale: Locale): String = taxonomy.copy.get(locale, topic.key)

    fun clearLabel(locale: Locale): String {
        val topic = selected ?: return taxonomy.copy.get(locale, "allTopics")
        return taxonomy.copy.get(locale, "remove").replace("{topic}", label(topic, locale))
    }

    fun toggled(topic: CatalogTopic): CatalogTopic? = topic.takeUnless { it == selected }
}
