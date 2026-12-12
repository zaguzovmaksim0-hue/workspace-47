package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.catalog.search.CatalogTopic

/**
 * Bounded access-order snapshots, owned by the serial content-flow transform.
 * Raw text and event revision are published independently by the ViewModel.
 * Row accounting includes repeated references in different sections.
 */
internal class CatalogSectionCache(
    private val portals: (PortalCatalogQuery) -> List<PortalCatalogItem>,
) {
    private data class Key(val query: PortalCatalogQuery, val catalogVersion: Int, val topic: CatalogTopic?)
    private data class Snapshot(val result: CatalogProjection, val rows: Int)

    private val snapshots = LinkedHashMap<Key, Snapshot>(MAX_ENTRIES, 1f, true)
    private var version: Int? = null
    internal var cachedRowCount = 0
        private set
    internal val cachedEntryCount: Int get() = snapshots.size

    fun sections(query: PortalCatalogQuery, catalogVersion: Int): List<PortalCatalogSection> =
        render(query, catalogVersion, null).sections

    fun render(
        query: PortalCatalogQuery,
        catalogVersion: Int,
        discovery: CatalogDiscoveryEngine?,
        topic: CatalogTopic? = null,
    ): CatalogProjection {
        if (version != catalogVersion) {
            snapshots.clear()
            cachedRowCount = 0
            version = catalogVersion
        }

        val key = Key(query.copy(searchText = canonicalCatalogSearch(query.searchText)), catalogVersion, topic)
        snapshots[key]?.let { return it.result }

        val result = discovery?.render(key.query, key.topic)
            ?: CatalogProjection(catalogDiscoverySections(key.query, portals))
        val rows = result.sections.sumOf { it.items.size.toLong() }
        if (rows <= MAX_TOTAL_ROWS) {
            remember(key, Snapshot(result, rows.toInt()))
        }
        return result
    }

    private fun remember(key: Key, snapshot: Snapshot) {
        while (snapshots.size >= MAX_ENTRIES || cachedRowCount + snapshot.rows > MAX_TOTAL_ROWS) {
            val iterator = snapshots.entries.iterator()
            cachedRowCount -= iterator.next().value.rows
            iterator.remove()
        }
        snapshots[key] = snapshot
        cachedRowCount += snapshot.rows
    }

    private companion object {
        const val MAX_ENTRIES = 6
        const val MAX_TOTAL_ROWS = 3000
    }
}
