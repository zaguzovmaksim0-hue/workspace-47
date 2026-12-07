package dev.junta.firmamobile.catalog

import android.content.Context
import android.content.res.Configuration
import android.location.Location
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SpainRegionResolverAndPrefsPropertyTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun everyTerritoryRecognizesItsOwnFiveLocalizedLabelsAndNormalizedSpellings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val random = Random(470501)
        assertEquals(19, PortalRegionCode.selectableRegions.size)
        for (locale in listOf("es", "ca", "eu", "gl", "en")) {
            val config = Configuration(context.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(locale))
            }
            val resources = context.createConfigurationContext(config).resources
            for (region in PortalRegionCode.selectableRegions) {
                val key = "region_" + region.name.lowercase(Locale.ROOT)
                val label = resources.getString(resources.getIdentifier(key, "string", context.packageName))
                repeat(5) {
                    val candidate = if (random.nextBoolean()) label else
                        Normalizer.normalize(label.uppercase(Locale.ROOT), Normalizer.Form.NFD)
                    val parts = MutableList<String?>(3) { null }.apply { set(random.nextInt(size), candidate) }
                    val address = RegionAddress("es", parts[0], parts[1], parts[2])
                    assertEquals("$locale/$label", region, PortalRegionResolver.resolve(address))
                    assertNull(PortalRegionResolver.resolve(address.copy(countryCode = "PT")))
                }
            }
        }
    }

    @Test fun bilingualNamesAndCapitalFallbackMustReferToOneTerritory() {
        val fixtures = mapOf(
            "Araba / Álava" to PortalRegionCode.BASQUE_COUNTRY,
            "Vitoria-Gasteiz" to PortalRegionCode.BASQUE_COUNTRY,
            "Pamplona/Iruña" to PortalRegionCode.NAVARRE,
            "Illes Balears" to PortalRegionCode.BALEARIC_ISLANDS,
            "Las Palmas de Gran Canaria" to PortalRegionCode.CANARY_ISLANDS,
            "Santa Cruz de Tenerife" to PortalRegionCode.CANARY_ISLANDS,
            "Santiago de Compostela" to PortalRegionCode.GALICIA,
            "Mérida" to PortalRegionCode.EXTREMADURA,
        )
        for ((locality, code) in fixtures) {
            assertEquals(code, PortalRegionResolver.resolve(RegionAddress("ES", null, null, locality)))
        }
        for (ambiguous in listOf("Mérida / Madrid", "Provincia desconocida", "La Palma", "Madrid / otro")) {
            assertNull(PortalRegionResolver.resolve(RegionAddress("ES", null, null, ambiguous)))
        }
    }

    @Test fun geocoderCannotPickBetweenConflictingRegionsOrConsumeBeyondRequestedResultCount() = runTest {
        val spanish = { name: String -> RegionAddress("ES", name, null, null) }
        val candidates = listOf(spanish("Aragón"), spanish("Catalunya"))
        val random = Random(87519)
        repeat(24) {
            val detector = detector { candidates.shuffled(random) }
            assertEquals(RegionDetectionFailureReason.REGION_UNRESOLVED, detector.diagnose().failureReason)
        }
        val tooLate = detector { List(3) { spanish("?") } + spanish("Navarra") }
        assertEquals(RegionDetectionResult.Unavailable, tooLate.detect())
        val unavailable = detector { throw SecurityException() }.diagnose()
        assertEquals(RegionDetectionFailureReason.GEOCODER_ERROR, unavailable.failureReason)
    }

    @Test fun expiredLegacyBudgetDoesNotStartNativeWork() = runTest {
        var ran = false
        assertTrue(runCatching { blockingRegionGeocoding(0) { ran = true } }.exceptionOrNull() is IOException)
        assertFalse(ran)
    }

    @Test fun corruptPreferenceTypesAreIndependentAndRepairIsIdempotent() = runTest {
        val data = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(folder.root, "prefs.preferences_pb")
        }
        val store = PreferencesCatalogPreferencesStore(data)
        val valid = setOf(PortalId("national"))
        data.edit {
            it[intPreferencesKey("selected_region")] = 17
            it[stringPreferencesKey("selected_region_source")] = "LOCATION"
            it[stringPreferencesKey("favorite_portal_ids")] = "national"
            it[stringPreferencesKey("recent_portal_ids")] = "national|national|missing"
        }
        val expected = CatalogPreferences(recentPortalIds = valid.toList())
        assertEquals(expected, store.preferences(valid).first())
        repeat(2) { store.sanitize(valid); assertEquals(expected, store.preferences(valid).first()) }
        store.toggleFavorite(valid.single())
        assertEquals(valid, store.preferences(valid).first().favoritePortalIds)
    }

    @Test fun favoriteAndRecentReadsAndWritesRespectCardinalityAndOrder() = runTest {
        val data = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(folder.root, "caps.preferences_pb")
        }
        val store = PreferencesCatalogPreferencesStore(data)
        val ids = (0..299).map { PortalId("site-$it") }.shuffled(Random(90051))
        val valid = ids.toSet()
        data.edit {
            it[stringSetPreferencesKey("favorite_portal_ids")] = ids.mapTo(linkedSetOf(), PortalId::value)
            it[stringPreferencesKey("recent_portal_ids")] = ids.joinToString("|") { id -> id.value }
        }
        val result = store.preferences(valid).first()
        assertEquals(256, result.favoritePortalIds.size)
        assertEquals(ids.take(8), result.recentPortalIds)
        store.sanitize(valid)
        store.toggleFavorite(ids.first { it !in result.favoritePortalIds })
        assertEquals(result.favoritePortalIds, store.preferences(valid).first().favoritePortalIds)
        store.recordRecent(ids.last())
        assertEquals(listOf(ids.last()) + ids.take(7), store.preferences(valid).first().recentPortalIds)
    }

    @Test fun malformedOrDuplicateCatalogIsNeverPartiallyAcceptedButValidUnicodeSurvives() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val json = context.resources.openRawResource(R.raw.public_portal_catalog_v1)
            .bufferedReader().use { it.readText() }
        val field = Regex("""("displayName"\s*:\s*")[^"]*""")
        fun withLabel(label: String): String {
            val match = checkNotNull(field.find(json))
            return json.replaceRange(match.range, match.groupValues[1] + label)
        }
        val scalar = String(Character.toChars(0x1F4C4))
        assertEquals(scalar, PublicPortalCatalogParser.parse(withLabel(scalar)).entries.first().displayName)
        val slash = 92.toChar().toString()
        val escaped = withLabel(slash + "uD83D" + slash + "uDCC4")
        assertEquals(scalar, PublicPortalCatalogParser.parse(escaped).entries.first().displayName)
        listOf("uD800", "uDC01", "u０041").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                PublicPortalCatalogParser.parse(withLabel(slash + invalid))
            }
        }
        val random = Random(50126)
        repeat(16) {
            val truncated = json.take(random.nextInt(1, 2000))
            assertTrue(runCatching { PublicPortalCatalogParser.parse(truncated) }.isFailure)
        }
        val duplicate = json.replaceFirst("{", "{\"schemaVersion\":2,")
        assertTrue(runCatching { PublicPortalCatalogParser.parse(duplicate) }.isFailure)
    }

    private fun detector(addresses: () -> List<RegionAddress>) = AndroidRegionDetector(
        locationSource = object : RegionLocationSource {
            override fun hasCoarseLocationPermission() = true
            override fun isLocationEnabled() = true
            override fun availableProviders() = listOf("fixture")
            override suspend fun currentLocation(provider: String) = Location(provider)
        },
        geocoder = object : RegionGeocoder {
            override fun isPresent() = true
            override suspend fun reverseGeocode(location: Location, maxResults: Int) = addresses()
        },
    )
}
