package dev.junta.firmamobile.catalog

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogPreferencesStoreTest {
    @Test
    fun `region favorites and ordered recent portals survive a new reader`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = ::temporaryPreferencesFile,
        )
        val store = PreferencesCatalogPreferencesStore(dataStore)
        val ids = (1..10).map { PortalId("portal-$it") }

        store.selectRegion(PortalRegionCode.GALICIA, CatalogRegionSelectionSource.LOCATION)
        store.toggleFavorite(ids.first())
        for (id in ids) store.recordRecent(id)

        val restored = PreferencesCatalogPreferencesStore(dataStore).preferences(ids.toSet()).first()
        assertEquals(PortalRegionCode.GALICIA, restored.selectedRegion)
        assertEquals(CatalogRegionSelectionSource.LOCATION, restored.selectionSource)
        assertEquals(setOf(ids.first()), restored.favoritePortalIds)
        assertEquals(ids.reversed().take(8), restored.recentPortalIds)
        assertFalse(
            dataStore.data.first().asMap().keys.any { key ->
                key.name.contains("latitude") || key.name.contains("longitude") ||
                    key.name.contains("address")
            },
        )
    }

    @Test
    fun `unknown ids and corrupted region are dropped without failing`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = ::temporaryPreferencesFile,
        )
        val store = PreferencesCatalogPreferencesStore(dataStore)
        val valid = PortalId("valid-portal")
        val stale = PortalId("stale-portal")
        store.toggleFavorite(stale)
        store.recordRecent(stale)
        dataStore.edit { preferences ->
            preferences[stringPreferencesKey("selected_region")] = "ES-UNKNOWN"
        }

        store.sanitize(setOf(valid))
        val preferences = store.preferences(setOf(valid)).first()

        assertEquals(PortalRegionCode.SPAIN, preferences.selectedRegion)
        assertEquals(emptySet<PortalId>(), preferences.favoritePortalIds)
        assertEquals(emptyList<PortalId>(), preferences.recentPortalIds)
    }

    @Test
    fun `successful reads survive transient failures and recover exactly`() = runTest {
        val before = CatalogPreferences(
            PortalRegionCode.GALICIA,
            CatalogRegionSelectionSource.LOCATION,
            setOf(PortalId("portal-1")),
            listOf(PortalId("portal-2"), PortalId("portal-1")),
        )
        val after = CatalogPreferences(
            PortalRegionCode.ANDALUSIA,
            CatalogRegionSelectionSource.MANUAL,
            setOf(PortalId("portal-2")),
            listOf(PortalId("portal-1"), PortalId("portal-2")),
        )
        val script = listOf(
            ReadAttempt(listOf(before.toRaw()), IOException("transient")),
            ReadAttempt(error = IOException("still unavailable")),
            ReadAttempt(listOf(after.toRaw())),
        )
        val dataStore = ScriptedDataStore(script::get)
        val values = PreferencesCatalogPreferencesStore(dataStore)
            .preferences(setOf(PortalId("portal-1"), PortalId("portal-2")))
            .toList()

        assertEquals(listOf(before, before, before, after), values)
        assertEquals(750L, testScheduler.currentTime)
        assertEquals(3, dataStore.reads)
        assertEquals(0, dataStore.writes)
    }

    @Test
    fun `initial failure emits default then recovers`() = runTest {
        val recovered = CatalogPreferences(
            PortalRegionCode.MADRID,
            CatalogRegionSelectionSource.MANUAL,
            setOf(PortalId("portal-1")),
            listOf(PortalId("portal-1")),
        )
        val script = listOf(
            ReadAttempt(error = IOException("initial failure")),
            ReadAttempt(listOf(recovered.toRaw())),
        )
        val dataStore = ScriptedDataStore(script::get)
        val values = PreferencesCatalogPreferencesStore(dataStore)
            .preferences(setOf(PortalId("portal-1")))
            .toList()

        assertEquals(listOf(CatalogPreferences(), recovered), values)
        assertEquals(250L, testScheduler.currentTime)
        assertEquals(2, dataStore.reads)
        assertEquals(0, dataStore.writes)
    }

    @Test
    fun `sustained failure backs off to a cap and cancels during delay`() = runTest {
        val dataStore = ScriptedDataStore { ReadAttempt(error = IOException("offline")) }
        val observed = mutableListOf<Pair<Long, CatalogPreferences>>()
        val job = launch {
            PreferencesCatalogPreferencesStore(dataStore).preferences(emptySet()).collect {
                observed.add(testScheduler.currentTime to it)
            }
        }
        runCurrent()
        assertEquals(1, dataStore.reads)

        advanceTimeBy(11_750L)
        runCurrent()
        val expectedTimes = listOf(0L, 250L, 750L, 1_750L, 3_750L, 7_750L, 11_750L)
        assertEquals(expectedTimes.map { it to CatalogPreferences() }, observed)
        assertEquals(expectedTimes.size, dataStore.reads)
        assertEquals(0, dataStore.writes)

        advanceTimeBy(3_999L)
        runCurrent()
        assertEquals(expectedTimes.size, dataStore.reads)
        job.cancelAndJoin()
        advanceTimeBy(20_000L)
        runCurrent()

        assertTrue(job.isCancelled)
        assertEquals(expectedTimes.size, dataStore.reads)
        assertEquals(expectedTimes.size, observed.size)
        assertEquals(0, dataStore.writes)
    }

    @Test
    fun `unexpected errors and cancellation propagate without retry`() = runTest {
        for (failure in listOf(IllegalStateException("unexpected"), CancellationException("cancelled"))) {
            val dataStore = ScriptedDataStore { ReadAttempt(error = failure) }
            val observed = mutableListOf<CatalogPreferences>()
            val result = runCatching {
                PreferencesCatalogPreferencesStore(dataStore).preferences(emptySet()).toList(observed)
            }

            assertSame(failure, result.exceptionOrNull())
            assertTrue(observed.isEmpty())
            assertEquals(1, dataStore.reads)
            assertEquals(0, dataStore.writes)
            assertEquals(0L, testScheduler.currentTime)
        }
    }

    @Test
    fun `downstream IO failure is not retried`() = runTest {
        val failure = IOException("collector failed")
        val dataStore = ScriptedDataStore { ReadAttempt(listOf(CatalogPreferences().toRaw())) }
        val result = runCatching {
            PreferencesCatalogPreferencesStore(dataStore).preferences(emptySet()).collect { throw failure }
        }

        assertSame(failure, result.exceptionOrNull())
        assertEquals(1, dataStore.reads)
        assertEquals(0, dataStore.writes)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun `seeded read and failure sequences always preserve last good value and recover`() = runTest {
        val random = Random(2902)
        val ids = (1..8).map { PortalId("portal-$it") }
        repeat(40) { scenario ->
            val script = mutableListOf<ReadAttempt>()
            val expected = mutableListOf<CatalogPreferences>()
            var lastGood = CatalogPreferences()
            var expectedDelay = 0L
            var nextDelay = 250L
            repeat(random.nextInt(0, 6)) {
                script.add(ReadAttempt(error = IOException("initial failure")))
                expected.add(lastGood)
                expectedDelay += nextDelay
                nextDelay = (nextDelay * 2).coerceAtMost(4_000L)
            }
            val readCount = random.nextInt(2, 13)
            repeat(readCount) { index ->
                lastGood = randomPreferences(random, ids)
                expected.add(lastGood)
                val failures = if (index == readCount - 1) 0 else random.nextInt(1, 7)
                val error = if (failures > 0) IOException("transient failure") else null
                script.add(ReadAttempt(listOf(lastGood.toRaw()), error))
                nextDelay = 250L
                repeat(failures) { failureIndex ->
                    if (failureIndex > 0) script.add(ReadAttempt(error = IOException("retry failure")))
                    expected.add(lastGood)
                    expectedDelay += nextDelay
                    nextDelay = (nextDelay * 2).coerceAtMost(4_000L)
                }
            }
            val dataStore = ScriptedDataStore(script::get)
            val start = testScheduler.currentTime
            val actual = PreferencesCatalogPreferencesStore(dataStore).preferences(ids.toSet()).toList()

            assertEquals("scenario $scenario emissions", expected, actual)
            assertEquals("scenario $scenario recovery", lastGood, actual.last())
            assertEquals("scenario $scenario delay", expectedDelay, testScheduler.currentTime - start)
            assertEquals("scenario $scenario reads", script.size, dataStore.reads)
            assertEquals("scenario $scenario writes", 0, dataStore.writes)
        }
    }

    private fun randomPreferences(random: Random, ids: List<PortalId>): CatalogPreferences =
        CatalogPreferences(
            PortalRegionCode.entries.random(random),
            CatalogRegionSelectionSource.entries.random(random),
            ids.shuffled(random).take(random.nextInt(ids.size + 1)).toSet(),
            ids.shuffled(random).take(random.nextInt(ids.size + 1)),
        )

    private fun CatalogPreferences.toRaw(): Preferences = preferencesOf(
        stringPreferencesKey("selected_region") to selectedRegion.wireValue,
        stringPreferencesKey("selected_region_source") to (selectionSource?.name ?: ""),
        stringSetPreferencesKey("favorite_portal_ids") to favoritePortalIds.mapTo(linkedSetOf(), PortalId::value),
        stringPreferencesKey("recent_portal_ids") to recentPortalIds.joinToString("|", transform = PortalId::value),
    )

    private data class ReadAttempt(
        val values: List<Preferences> = emptyList(),
        val error: Throwable? = null,
    )

    private class ScriptedDataStore(private val script: (Int) -> ReadAttempt) : DataStore<Preferences> {
        var reads = 0
            private set
        var writes = 0
            private set

        override val data: Flow<Preferences> = flow {
            val attempt = script(reads++)
            attempt.values.forEach { emit(it) }
            attempt.error?.let { throw it }
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            writes++
            error("Reading preferences must not update DataStore")
        }
    }

    private fun temporaryPreferencesFile(): File {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return context.preferencesDataStoreFile("catalog-test-${System.nanoTime()}")
    }
}
