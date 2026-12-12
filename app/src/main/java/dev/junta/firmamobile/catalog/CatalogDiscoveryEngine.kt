package dev.junta.firmamobile.catalog

import android.content.res.Resources
import dev.junta.firmamobile.catalog.search.CatalogTaxonomyReader
import dev.junta.firmamobile.catalog.search.CatalogIntentIndex
import dev.junta.firmamobile.catalog.search.CatalogMatchReason
import dev.junta.firmamobile.catalog.search.CatalogNationalEscape
import dev.junta.firmamobile.catalog.search.CatalogTopic
import dev.junta.firmamobile.catalog.search.CatalogTopicFacet

/** Presentation data belongs to this exact set of hits, not the shared launch card or a query log. */
class CatalogIntentPresentation internal constructor(
    internal val reasons: Map<PortalId, CatalogMatchReason>,
    internal val national: CatalogNationalEscape?,
    internal val topics: CatalogTopicControls? = null,
)

internal class CatalogTopicControls(
    val facet: CatalogTopicFacet,
    val onSelect: (CatalogTopic?) -> Unit,
)

internal class CatalogProjection(
    val sections: List<PortalCatalogSection>,
    val intent: CatalogIntentPresentation? = null,
    private val facet: CatalogTopicFacet? = null,
) {
    // Never store a view-model callback in a cached snapshot.
    fun bindTopics(onSelect: (CatalogTopic?) -> Unit): CatalogProjection {
        if (intent == null || facet == null) return this
        val controls = CatalogTopicControls(facet, onSelect)
        return CatalogProjection(sections, CatalogIntentPresentation(intent.reasons, intent.national, controls), facet)
    }
}

/** Resolve text once. Region/collection projections and recent order use the same ranked card list. */
internal class CatalogDiscoveryEngine(
    private val index: CatalogIntentIndex,
) {
    fun render(query: PortalCatalogQuery, topic: CatalogTopic? = null): CatalogProjection {
        val facet = CatalogTopicFacet(index.taxonomy, topic)
        val matches = facet.applyTo(index.find(query.searchText, query.selectedRegion?.ordinal))
        val sections = catalogDiscoverySections(query) { request ->
            matches.cards.filteredBy(request)
        }
        val national = CatalogNationalEscape.resolve(query, matches, index.taxonomy.copy)
        val results = if (topic == null) sections else uniqueTopicRows(sections)
        return CatalogProjection(results, CatalogIntentPresentation(matches.reasons, national), facet)
    }

    // Home intentionally repeats saved cards. A topic, like a search, shows each hit once.
    private fun uniqueTopicRows(sections: List<PortalCatalogSection>): List<PortalCatalogSection> {
        val seen = mutableSetOf<PortalId>()
        return sections.mapNotNull { section ->
            val rows = section.items.filter { seen.add(it.portalId) }
            if (rows.isEmpty()) null else section.copy(items = rows)
        }
    }
}

internal fun PortalCatalogRepository.intentIndex(resources: Resources) =
    CatalogTaxonomyReader(portals()).load(resources)?.let { CatalogIntentIndex(searchIndex, it) }

internal fun List<PortalCatalogItem>.filteredBy(query: PortalCatalogQuery): List<PortalCatalogItem> {
    val filtered = filter { it.matchesFilter(query) }
    if (query.filter != PortalCatalogFilter.RECENT) return filtered
    val recentOrder = query.recentPortalIds.withIndex().associate { (index, id) -> id to index }
    return filtered.sortedBy { recentOrder.getValue(it.portalId) }
}

private fun PortalCatalogItem.matchesFilter(query: PortalCatalogQuery): Boolean =
    inSelectedArea(query) && when (query.filter) {
        PortalCatalogFilter.ALL -> true
        PortalCatalogFilter.STATE -> governmentLevel == PortalGovernmentLevel.STATE
        PortalCatalogFilter.AUTONOMOUS_COMMUNITIES ->
            governmentLevel == PortalGovernmentLevel.AUTONOMOUS_COMMUNITY
        PortalCatalogFilter.LOCAL_ADMINISTRATION ->
            governmentLevel == PortalGovernmentLevel.LOCAL_ADMINISTRATION
        PortalCatalogFilter.UNIVERSITIES -> governmentLevel == PortalGovernmentLevel.UNIVERSITY
        PortalCatalogFilter.FAVORITES -> portalId in query.favoritePortalIds
        PortalCatalogFilter.RECENT -> portalId in query.recentPortalIds
        PortalCatalogFilter.CERTIFICATE_ACCESS ->
            PortalMechanism.CERTIFICATE_ACCESS in observedMechanisms
        PortalCatalogFilter.ELECTRONIC_SIGNATURE ->
            PortalMechanism.ELECTRONIC_SIGNATURE in observedMechanisms
    }

private fun PortalCatalogItem.inSelectedArea(query: PortalCatalogQuery): Boolean =
    query.regionScope == PortalCatalogRegionScope.ALL ||
        (query.selectedRegion != null && (regionCode == PortalRegionCode.SPAIN || regionCode == query.selectedRegion))
