package dev.junta.firmamobile.catalog

/**
 * One latest content snapshot, owned by the serial content-flow transform.
 * Raw text and event revision are published independently by the ViewModel.
 * The repository is immutable for the lifetime of that ViewModel.
 */
internal class CatalogSectionCache(
    private val portals: (PortalCatalogQuery) -> List<PortalCatalogItem>,
) {
    private data class Key(val query: PortalCatalogQuery, val catalogVersion: Int)

    private var latest: Pair<Key, List<PortalCatalogSection>>? = null

    fun sections(query: PortalCatalogQuery, catalogVersion: Int): List<PortalCatalogSection> {
        val key = Key(query.copy(searchText = canonicalCatalogSearch(query.searchText)), catalogVersion)
        latest?.let { (cachedKey, sections) ->
            if (cachedKey == key) return sections
        }
        return catalogDiscoverySections(key.query, portals).also { latest = key to it }
    }
}
