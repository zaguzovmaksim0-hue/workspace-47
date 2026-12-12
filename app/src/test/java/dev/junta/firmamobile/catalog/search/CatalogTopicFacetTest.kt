package dev.junta.firmamobile.catalog.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalMechanism
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.catalogDiscoverySections
import dev.junta.firmamobile.catalog.filteredBy
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.catalog.quickCatalogFilters
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CatalogTopicFacetTest {
    private val repository = PortalCatalogRepository(
        BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
    )
    private val index = checkNotNull(repository.intentIndex(ApplicationProvider.getApplicationContext<Context>().resources))

    @Test fun theSixTopicsIncludeRealAuthoritiesAndNeverCreateNewCards() {
        val all = index.find("", null)
        val samples = mapOf(
            CatalogTopic.TAXES to "aeat-sede",
            CatalogTopic.WORK to "age-sepe-sede-directa",
            CatalogTopic.DRIVING to "dgt-sede",
            CatalogTopic.RESIDENCY to "age-ministerio-de-inclusion-seguridad-social-y-migraciones",
            CatalogTopic.HOUSING to "age-direccion-general-del-catastro",
            CatalogTopic.GENERAL to "age-mi-carpeta-ciudadana",
        )
        val found = mutableSetOf<PortalId>()
        for ((topic, id) in samples) {
            val facet = CatalogTopicFacet(index.taxonomy, topic)
            val cards = facet.applyTo(all).cards
            assertTrue(id, cards.any { it.portalId.value == id })
            assertEquals(null, facet.toggled(topic))
            assertEquals(cards, all.cards.filter { it in cards })
            found.addAll(cards.map { it.portalId })
        }
        assertEquals(repository.portalIds, found)
        assertSame(all, CatalogTopicFacet(index.taxonomy).applyTo(all))
        val vat = index.find("modelo 303", null)
        assertTrue(CatalogTopicFacet(index.taxonomy, CatalogTopic.WORK).applyTo(vat).reasons.isEmpty())
        val work = index.find("autónomos", null)
        for (topic in listOf(CatalogTopic.TAXES, CatalogTopic.WORK)) {
            assertEquals(work.cards, CatalogTopicFacet(index.taxonomy, topic).applyTo(work).cards)
        }
    }

    @Test fun seededFacetComposesWithCollectionsCapabilitiesAndTerritoriesWithoutReordering() {
        val random = Random(47_120)
        val all = repository.portals().map { it.portalId }
        repeat(768) { step ->
            val territory = PortalRegionCode.entries[step % PortalRegionCode.entries.size]
            val filter = quickCatalogFilters.random(random)
            val topic = CatalogTopic.entries.random(random)
            val query = PortalCatalogQuery(
                searchText = listOf("", "", "sede", "padrón", "modelo 303", "cádiz", "vida labroal").random(random),
                selectedRegion = territory, regionScope = PortalCatalogRegionScope.entries.random(random),
                filter = filter, favoritePortalIds = all.shuffled(random).take(20).toSet(),
                recentPortalIds = all.shuffled(random).take(8),
            )
            val original = index.find(query.searchText, territory.ordinal)
            val narrowed = CatalogTopicFacet(index.taxonomy, topic).applyTo(original)
            val sections = catalogDiscoverySections(query) { request -> narrowed.cards.filteredBy(request) }
            val actual = sections.flatMap { it.items }.map { it.portalId }
            val members = index.taxonomy.topics.getValue(topic)
            val expected = original.cards.filter { item ->
                val local = query.regionScope == PortalCatalogRegionScope.ALL ||
                    item.regionCode == territory || item.regionCode == PortalRegionCode.SPAIN
                item.portalId in members && when (filter) {
                    PortalCatalogFilter.RECENT -> item.portalId in query.recentPortalIds
                    PortalCatalogFilter.FAVORITES -> item.portalId in query.favoritePortalIds
                    PortalCatalogFilter.CERTIFICATE_ACCESS -> local &&
                        PortalMechanism.CERTIFICATE_ACCESS in item.observedMechanisms
                    PortalCatalogFilter.ELECTRONIC_SIGNATURE -> local &&
                        PortalMechanism.ELECTRONIC_SIGNATURE in item.observedMechanisms
                    else -> local || item.portalId in query.favoritePortalIds || item.portalId in query.recentPortalIds
                }
            }.map { it.portalId }
            when (filter) {
                PortalCatalogFilter.RECENT -> assertEquals(query.recentPortalIds.filter { it in expected }, actual)
                PortalCatalogFilter.ALL -> assertEquals(expected.toSet(), actual.toSet())
                else -> assertEquals(expected, actual)
            }
            if (query.searchText.isNotBlank()) assertEquals(actual.distinct(), actual)
            assertEquals(original.reasons.keys.intersect(members), narrowed.reasons.keys)
            assertSame(original, CatalogTopicFacet(index.taxonomy).applyTo(original))
        }
    }
}
