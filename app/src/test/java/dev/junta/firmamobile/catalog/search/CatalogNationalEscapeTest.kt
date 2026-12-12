package dev.junta.firmamobile.catalog.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.catalogDiscoverySections
import dev.junta.firmamobile.catalog.filteredBy
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.catalog.quickCatalogFilters
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CatalogNationalEscapeTest {
    private val repository = PortalCatalogRepository(
        BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
    )
    private val index = checkNotNull(repository.intentIndex(ApplicationProvider.getApplicationContext<Context>().resources))
    private val local = PortalCatalogQuery(
        searchText = "padrón",
        selectedRegion = PortalRegionCode.CATALONIA,
        regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL,
        favoritePortalIds = setOf(PortalId("madrid-sede")),
        recentPortalIds = listOf(PortalId("madrid-sede"), PortalId("age-mi-carpeta-ciudadana")),
    )

    @Test fun outOfAreaSavedCardsDoNotDoubleTheCountAndOnlyTheScopeChanges() {
        val candidates = index.find(local.searchText, local.selectedRegion?.ordinal)
        val result = checkNotNull(CatalogNationalEscape.resolve(local, candidates, index.taxonomy.copy))
        assertEquals("Ver en toda España (2)", result.label(Locale.forLanguageTag("es")))
        assertEquals("Show across Spain (2)", result.label(Locale.ENGLISH))
        var after = local
        result.expand { after = after.copy(regionScope = it) }
        assertEquals(local.copy(regionScope = PortalCatalogRegionScope.ALL), after)
        val projections = catalogDiscoverySections(after) { candidates.cards.filteredBy(it) }
        val count = projections.flatMap { it.items }.map { it.portalId }.toSet().size
        assertEquals(result.total, count)
        assertNull(CatalogNationalEscape.resolve(after, candidates, index.taxonomy.copy))
    }

    @Test fun doNotOfferFalseEscapeForPersonalViewsLocalHitsNationalHitsOrGlobalMisses() {
        for (query in listOf(
            local.copy(filter = PortalCatalogFilter.FAVORITES),
            local.copy(filter = PortalCatalogFilter.RECENT),
            local.copy(selectedRegion = PortalRegionCode.MADRID),
            local.copy(searchText = "modelo 303"),
            local.copy(searchText = "PR004B"),
            local.copy(selectedRegion = null),
        )) {
            val candidates = index.find(query.searchText, query.selectedRegion?.ordinal)
            assertNull(CatalogNationalEscape.resolve(query, candidates, index.taxonomy.copy))
        }
    }

    @Test fun seededCountsEqualTheUniqueRowsAfterWideningForAllTwentyTerritories() {
        val random = Random(60_303)
        var widenings = 0
        val names = repository.portals().map { it.displayName }
        repeat(640) { indexInTest ->
            val region = PortalRegionCode.entries[indexInTest % PortalRegionCode.entries.size]
            val query = local.copy(
                selectedRegion = region,
                filter = quickCatalogFilters.random(random),
                searchText = listOf("carne joven", "padrón", "SEPE", "registro", names.random(random)).random(random),
            )
            val ranked = index.find(query.searchText, region.ordinal)
            val applicable = ranked.cards.shuffled(random).take(random.nextInt(ranked.cards.size + 1))
            val subset = CatalogMatches(applicable, emptyMap())
            val result = CatalogNationalEscape.resolve(query, subset, index.taxonomy.copy)
            val broader = query.copy(regionScope = PortalCatalogRegionScope.ALL)
            val sections = catalogDiscoverySections(broader) { subset.cards.filteredBy(it) }
            val unique = sections.flatMap { it.items }.distinctBy { it.portalId }
            val personal = query.filter in setOf(PortalCatalogFilter.FAVORITES, PortalCatalogFilter.RECENT)
            val inArea = unique.any { it.regionCode == PortalRegionCode.SPAIN || it.regionCode == region }
            if (unique.isEmpty() || inArea || personal) {
                assertNull(result)
            } else {
                assertEquals(unique.size, checkNotNull(result).total)
                widenings++
            }
        }
        assertTrue("must exercise actual widenings", widenings > 30)
    }
}
