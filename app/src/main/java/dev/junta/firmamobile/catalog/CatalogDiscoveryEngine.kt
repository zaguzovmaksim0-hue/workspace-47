package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.catalog.search.CatalogTopic
import dev.junta.firmamobile.catalog.search.CatalogMatches
import dev.junta.firmamobile.catalog.search.CatalogCopy

import android.content.res.Resources
import dev.junta.firmamobile.catalog.search.CatalogTaxonomyReader
import dev.junta.firmamobile.catalog.search.CatalogIntentIndex
import dev.junta.firmamobile.catalog.search.CatalogMatchReason
import dev.junta.firmamobile.catalog.search.CatalogNationalEscape
import dev.junta.firmamobile.catalog.search.CatalogSuggestions

/** Presentation data belongs to this exact set of hits, not the shared launch card or a query log. */
class CatalogIntentPresentation internal constructor(
    internal val reasons: Map<PortalId, CatalogMatchReason>,
    internal val national: CatalogNationalEscape?,
    internal val copy: CatalogCopy,
    internal val topic: CatalogTopic?,
    internal val verifiedOnly: Boolean,
    internal val suggestions: CatalogSuggestions,
)

internal class CatalogProjection(
    val sections: List<PortalCatalogSection>,
    val intent: CatalogIntentPresentation? = null,
)

/** Resolve text once. Region/collection projections and recent order use the same ranked card list. */
internal class CatalogDiscoveryEngine(
    private val index: CatalogIntentIndex,
) {
    fun render(query: PortalCatalogQuery): CatalogProjection {
        val ranked = index.find(query.searchText, query.selectedRegion?.ordinal)
        // Narrow the very same ranked set for lists, saved items and the nationwide escape.
        val allowed = query.topic?.let(index.taxonomy.topics::getValue)
        val matches = if (allowed == null) ranked else CatalogMatches(
            ranked.cards.filter { it.portalId in allowed },
            ranked.reasons.filterKeys { it in allowed },
        )
        val sections = catalogDiscoverySections(query) { request ->
            matches.cards.filteredBy(request)
        }
        val national = CatalogNationalEscape.resolve(query, matches, index.taxonomy.copy)
        val presentation = CatalogIntentPresentation(
            matches.reasons, national, index.taxonomy.copy, query.topic, query.verifiedOnly, index.suggestions,
        )
        return CatalogProjection(sections, presentation)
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
    (!query.verifiedOnly || supportStatus == PortalSupportStatus.VERIFIED_E2E) &&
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
