package dev.junta.firmamobile.catalog.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogDiscoveryEngine
import dev.junta.firmamobile.catalog.CatalogDiscoveryPresentation
import dev.junta.firmamobile.catalog.CatalogSectionCache
import dev.junta.firmamobile.catalog.CatalogEmptyAction
import dev.junta.firmamobile.catalog.CatalogEmptyActions
import dev.junta.firmamobile.catalog.CatalogFilterPresentation
import dev.junta.firmamobile.catalog.CatalogViewportState
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.catalog.quickCatalogFilters
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class CatalogLifeEventProjectionTest {
    private val repository = PortalCatalogRepository(
        BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
    )
    private val index = checkNotNull(repository.intentIndex(ApplicationProvider.getApplicationContext<Context>().resources))
    private val engine = CatalogDiscoveryEngine(index)
    private val cache = CatalogSectionCache(repository::portals)

    @Test fun changingOnlyTheTopicChangesTheCacheKeyAndDoesNotCaptureOldCallbacks() {
        val query = PortalCatalogQuery("Modelo 303")
        val all = cache.render(query, 2, engine)
        val tax = cache.render(query, 2, engine, CatalogTopic.TAXES)
        val work = cache.render(query, 2, engine, CatalogTopic.WORK)
        assertEquals(3, cache.cachedEntryCount)
        assertEquals(1, tax.sections.single().items.size)
        assertTrue(work.sections.isEmpty())
        assertTrue(checkNotNull(work.intent).reasons.isEmpty())
        assertSame(all, cache.render(query, 2, engine))
        assertSame(tax, cache.render(query.copy(searchText = " modelo 303 "), 2, engine, CatalogTopic.TAXES))

        val first = mutableListOf<CatalogTopic?>()
        val second = mutableListOf<CatalogTopic?>()
        val old = checkNotNull(tax.bindTopics { first.add(it) }.intent?.topics)
        val current = checkNotNull(tax.bindTopics { second.add(it) }.intent?.topics)
        old.onSelect(null)
        current.onSelect(CatalogTopic.HOUSING)
        assertEquals(listOf(null), first)
        assertEquals(listOf(CatalogTopic.HOUSING), second)
        assertNull(tax.intent?.topics)
        assertNull(CatalogSectionCache(repository::portals).render(query, 2, null).bindTopics {}.intent)
    }

    @Test fun nationwideCountUsesOnlyResultsForTheCurrentTopic() {
        val query = PortalCatalogQuery(
            "padrón", selectedRegion = PortalRegionCode.CATALONIA,
            regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL,
            favoritePortalIds = setOf(PortalId("madrid-sede")),
        )
        val local = engine.render(query, CatalogTopic.RESIDENCY)
        assertEquals(2, local.intent?.national?.total)
        assertNull(engine.render(query, CatalogTopic.WORK).intent?.national)
        val signing = query.copy(filter = PortalCatalogFilter.ELECTRONIC_SIGNATURE)
        assertEquals(1, engine.render(signing, CatalogTopic.RESIDENCY).intent?.national?.total)
        assertNull(engine.render(signing, CatalogTopic.DRIVING).intent?.national)
    }

    @Test fun clearingOnlyTheQueryIsDifferentFromShowingAllPortals() {
        val active = engine.render(PortalCatalogQuery("modelo 303"), CatalogTopic.WORK)
        val events = mutableListOf<String>()
        val projection = active.bindTopics { if (it == null) events.add("topic") }
        val state = PortalCatalogUiState(intent = projection.intent)
        val presentation = CatalogFilterPresentation.from(state)
        val actions = CatalogEmptyActions({ events.add("query") }, { events.add("filters") })
        presentation.applyEmptyAction(CatalogEmptyAction.CLEAR_SEARCH, actions)
        assertEquals(listOf("query"), events)
        events.clear()
        presentation.applyEmptyAction(CatalogEmptyAction.CLEAR_FILTERS, actions)
        assertEquals(listOf("topic", "filters"), events)
        events.clear()
        presentation.applyEmptyAction(CatalogEmptyAction.SHOW_ALL, actions)
        assertEquals(listOf("topic", "filters", "query"), events)
        assertNull(CatalogFilterPresentation.from(state.copy(catalogLoading = true)).topics)
    }

    @Test fun staleScrollOrCollapsedSectionsAreNotRestoredIntoAnotherTopic() {
        val viewport = CatalogViewportState()
        val original = CatalogViewportState.Context(
            "", PortalCatalogFilter.ALL, PortalCatalogRegionScope.ALL, PortalRegionCode.CATALONIA,
        )
        val first = viewport.begin(original)
        viewport.record(first, CatalogViewportState.Anchor("section-NATIONAL", 7), setOf("NATIONAL"))
        assertNull(viewport.begin(original.copy(topic = CatalogTopic.WORK)).restore)
        assertNull(viewport.begin(original).restore)
    }

    @Test fun seededTopicViewsPreserveTheExistingOrderWithoutDuplicatingCardsOrChangingHome() {
        val random = Random(47_560)
        val all = repository.portalIds.toList()
        val titles = listOf("", "", "sede", "modelo 303", "padrón", "vida labroal", "PR004A", "catastro")
        repeat(720) { iteration ->
            val selection = CatalogDiscoveryPresentation(
                quickCatalogFilters.random(random), PortalCatalogRegionScope.entries.random(random),
                CatalogTopic.entries.random(random),
            )
            val query = PortalCatalogQuery(
                searchText = titles.random(random), filter = selection.filter, regionScope = selection.regionScope,
                favoritePortalIds = all.shuffled(random).take(12).toSet(),
                recentPortalIds = all.shuffled(random).take(10),
                selectedRegion = PortalRegionCode.entries[iteration % PortalRegionCode.entries.size],
            )
            val original = cache.render(query, 2, engine)
            val originalOrder = original.sections.flatMap { it.items }
            val allowed = index.taxonomy.topics.getValue(checkNotNull(selection.topic))
            val expected = originalOrder.filter { it.portalId in allowed }.distinctBy { it.portalId }
            val filtered = cache.render(query, 2, engine, selection.topic)
            val actual = filtered.sections.flatMap { it.items }
            assertEquals(expected, actual)
            assertTrue(filtered.sections.none { it.items.isEmpty() })
            actual.zip(expected).forEach { (card, existing) -> assertSame(existing, card) }
            assertSame(original, cache.render(query, 2, engine))
            assertTrue(cache.cachedEntryCount <= 6 && cache.cachedRowCount <= 3000)
        }
    }
}
