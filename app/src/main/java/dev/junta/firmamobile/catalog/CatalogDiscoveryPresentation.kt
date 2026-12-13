package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.catalog.search.CatalogTopic

internal data class CatalogDiscoveryPresentation(
    val filter: PortalCatalogFilter = PortalCatalogFilter.ALL,
    val regionScope: PortalCatalogRegionScope = PortalCatalogRegionScope.ALL,
    val topic: CatalogTopic? = null,
    val verifiedOnly: Boolean = false,
)

internal val PortalCatalogFilter.isPersonal: Boolean
    get() = this == PortalCatalogFilter.FAVORITES || this == PortalCatalogFilter.RECENT

/**
 * Geography narrows discovery, never the citizen's saved lists. Every repository lookup keeps
 * the original search and its ranking. A capability view returns one row per matching portal.
 */
internal fun catalogDiscoverySections(
    query: PortalCatalogQuery,
    portals: (PortalCatalogQuery) -> List<PortalCatalogItem>,
): List<PortalCatalogSection> {
    val effective = if (query.filter.isPersonal) query.copy(regionScope = PortalCatalogRegionScope.ALL) else query
    val scoped = portals(effective)
    val scopedHome = effective.regionScope == PortalCatalogRegionScope.SELECTED_AND_NATIONAL &&
        effective.filter == PortalCatalogFilter.ALL
    if (!scopedHome) return buildFilteredPortalSections(scoped, effective)

    val geography = buildFilteredPortalSections(
        scoped, effective.copy(favoritePortalIds = emptySet(), recentPortalIds = emptyList()),
    )
    val global = effective.copy(regionScope = PortalCatalogRegionScope.ALL)
    val personal = buildList {
        if (global.favoritePortalIds.isNotEmpty()) add(PortalCatalogFilter.FAVORITES)
        if (global.recentPortalIds.isNotEmpty()) add(PortalCatalogFilter.RECENT)
    }
    // Search shows each hit once. An out-of-region saved hit remains discoverable even when
    // typing, but a hit already in the geography (or Favorites) must not be repeated.
    val seen = if (canonicalCatalogSearch(query.searchText).isNotEmpty()) {
        scoped.mapTo(mutableSetOf()) { it.portalId }
    } else {
        null
    }
    return personal.flatMap { filter ->
        val personalQuery = global.copy(filter = filter)
        val rows = portals(personalQuery).filter { seen == null || seen.add(it.portalId) }
        buildFilteredPortalSections(rows, personalQuery)
    } + geography
}

/** These describe the site's advertised features, not a successful sign-in or completed signature. */
internal fun PortalCatalogItem.discoveryBadges(): List<PortalServiceCapability> = buildList {
    if (PortalMechanism.CERTIFICATE_ACCESS in observedMechanisms ||
        PortalServiceCapability.CERTIFICATE_ACCESS in capabilities
    ) {
        add(PortalServiceCapability.CERTIFICATE_ACCESS)
    }
    if (PortalMechanism.ELECTRONIC_SIGNATURE in observedMechanisms ||
        PortalServiceCapability.ELECTRONIC_SIGNATURE in capabilities
    ) {
        add(PortalServiceCapability.ELECTRONIC_SIGNATURE)
    }
}
