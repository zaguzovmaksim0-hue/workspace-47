package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CatalogRegionQuickFilterPropertyTest {
    @Test fun randomizedListsPreserveScopeRankingPersonalRowsAndSearchAcrossAllTerritories() {
        val random = Random(0xCA7A110)
        val bundle = loadBundledPublicPortalCatalog()
        repeat(60) { iteration ->
            val region = PortalRegionCode.entries[iteration % PortalRegionCode.entries.size]
            val entries = bundle.entries.shuffled(random).take(random.nextInt(0, 22)).map {
                it.copy(profileId = null, regionCode = PortalRegionCode.entries.random(random))
            }
            val repo = PortalCatalogRepository(BuiltInSiteProfiles.qaRegistry, BuiltInSiteProfiles.catalog, bundle.copy(entries = entries))
            val ids = entries.map { it.portalId }
            val base = PortalCatalogQuery(
                selectedRegion = region,
                favoritePortalIds = ids.filter { random.nextBoolean() }.toSet(),
                recentPortalIds = ids.shuffled(random).take(8),
            )
            for (filter in quickCatalogFilters) for (scope in PortalCatalogRegionScope.entries) {
                for (text in listOf("", "sede", "no-such-portal")) {
                    checkProjection(repo, base.copy(filter = filter, regionScope = scope, searchText = text), region)
                }
            }
        }
    }

    private fun checkProjection(repo: PortalCatalogRepository, query: PortalCatalogQuery, region: PortalRegionCode) {
        val sections = catalogDiscoverySections(query) { request ->
            assertEquals(query.searchText, request.searchText)
            assertEquals(query.selectedRegion, request.selectedRegion)
            repo.portals(request)
        }
        val all = query.copy(regionScope = PortalCatalogRegionScope.ALL)
        val matching = repo.portals(all)
        val scoped = if (query.regionScope == PortalCatalogRegionScope.ALL || query.filter.isPersonal) matching else {
            matching.filter { it.regionCode == region || it.regionCode == PortalRegionCode.SPAIN }
        }
        if (query.filter != PortalCatalogFilter.ALL) {
            assertEquals(scoped, sections.flatMap { it.items })
            assertTrue(sections.size <= 1)
        } else {
            val geo = sections.filterNot { it.kind in personalKinds }.flatMap { it.items }
            assertEquals(scoped.map { it.portalId }.toSet(), geo.map { it.portalId }.toSet())
            assertEquals(scoped.size, geo.size)
            val searching = query.searchText.isNotBlank()
            val seen = geo.mapTo(mutableSetOf()) { it.portalId }
            for ((filter, kind) in personalKindsByFilter) {
                val expected = when {
                    !searching -> repo.portals(all.copy(filter = filter))
                    query.regionScope == PortalCatalogRegionScope.ALL -> emptyList()
                    else -> repo.portals(all.copy(filter = filter)).filter { seen.add(it.portalId) }
                }
                assertEquals(expected, sections.filter { it.kind == kind }.flatMap { it.items })
            }
            if (searching) {
                val ids = sections.flatMap { it.items }.map { it.portalId }
                assertEquals(ids.distinct(), ids)
            }
        }
    }

    private val personalKindsByFilter = mapOf(
        PortalCatalogFilter.FAVORITES to PortalCatalogSectionKind.FAVORITES,
        PortalCatalogFilter.RECENT to PortalCatalogSectionKind.RECENT,
    )
    private val personalKinds = personalKindsByFilter.values.toSet()
}
