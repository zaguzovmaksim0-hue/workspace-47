package dev.junta.firmamobile.catalog

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.SiteProfileRegistry
import java.text.Normalizer
import java.util.Locale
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
class CatalogMultilingualSearchPropertyTest {
    private val profiles = BuiltInSiteProfiles.catalog
    private val repository = PortalCatalogRepository(
        SiteProfileRegistry(profiles, BuildTrustPolicy.RELEASE), profiles, loadBundledPublicPortalCatalog(),
    )

    @Test fun keyboardSpellingsFindActualBalearicRecordsWithoutChangingTheirDisplay() {
        val queries = mapOf(
            "sollicitud generica" to "menorca-sede-electronica",
            "d'Eivissa" to "eivissa-sede-electronica",
        )
        for ((query, id) in queries) {
            val selected = search(query).single { it.portalId.value == id }
            assertEquals(repository.portals().single { it.portalId.value == id }, selected)
        }
        assertTrue(search("Canary Islands").any { it.regionCode == PortalRegionCode.CANARY_ISLANDS })
        assertTrue(search("AGE").any { it.regionCode == PortalRegionCode.SPAIN })
    }

    @Test fun catalanPunctuationVariantsReturnTheSameOrderedPortalIds() {
        val random = Random(94172)
        val spellings = listOf(
            listOf("sol·licitud genèrica", "sollicitud generica", "soŀlicitud genèrica"),
            listOf("d’Eivissa", "d'Eivissa"),
        )
        for (variants in spellings) {
            val official = search(variants.first()).map { it.portalId }
            assertTrue(official.isNotEmpty())
            repeat(24) {
                val candidate = normalizedSpelling(variants.random(random), random)
                assertEquals(candidate, official, search(candidate).map { it.portalId })
            }
        }
    }

    @Test fun everyDisplayedTerritoryLabelFindsAllItsBundledRecordsInAllFiveLanguages() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val byRegion = repository.portals().groupBy { it.regionCode }
        val random = Random(94019)
        for (language in listOf("es", "ca", "eu", "gl", "en").shuffled(random)) {
            val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val resources = context.createConfigurationContext(config).resources
            for (region in PortalRegionCode.entries.shuffled(random)) {
                val name = "region_" + region.name.lowercase(Locale.ROOT)
                val label = resources.getString(resources.getIdentifier(name, "string", context.packageName))
                val candidate = normalizedSpelling(label, random)
                val results = search(candidate).map { it.portalId }.toSet()
                val expected = byRegion.getValue(region).map { it.portalId }
                assertTrue("$language/$label: ${expected - results}", results.containsAll(expected))
            }
        }
    }

    @Test fun isolatedRegionAliasesHaveExactMembershipAndProvincePrecision() {
        val regions = listOf(
            PortalRegionCode.ANDALUSIA, PortalRegionCode.GALICIA, PortalRegionCode.CANARY_ISLANDS,
            PortalRegionCode.BALEARIC_ISLANDS, PortalRegionCode.BASQUE_COUNTRY,
        )
        val rows = regions.flatMap { region ->
            (1..2).map { index ->
                val id = "${region.name}-$index"
                val extra = if (region == PortalRegionCode.ANDALUSIA && index == 1) listOf("Cádiz") else emptyList()
                CatalogSearchIndex.Row(id, region.ordinal + 1, id, PortalRegionResolver.searchNames(region) + extra, id)
            }
        }
        val index = CatalogSearchIndex(rows)
        assertEquals(listOf("ANDALUSIA-1"), index.find("Cádiz", null))
        assertEquals(PortalRegionCode.ANDALUSIA, PortalRegionResolver.resolve(RegionAddress("ES", "Cádiz", null, null)))
        val random = Random(903)
        regions.shuffled(random).forEach { region ->
            val expected = rows.filter { it.region == region.ordinal + 1 }.map { it.id }.toSet()
            PortalRegionResolver.searchNames(region).forEach { alias ->
                assertEquals(region, PortalRegionResolver.resolve(RegionAddress("ES", alias, null, null)))
                repeat(4) {
                    assertEquals(alias, expected, index.find(normalizedSpelling(alias, random), null).toSet())
                }
            }
        }
    }

    private fun search(text: String) = repository.portals(PortalCatalogQuery(searchText = text))

    private fun normalizedSpelling(value: String, random: Random): String {
        val cased = if (random.nextBoolean()) value.uppercase(Locale.ROOT) else value
        return if (random.nextBoolean()) Normalizer.normalize(cased, Normalizer.Form.NFD) else cased
    }
}
