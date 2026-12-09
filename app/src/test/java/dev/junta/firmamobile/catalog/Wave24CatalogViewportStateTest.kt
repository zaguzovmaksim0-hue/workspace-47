package dev.junta.firmamobile.catalog

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Wave24CatalogViewportStateTest {
    private val context = CatalogViewportState.Context(
        "", PortalCatalogFilter.ALL, PortalCatalogRegionScope.ALL, PortalRegionCode.SPAIN,
    )

    @Test
    fun seededAnchorResolutionSurvivesCollectionMutations() {
        val random = Random(2405)
        repeat(500) {
            val original = List(random.nextInt(1, 80)) { "portal-$it" }
            val anchor = CatalogViewportState.Anchor(original.random(random), random.nextInt(0, 150))
            val keys = (original.filter { random.nextBoolean() } +
                List(random.nextInt(0, 20)) { "recent-$it" }).shuffled(random)
            val expected = keys.indexOf(anchor.key)
            assertEquals(
                if (expected < 0) CatalogViewportState.Position(0, 0)
                else CatalogViewportState.Position(expected, anchor.offset),
                anchor.resolve(keys),
            )
        }
    }

    @Test
    fun restoreIsConsumedOnceAndOldSessionsCannotOverwriteNewOnes() {
        val store = CatalogViewportState()
        val anchor = CatalogViewportState.Anchor("portal-REGION-ES-AN-a", 42)
        val expanded = setOf("REGION-ES-AN")
        val first = store.begin(context)
        store.record(first, anchor, expanded)
        val restored = store.begin(context)
        assertEquals(CatalogViewportState.Snapshot(anchor, expanded), restored.restore)
        assertNull(store.peek(context))
        store.record(first, anchor, expanded)
        assertNull(store.begin(context).restore)
    }

    @Test
    fun incompatibleContextsDiscardAnchorAndExpansionEvenWhenReturningToOldQuery() {
        val contexts = listOf(
            context.copy(query = "cita"),
            context.copy(filter = PortalCatalogFilter.FAVORITES),
            context.copy(regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL),
            context.copy(selectedRegion = PortalRegionCode.ANDALUSIA),
        )
        contexts.forEach { changed ->
            val store = CatalogViewportState()
            val first = store.begin(context)
            store.record(first, CatalogViewportState.Anchor("section-NATIONAL", 12), setOf("NATIONAL"))
            assertNull(store.peek(changed))
            assertNull(store.begin(changed).restore)
            assertNull(store.begin(context).restore)
        }
    }
}
