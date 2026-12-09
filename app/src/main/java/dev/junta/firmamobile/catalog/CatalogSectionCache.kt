package dev.junta.firmamobile.catalog

/**
 * Bounded access-order snapshots, owned by the serial content-flow transform.
 * Raw text and event revision are published independently by the ViewModel.
 * Row accounting includes repeated references in different sections.
 */
internal class CatalogSectionCache(
    private val portals: (PortalCatalogQuery) -> List<PortalCatalogItem>,
) {
    private data class Key(val query: PortalCatalogQuery, val catalogVersion: Int)
    private data class Snapshot(val sections: List<PortalCatalogSection>, val rows: Int)

    private val snapshots = LinkedHashMap<Key, Snapshot>(MAX_ENTRIES, 1f, true)
    private var version: Int? = null
    internal var cachedRowCount = 0
        private set
    internal val cachedEntryCount: Int get() = snapshots.size

    fun sections(query: PortalCatalogQuery, catalogVersion: Int): List<PortalCatalogSection> {
        if (version != catalogVersion) {
            snapshots.clear()
            cachedRowCount = 0
            version = catalogVersion
        }

        val key = Key(query.copy(searchText = canonicalCatalogSearch(query.searchText)), catalogVersion)
        snapshots[key]?.let { return it.sections }

        val sections = catalogDiscoverySections(key.query, portals)
        val rows = sections.sumOf { it.items.size.toLong() }
        if (rows <= MAX_TOTAL_ROWS) {
            remember(key, Snapshot(sections, rows.toInt()))
        }
        return sections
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
