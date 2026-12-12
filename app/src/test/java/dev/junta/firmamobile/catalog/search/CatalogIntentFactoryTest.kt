package dev.junta.firmamobile.catalog.search

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.catalog.CatalogRegionSelectionSource
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogViewModel
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.RegionDetectionResult
import dev.junta.firmamobile.catalog.RegionDetector
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CatalogIntentFactoryTest {
    @Test fun applicationCreationExtrasConnectTheActualBundledTaxonomyToSearch(): Unit = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val extras = MutableCreationExtras().apply {
                this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] =
                    ApplicationProvider.getApplicationContext<Application>()
            }
            val repository = PortalCatalogRepository(
                BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
            )
            val factory = PortalCatalogViewModel.Factory(
                repository, Store(), RegionDetector { RegionDetectionResult.Unavailable },
            )
            val vm = factory.create(PortalCatalogViewModel::class.java, extras)
            vm.updateSearchText("SIA 2240787")
            val result = withTimeout(10_000) { vm.state.first { !it.catalogLoading && it.searchText == "SIA 2240787" } }
            assertEquals("age-administrador-de-infraestructuras-ferroviarias-adif",
                result.sections.firstOrNull()?.items?.firstOrNull()?.portalId?.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class Store : CatalogPreferencesStore {
        override fun preferences(validPortalIds: Set<PortalId>) = flowOf(CatalogPreferences())
        override suspend fun selectRegion(region: PortalRegionCode, source: CatalogRegionSelectionSource) = Unit
        override suspend fun toggleFavorite(portalId: PortalId) = Unit
        override suspend fun recordRecent(portalId: PortalId) = Unit
        override suspend fun sanitize(validPortalIds: Set<PortalId>) = Unit
    }
}
