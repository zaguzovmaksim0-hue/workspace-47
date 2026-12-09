package dev.junta.firmamobile.catalog

import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

class Wave23CatalogCacheTraceTest {
    @Test
    fun backtrackingReusesCanonicalSearchAndFilterSnapshots() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val all = PortalCatalogQuery(favoritePortalIds = setOf(fixture.ids.first()))
        val a = all.copy(searchText = "alpha")
        val b = all.copy(searchText = "beta")
        val first = cache.sections(a, 1)
        cache.sections(b, 1)
        val calls = fixture.calls
        assertSame(first, cache.sections(a.copy(searchText = " ÁLPHA "), 1))
        assertEquals(calls, fixture.calls)

        val home = cache.sections(all, 1)
        cache.sections(all.copy(filter = PortalCatalogFilter.FAVORITES), 1)
        val afterFavorite = fixture.calls
        assertSame(home, cache.sections(all, 1))
        assertEquals(afterFavorite, fixture.calls)
        assertEquals(4, cache.cachedEntryCount)
    }

    @Test
    fun personalInputsGeographyAndVersionAreIndependentKeys() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val ids = fixture.ids.take(2)
        val base = PortalCatalogQuery(
            favoritePortalIds = ids.toSet(),
            recentPortalIds = ids,
            selectedRegion = PortalRegionCode.SPAIN,
        )
        val queries = listOf(
            base,
            base.copy(favoritePortalIds = setOf(ids.first())),
            base.copy(recentPortalIds = ids.reversed()),
            base.copy(selectedRegion = PortalRegionCode.ANDALUSIA),
            base.copy(regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL),
        )
        val reference = Fixture()
        val first = cache.sections(base, 1)
        for (query in queries.drop(1)) {
            val before = fixture.calls
            assertEquals(catalogDiscoverySections(query, reference::portals), cache.sections(query, 1))
            assertTrue(fixture.calls > before)
        }
        val beforeRevisit = fixture.calls
        assertSame(first, cache.sections(base.copy(favoritePortalIds = ids.reversed().toSet()), 1))
        assertEquals(beforeRevisit, fixture.calls)
        assertEquals(5, cache.cachedEntryCount)

        fixture.renameFirst()
        reference.renameFirst()
        val expected = catalogDiscoverySections(base, reference::portals)
        val fresh = cache.sections(base, 2)
        assertEquals(expected, fresh)
        assertTrue(first != fresh)
        assertEquals(1, cache.cachedEntryCount)
        assertEquals(rowCount(fresh), cache.cachedRowCount)
        val beforeOldKey = fixture.calls
        cache.sections(queries[1], 2)
        assertTrue(fixture.calls > beforeOldKey)
        assertEquals(2, cache.cachedEntryCount)
    }

    @Test
    fun entryLimitEvictsLeastRecentlyAccessedEvenForEmptySnapshots() {
        val fixture = Fixture(emptyList())
        val cache = CatalogSectionCache(fixture::portals)
        val queries = List(7) { PortalCatalogQuery(searchText = "empty-$it") }
        queries.take(6).forEach { assertTrue(cache.sections(it, 1).isEmpty()) }
        cache.sections(queries[0], 1)
        assertEquals(6, fixture.calls)
        cache.sections(queries[6], 1)
        assertEquals(7, fixture.calls)
        cache.sections(queries[0], 1)
        assertEquals(7, fixture.calls)
        cache.sections(queries[1], 1)
        assertEquals(8, fixture.calls)
        assertEquals(6, cache.cachedEntryCount)
        assertEquals(0, cache.cachedRowCount)
    }

    @Test
    fun rowBudgetEvictsByAccessOrderAndOversizedSnapshotsDoNotDisplaceHits() {
        val fixture = Fixture(List(3001) { index ->
            val name = when {
                index < 1500 -> "alpha"
                index < 3000 -> "beta"
                else -> "gamma"
            }
            item(index, name)
        })
        val cache = CatalogSectionCache(fixture::portals)
        val alpha = PortalCatalogQuery(searchText = "alpha")
        val beta = PortalCatalogQuery(searchText = "beta")
        val gamma = PortalCatalogQuery(searchText = "gamma")
        val first = cache.sections(alpha, 1)
        cache.sections(beta, 1)
        assertEquals(3000, cache.cachedRowCount)
        assertSame(first, cache.sections(alpha, 1))
        cache.sections(gamma, 1)
        assertEquals(1501, cache.cachedRowCount)
        assertEquals(2, cache.cachedEntryCount)
        assertSame(first, cache.sections(alpha, 1))
        assertEquals(3, fixture.calls)

        repeat(2) {
            assertEquals(3001, rowCount(cache.sections(PortalCatalogQuery(), 1)))
            assertEquals(1501, cache.cachedRowCount)
            assertEquals(2, cache.cachedEntryCount)
        }
        assertSame(first, cache.sections(alpha, 1))
        assertEquals(5, fixture.calls)
        cache.sections(beta, 1)
        assertEquals(6, fixture.calls)
        assertEquals(3000, cache.cachedRowCount)
        assertEquals(2, cache.cachedEntryCount)
    }

    @Test
    fun repeatedReferencesInPersonalSectionsConsumeTheRowBudget() {
        val fixture = Fixture(List(1001) { item(it, "portal") })
        val cache = CatalogSectionCache(fixture::portals)
        val exact = PortalCatalogQuery(
            favoritePortalIds = fixture.ids.take(1000).toSet(),
            recentPortalIds = fixture.ids.take(999),
        )
        val first = cache.sections(exact, 1)
        assertEquals(3000, rowCount(first))
        assertEquals(3000, cache.cachedRowCount)
        val oversized = exact.copy(recentPortalIds = fixture.ids)
        repeat(2) {
            assertEquals(3002, rowCount(cache.sections(oversized, 1)))
            assertEquals(3000, cache.cachedRowCount)
            assertEquals(1, cache.cachedEntryCount)
        }
        assertSame(first, cache.sections(exact, 1))
        assertEquals(3, fixture.calls)
    }

    @Test
    fun seededMixedTraceMatchesUncachedOracleAndExactLruModel() {
        val random = Random(20261209)
        val fixture = Fixture()
        val reference = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val model = TraceModel()
        val history = mutableListOf<PortalCatalogQuery>()
        var query = PortalCatalogQuery()
        var version = 1
        var uncachedCalls = 0
        var hits = 0
        repeat(1200) { step ->
            when (random.nextInt(10)) {
                0 -> query = query.copy(searchText = listOf("", "alpha", "beta", " ALPHA ", "missing").random(random))
                1 -> query = query.copy(filter = quickCatalogFilters.random(random))
                2 -> query = query.copy(selectedRegion = PortalRegionCode.entries.random(random))
                3 -> query = query.copy(regionScope = PortalCatalogRegionScope.entries.random(random))
                4 -> query = query.copy(favoritePortalIds = fixture.ids.filter { random.nextBoolean() }.toSet())
                5 -> query = query.copy(recentPortalIds = fixture.ids.shuffled(random).take(random.nextInt(5)))
                6 -> {
                    version++
                    model.clear()
                    fixture.renameFirst()
                    reference.renameFirst()
                }
                7, 8 -> if (history.isNotEmpty()) query = history.random(random)
                else -> query = query.copy(searchText = canonicalCatalogSearch(query.searchText).uppercase())
            }
            history.add(query)
            val canonical = query.copy(searchText = canonicalCatalogSearch(query.searchText))
            val beforeReference = reference.calls
            val expected = catalogDiscoverySections(query, reference::portals)
            val lookupCost = reference.calls - beforeReference
            uncachedCalls += lookupCost
            val prior = model.access(canonical)
            val before = fixture.calls
            val actual = cache.sections(query, version)
            assertEquals("step $step", expected, actual)
            if (prior != null) {
                hits++
                assertSame("step $step", prior, actual)
                assertEquals("step $step", before, fixture.calls)
            } else {
                assertEquals("step $step", lookupCost, fixture.calls - before)
                model.insert(canonical, actual)
            }
            assertEquals("step $step", model.entryCount, cache.cachedEntryCount)
            assertEquals("step $step", model.rows, cache.cachedRowCount)
            assertTrue(cache.cachedEntryCount <= 6)
            assertTrue(cache.cachedRowCount <= 3000)
        }
        assertTrue(hits > 0)
        assertTrue(fixture.calls < uncachedCalls)
    }

    // Independent ordered-list oracle: index zero is LRU, the last entry is MRU.
    private class TraceModel {
        private val entries = mutableListOf<Pair<PortalCatalogQuery, List<PortalCatalogSection>>>()
        val entryCount: Int get() = entries.size
        val rows: Int get() = entries.sumOf { rowCount(it.second) }

        fun clear() = entries.clear()

        fun access(query: PortalCatalogQuery): List<PortalCatalogSection>? {
            val index = entries.indexOfFirst { it.first == query }
            if (index == -1) return null
            val entry = entries.removeAt(index)
            entries.add(entry)
            return entry.second
        }

        fun insert(query: PortalCatalogQuery, sections: List<PortalCatalogSection>) {
            val size = rowCount(sections)
            if (size > 3000) return
            while (entries.size >= 6 || rows + size > 3000) entries.removeAt(0)
            entries.add(query to sections)
        }
    }

    private class Fixture(initial: List<PortalCatalogItem> = List(8) { index ->
        item(index, if (index % 2 == 0) "alpha" else "beta", REGIONS[index % REGIONS.size])
    }) {
        private var items = initial
        val ids = initial.map { it.portalId }
        var calls = 0
            private set
        private var revision = 0
        private var index = buildIndex()

        fun renameFirst() {
            revision++
            items = items.mapIndexed { position, portal ->
                if (position == 0) portal.copy(displayName = "alpha revision $revision") else portal
            }
            index = buildIndex()
        }

        private fun buildIndex() = CatalogSearchIndex(items.map {
            CatalogSearchIndex.Row(it.portalId.value, it.regionCode.ordinal, it.displayName, listOf(it.displayName), it)
        })

        fun portals(query: PortalCatalogQuery): List<PortalCatalogItem> {
            calls++
            val rows = index.find(query.searchText, query.selectedRegion?.ordinal) { portal ->
                val inScope = query.regionScope == PortalCatalogRegionScope.ALL ||
                    portal.regionCode == PortalRegionCode.SPAIN || portal.regionCode == query.selectedRegion
                inScope && when (query.filter) {
                    PortalCatalogFilter.FAVORITES -> portal.portalId in query.favoritePortalIds
                    PortalCatalogFilter.RECENT -> portal.portalId in query.recentPortalIds
                    PortalCatalogFilter.CERTIFICATE_ACCESS -> portal.portalId.value.endsWith("0")
                    PortalCatalogFilter.ELECTRONIC_SIGNATURE -> portal.portalId.value.endsWith("1")
                    else -> true
                }
            }
            return if (query.filter == PortalCatalogFilter.RECENT) {
                rows.sortedBy { query.recentPortalIds.indexOf(it.portalId) }
            } else rows
        }
    }

    private companion object {
        val REGIONS = listOf(PortalRegionCode.SPAIN, PortalRegionCode.ANDALUSIA, PortalRegionCode.MADRID)

        fun rowCount(sections: List<PortalCatalogSection>): Int = sections.sumOf { it.items.size }

        fun item(index: Int, name: String, region: PortalRegionCode = PortalRegionCode.SPAIN) = PortalCatalogItem(
            portalId = PortalId("portal-$index"),
            profileId = null,
            displayName = "$name $index",
            organization = "",
            territory = "",
            governmentLevel = PortalGovernmentLevel.STATE,
            purpose = "",
            observedMechanisms = emptySet(),
            observedSignatureFormats = emptySet(),
            capabilities = emptySet(),
            signatureFormats = emptySet(),
            catalogStatus = PublicCatalogStatus.CATALOGED,
            inventoryStatus = PortalInventoryStatus.BROWSE_ONLY,
            limitations = "",
            supportStatus = PortalSupportStatus.BROWSE_ONLY,
            entryUrl = URI("https://portal-$index.example/"),
            isEnabled = true,
            regionCode = region,
        )
    }
}
