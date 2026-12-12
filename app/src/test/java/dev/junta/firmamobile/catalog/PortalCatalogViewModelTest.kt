package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.profile.BuildTrustPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.SiteProfileRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.random.Random
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class PortalCatalogViewModelTest {
    private val profileCatalog = BuiltInSiteProfiles.catalog
    private val repository by lazy {
        PortalCatalogRepository(
            SiteProfileRegistry(profileCatalog, BuildTrustPolicy.QA),
            profileCatalog,
            loadBundledPublicPortalCatalog(),
        )
    }

    @Test
    fun `successful detection stores only the resolved region`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val store = FakeCatalogPreferencesStore()
            val viewModel = PortalCatalogViewModel(
                repository,
                store,
                RegionDetector { RegionDetectionResult.Success(PortalRegionCode.GALICIA) },
                computationDispatcher = StandardTestDispatcher(testScheduler),
            )
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.state.collect()
            }

            viewModel.detectRegion()
            advanceUntilIdle()

            assertEquals(PortalRegionCode.GALICIA, viewModel.state.value.selectedRegion)
            assertEquals(CatalogRegionSelectionSource.LOCATION, store.current.selectionSource)
            assertEquals(CatalogLocationState.IDLE, viewModel.state.value.locationState)
            assertEquals(CatalogUserMessage.LOCATION_DETECTED, viewModel.state.value.userMessage)
            collection.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `denied location keeps manual catalog available`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val store = FakeCatalogPreferencesStore()
            val viewModel = PortalCatalogViewModel(
                repository,
                store,
                RegionDetector { RegionDetectionResult.PermissionDenied },
                computationDispatcher = StandardTestDispatcher(testScheduler),
            )
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.state.collect()
            }

            viewModel.detectRegion()
            advanceUntilIdle()

            assertEquals(PortalRegionCode.SPAIN, viewModel.state.value.selectedRegion)
            assertEquals(CatalogLocationState.PERMISSION_DENIED, viewModel.state.value.locationState)
            collection.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `geocoder failures have a distinct user-visible state`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val detector = object : RegionDetector {
                override suspend fun detect() = RegionDetectionResult.Unavailable
                override suspend fun diagnose() = RegionDetectionDetails(
                    RegionDetectionResult.Unavailable, RegionDetectionFailureReason.GEOCODER_ERROR)
            }
            val model = PortalCatalogViewModel(repository, FakeCatalogPreferencesStore(), detector,
                computationDispatcher = StandardTestDispatcher(testScheduler))
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            model.detectRegion(); advanceUntilIdle()
            assertEquals(CatalogLocationState.GEOCODING_FAILED, model.state.value.locationState)
            collection.cancel()
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun `manual region wins over a late automatic result`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val pending = kotlinx.coroutines.CompletableDeferred<Unit>()
            val detector = RegionDetector {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { pending.await() }
                RegionDetectionResult.Success(PortalRegionCode.GALICIA)
            }
            val store = FakeCatalogPreferencesStore()
            val model = PortalCatalogViewModel(repository, store, detector,
                computationDispatcher = StandardTestDispatcher(testScheduler))
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            model.detectRegion(); runCurrent()
            model.selectRegion(PortalRegionCode.ANDALUSIA)
            pending.complete(Unit); advanceUntilIdle()
            assertEquals(PortalRegionCode.ANDALUSIA, store.current.selectedRegion)
            assertEquals(CatalogRegionSelectionSource.MANUAL, store.current.selectionSource)
            assertEquals(CatalogLocationState.IDLE, model.state.value.locationState)
            collection.cancel()
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun `quick filters keep flat unique matches and stored recent order`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val store = FakeCatalogPreferencesStore()
            val model = PortalCatalogViewModel(repository, store, RegionDetector { RegionDetectionResult.Unavailable },
                computationDispatcher = StandardTestDispatcher(testScheduler))
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            advanceUntilIdle()
            val allSections = model.state.value.sections
            val ids = repository.portals().take(3).map { it.portalId }
            model.selectFilter(PortalCatalogFilter.FAVORITES)
            advanceUntilIdle()
            assertTrue(model.state.value.sections.isEmpty())
            model.toggleFavorite(ids[1])
            model.recordOpened(ids[0])
            model.recordOpened(ids[2])
            model.recordOpened(ids[0])
            advanceUntilIdle()
            assertEquals(listOf(ids[1]), model.state.value.sections.single().items.map { it.portalId })
            model.selectFilter(PortalCatalogFilter.RECENT)
            advanceUntilIdle()
            assertEquals(listOf(ids[0], ids[2]), model.state.value.sections.single().items.map { it.portalId })
            model.updateSearchText("no-synthetic-match")
            advanceUntilIdle()
            assertTrue(model.state.value.sections.isEmpty())
            model.updateSearchText("x".repeat(200))
            advanceUntilIdle()
            assertEquals(160, model.state.value.searchText.length)
            val stem = "a".repeat(159)
            model.updateSearchText(stem + "😀")
            advanceUntilIdle()
            assertEquals("$stem…", model.state.value.searchText)
            assertEquals("$stem…", model.searchSink.latest?.text)
            model.updateSearchText("")
            model.selectFilter(PortalCatalogFilter.ALL)
            advanceUntilIdle()
            assertEquals(PortalCatalogFilter.ALL, model.state.value.filter)
            assertEquals(
                allSections.flatMap { it.items }.map { it.portalId }.toSet(),
                model.state.value.sections.flatMap { it.items }.map { it.portalId }.toSet(),
            )
            collection.cancel()
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun revisionedSearchEchoAndRepeatedResetAreOrderedBeforeComputation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val model = PortalCatalogViewModel(repository, FakeCatalogPreferencesStore(),
                RegionDetector { RegionDetectionResult.Unavailable }, dispatcher)
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            advanceUntilIdle()
            val old = CatalogSearchUpdate("m", CatalogSearchClock.next(), false)
            val newest = CatalogSearchUpdate("madrid", CatalogSearchClock.next(), false)
            model.searchSink.publish(newest)
            model.searchSink.publish(old)
            advanceUntilIdle()
            assertEquals(newest.revision, model.state.value.searchRevision)
            assertEquals("madrid", model.state.value.searchText)
            model.updateSearchText("madrid")
            advanceUntilIdle()
            val first = model.state.value.searchRevision
            assertTrue(first > newest.revision)
            assertTrue(model.state.value.searchReset)
            model.updateSearchText("madrid")
            model.updateSearchText("madrid")
            model.searchSink.publish(newest)
            val latest = requireNotNull(model.searchSink.latest)
            assertTrue(latest.revision > first)
            advanceUntilIdle()
            assertEquals(latest.revision, model.state.value.searchRevision)
            assertEquals("madrid", model.state.value.searchText)
            assertTrue(model.state.value.searchReset)
            model.updateSearchText("")
            val reset = requireNotNull(model.searchSink.latest)
            model.searchSink.publish(newest)
            advanceUntilIdle()
            assertEquals(reset.revision, model.state.value.searchRevision)
            assertEquals("", model.state.value.searchText)
            collection.cancel()
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun `seeded filtered sections never duplicate portals in 500 cases`() {
        val random = Random(20261207)
        val all = repository.portals()
        repeat(500) {
            val region = PortalRegionCode.entries.random(random)
            val favorites = all.shuffled(random).take(random.nextInt(10)).map { it.portalId }.toSet()
            val recent = all.shuffled(random).take(random.nextInt(9)).map { it.portalId }
            val filter = listOf(PortalCatalogFilter.FAVORITES, PortalCatalogFilter.RECENT).random(random)
            val query = PortalCatalogQuery(
                searchText = listOf("", "sede", "firma electrónica", "missing").random(random),
                selectedRegion = region, filter = filter, favoritePortalIds = favorites, recentPortalIds = recent,
            )
            val matches = repository.portals(query)
            val sections = buildFilteredPortalSections(matches, query)
            val ids = sections.flatMap { it.items }.map { it.portalId }
            assertEquals(matches.map { it.portalId }, ids)
            assertEquals(ids.distinct(), ids)
            assertEquals(if (ids.isEmpty()) 0 else 1, sections.size)
            if (filter == PortalCatalogFilter.RECENT) assertEquals(recent.filter { it in ids }, ids)
        }
    }

    private class FakeCatalogPreferencesStore : CatalogPreferencesStore {
        private val state = MutableStateFlow(CatalogPreferences())
        val current: CatalogPreferences get() = state.value

        override fun preferences(validPortalIds: Set<PortalId>): Flow<CatalogPreferences> =
            state.map { preferences ->
                preferences.copy(
                    favoritePortalIds = preferences.favoritePortalIds.intersect(validPortalIds),
                    recentPortalIds = preferences.recentPortalIds.filter { it in validPortalIds },
                )
            }

        override suspend fun selectRegion(
            region: PortalRegionCode,
            source: CatalogRegionSelectionSource,
        ) {
            state.value = state.value.copy(selectedRegion = region, selectionSource = source)
        }

        override suspend fun toggleFavorite(portalId: PortalId) {
            val favorites = state.value.favoritePortalIds.toMutableSet()
            if (!favorites.remove(portalId)) favorites.add(portalId)
            state.value = state.value.copy(favoritePortalIds = favorites)
        }

        override suspend fun recordRecent(portalId: PortalId) {
            state.value = state.value.copy(
                recentPortalIds = (listOf(portalId) + state.value.recentPortalIds)
                    .distinct()
                    .take(8),
            )
        }

        override suspend fun sanitize(validPortalIds: Set<PortalId>) {
            state.value = state.value.copy(
                favoritePortalIds = state.value.favoritePortalIds.intersect(validPortalIds),
                recentPortalIds = state.value.recentPortalIds.filter { it in validPortalIds },
            )
        }
    }
}
