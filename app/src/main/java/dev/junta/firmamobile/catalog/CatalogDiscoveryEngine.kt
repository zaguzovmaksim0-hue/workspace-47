package dev.junta.firmamobile.catalog

import android.content.res.Resources
import dev.junta.firmamobile.catalog.search.CatalogTaxonomyReader
import dev.junta.firmamobile.catalog.search.CatalogIntentIndex
import dev.junta.firmamobile.catalog.search.CatalogMatchReason
import dev.junta.firmamobile.catalog.search.CatalogNationalEscape

/** Presentation data belongs to this exact set of hits, not the shared launch card or a query log. */
class CatalogIntentPresentation internal constructor(
    internal val reasons: Map<PortalId, CatalogMatchReason>,
    internal val national: CatalogNationalEscape?,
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
        val matches = index.find(query.searchText, query.selectedRegion?.ordinal)
        val sections = catalogDiscoverySections(query) { request ->
            matches.cards.filteredBy(request)
        }
        val national = CatalogNationalEscape.resolve(query, matches, index.taxonomy.copy)
        return CatalogProjection(sections, CatalogIntentPresentation(matches.reasons, national))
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
