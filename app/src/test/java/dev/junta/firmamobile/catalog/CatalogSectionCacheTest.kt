package dev.junta.firmamobile.catalog

import java.net.URI
import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogSectionCacheTest {
    @Test
    fun equivalentQueriesReuseSectionIdentityAndNeverCallTheIndexAgain() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val base = PortalCatalogQuery(
            searchText = "sede electrónica",
            selectedRegion = PortalRegionCode.ANDALUSIA,
            regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL,
            favoritePortalIds = setOf(fixture.regional.portalId),
            recentPortalIds = listOf(fixture.other.portalId),
        )
        val expected = catalogDiscoverySections(base, fixture::portals)
        val first = cache.sections(base, VERSION)
        assertEquals(expected, first)
        assertTrue(first.isNotEmpty())
        val calls = fixture.calls
        for (variant in listOf(" SEDE ELECTRONICA ", "sede\tElectrónica", "sede\u00a0electro\u0301nica")) {
            assertSame(first, cache.sections(base.copy(searchText = variant), VERSION))
        }
        assertEquals(calls, fixture.calls)
    }

    @Test
    fun effectiveInputsAndVersionInvalidateEvenWhenOutputHappensToBeEqual() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val base = PortalCatalogQuery(selectedRegion = PortalRegionCode.SPAIN)
        val favorites = base.copy(favoritePortalIds = setOf(fixture.regional.portalId))
        val recents = favorites.copy(recentPortalIds = listOf(fixture.regional.portalId, fixture.other.portalId))
        val reordered = recents.copy(recentPortalIds = recents.recentPortalIds.reversed())
        val selected = reordered.copy(selectedRegion = PortalRegionCode.ANDALUSIA)
        val scoped = selected.copy(regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL)
        val searching = scoped.copy(searchText = "sede")
        val capability = searching.copy(filter = PortalCatalogFilter.CERTIFICATE_ACCESS)
        val signature = capability.copy(filter = PortalCatalogFilter.ELECTRONIC_SIGNATURE)
        val personal = signature.copy(filter = PortalCatalogFilter.FAVORITES)
        val cleared = personal.copy(searchText = "")
        for (query in listOf(base, favorites, recents, reordered, selected, scoped, searching, capability,
            signature, personal, cleared, base)) {
            val expected = catalogDiscoverySections(query, fixture::portals)
            val before = fixture.calls
            assertEquals(expected, cache.sections(query, VERSION))
            assertTrue(fixture.calls > before)
        }
        val before = fixture.calls
        val old = cache.sections(base, VERSION)
        assertEquals(before, fixture.calls)
        assertEquals(old, cache.sections(base, VERSION + 1))
        assertTrue(fixture.calls > before)
        val afterVersion = fixture.calls
        val reset = cache.sections(base.copy(searchText = " \t\u00a0"), VERSION + 1)
        assertSame(reset, cache.sections(base, VERSION + 1))
        assertEquals(afterVersion, fixture.calls)
    }

    @Test
    fun seededKeyboardVariantsAcrossScopesFiltersAndPersonalListsMatchUncachedResults() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val reference = Fixture()
        val random = Random(SEED)
        repeat(CASES) { case ->
            val text = listOf("", "sede electrónica", "vida laboral", "SEDE.DGT.GOB.ES.", "sin coincidencia")
                .random(random)
            val query = PortalCatalogQuery(
                searchText = text,
                selectedRegion = PortalRegionCode.entries.random(random),
                filter = quickCatalogFilters.random(random),
                regionScope = PortalCatalogRegionScope.entries.random(random),
                favoritePortalIds = fixture.ids.filter { random.nextBoolean() }.toSet(),
                recentPortalIds = fixture.ids.shuffled(random).take(random.nextInt(fixture.ids.size + 1)),
            )
            val first = cache.sections(query, VERSION)
            assertEquals(catalogDiscoverySections(query, reference::portals), first)
            val calls = fixture.calls
            repeat(VARIANTS) {
                val variant = keyboardVariant(text, random)
                val changed = query.copy(searchText = variant)
                assertEquals("case $case / $variant", first, catalogDiscoverySections(changed, reference::portals))
                assertSame(first, cache.sections(changed, VERSION))
                assertEquals(calls, fixture.calls)
            }
        }
    }

    @Test
    fun addressCacheDoesNotFoldDiacriticsIntoBundledHosts() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val query = PortalCatalogQuery(searchText = "SEDE.DGT.GOB.ES.")
        val ascii = cache.sections(query, VERSION)
        assertTrue(ascii.isNotEmpty())
        val calls = fixture.calls
        assertSame(ascii, cache.sections(query.copy(searchText = "https://sede.dgt.gob.es/path"), VERSION))
        assertEquals(calls, fixture.calls)
        val accented = cache.sections(query.copy(searchText = "SÉDE.DGT.GOB.ES."), VERSION)
        assertEquals(catalogDiscoverySections(query.copy(searchText = "SÉDE.DGT.GOB.ES."), fixture::portals), accented)
        assertTrue(ascii != accented)
        assertSame(accented, cache.sections(query.copy(searchText = "se\u0301de.dgt.gob.es"), VERSION))
        assertEquals(ascii, cache.sections(query, VERSION))
    }

    @Test
    fun schemeLessAddressVariantsReuseHostSectionsWithoutReplayingSuffixes() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val base = PortalCatalogQuery(searchText = "sede.dgt.gob.es")
        val first = cache.sections(base, VERSION)
        assertTrue(first.isNotEmpty())
        val calls = fixture.calls
        for (variant in listOf(
            " sede.dgt.gob.es/ ", "SEDE.DGT.GOB.ES./path?foo=1",
            "sede.dgt.gob.es:443/path#frag", "sede.dgt.gob.es?next=https://other.example/",
            "sede.dgt.gob.es#top", "https://sede.dgt.gob.es/path",
        )) {
            val query = base.copy(searchText = variant)
            assertSame(first, cache.sections(query, VERSION))
            assertEquals(calls, fixture.calls)
            assertEquals(first, catalogDiscoverySections(query, Fixture()::portals))
        }
        val invalid = base.copy(searchText = "séde.dgt.gob.es:443/path")
        val rejected = cache.sections(invalid, VERSION)
        assertTrue(rejected != first)
        assertSame(rejected, cache.sections(base.copy(searchText = "sede.dgt.gob.es:65536/"), VERSION))
        assertEquals(first, cache.sections(base, VERSION))
    }

    @Test
    fun malformedPastedAddressesDoNotReuseValidHostSections() {
        val fixture = Fixture()
        val cache = CatalogSectionCache(fixture::portals)
        val base = PortalCatalogQuery(searchText = "sede.dgt.gob.es")
        val valid = cache.sections(base, VERSION)
        assertTrue(valid.isNotEmpty())
        val invalid = listOf(
            "sede.dgt.gob.es:0/path", "https://sede.dgt.gob.es:0/path",
            "sede.dgt.gob.es/bad path", "https://sede.dgt.gob.es/bad path",
            "sede.dgt.gob.es?q=bad\tpath", "sede.dgt.gob.es#bad\u00a0path",
        )
        val rejected = cache.sections(base.copy(searchText = invalid.first()), VERSION)
        assertTrue(rejected != valid)
        val calls = fixture.calls
        for (address in invalid) {
            val query = base.copy(searchText = address)
            assertEquals(address, "https://", canonicalCatalogSearch(address))
            assertEquals(address, catalogDiscoverySections(query, Fixture()::portals), rejected)
            assertSame(rejected, cache.sections(query, VERSION))
            assertEquals(calls, fixture.calls)
        }
        assertEquals(valid, cache.sections(base.copy(searchText = "  sede.dgt.gob.es:1/path  "), VERSION))
        val text = base.copy(searchText = "  SEDE\tELECTRÓNICA  ")
        assertEquals(catalogDiscoverySections(text, Fixture()::portals), cache.sections(text, VERSION))
    }

    private fun keyboardVariant(text: String, random: Random): String {
        val words = text.split(' ').map { word ->
            val spelling = if (random.nextBoolean()) normalizeCatalogSearch(word)
                else Normalizer.normalize(word, Normalizer.Form.NFD)
            if (random.nextBoolean()) spelling.uppercase(Locale.ROOT) else spelling
        }
        return words.joinToString(listOf("  ", "\t", "\u00a0").random(random), " ", " ")
    }

    private class Fixture {
        val regional = item("regional", "Sede electrónica Andalucía", PortalRegionCode.ANDALUSIA)
        val other = item("other", "Sede electrónica Madrid", PortalRegionCode.MADRID)
        private val national = item("dgt-sede", "Sede electrónica DGT", PortalRegionCode.SPAIN)
        private val importass = item("tgss-importass", "Importass", PortalRegionCode.SPAIN)
        private val items = listOf(regional, other, national, importass)
        val ids = items.map { it.portalId }
        var calls = 0
            private set

        private val index = CatalogSearchIndex(items.map { item ->
            CatalogSearchIndex.Row(
                item.portalId.value, item.regionCode.ordinal, item.displayName,
                listOf(item.displayName), item,
            )
        })

        fun portals(query: PortalCatalogQuery): List<PortalCatalogItem> {
            calls++
            val rows = index.find(query.searchText, query.selectedRegion?.ordinal) { item ->
                val inScope = query.regionScope == PortalCatalogRegionScope.ALL ||
                    item.regionCode == PortalRegionCode.SPAIN || item.regionCode == query.selectedRegion
                inScope && when (query.filter) {
                    PortalCatalogFilter.FAVORITES -> item.portalId in query.favoritePortalIds
                    PortalCatalogFilter.RECENT -> item.portalId in query.recentPortalIds
                    PortalCatalogFilter.CERTIFICATE_ACCESS -> item == regional || item == national
                    PortalCatalogFilter.ELECTRONIC_SIGNATURE -> item == other
                    else -> true
                }
            }
            return if (query.filter == PortalCatalogFilter.RECENT) {
                rows.sortedBy { query.recentPortalIds.indexOf(it.portalId) }
            } else rows
        }

        private fun item(id: String, name: String, region: PortalRegionCode) = PortalCatalogItem(
            portalId = PortalId(id),
            profileId = null,
            displayName = name,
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
            entryUrl = URI(if (id == "dgt-sede") "https://sede.dgt.gob.es/" else "https://$id.example/"),
            isEnabled = true,
            regionCode = region,
        )
    }

    private companion object {
        const val VERSION = 1
        const val SEED = 20261209
        const val CASES = 96
        const val VARIANTS = 8
    }
}
