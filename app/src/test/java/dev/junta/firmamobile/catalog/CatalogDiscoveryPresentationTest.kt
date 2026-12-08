package dev.junta.firmamobile.catalog

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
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
class CatalogDiscoveryPresentationTest {
    private val repository by lazy {
        PortalCatalogRepository(BuiltInSiteProfiles.qaRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog())
    }

    @Test fun choosingScopeAndFeaturesDoesNotRetypeSearchOrChangePersonalLists() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val outside = repository.portals().first { it.regionCode == PortalRegionCode.GALICIA }
            val prefs = CatalogPreferences(
                selectedRegion = PortalRegionCode.CEUTA,
                favoritePortalIds = setOf(outside.portalId),
                recentPortalIds = listOf(outside.portalId),
            )
            val model = PortalCatalogViewModel(repository, FixedPreferences(prefs),
                RegionDetector { RegionDetectionResult.Unavailable }, dispatcher)
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            advanceUntilIdle()
            assertEquals(PortalCatalogRegionScope.ALL, model.state.value.regionScope)
            model.state.value.onSelectRegionScope(PortalCatalogRegionScope.SELECTED_AND_NATIONAL)
            advanceUntilIdle()
            for (kind in listOf(PortalCatalogSectionKind.FAVORITES, PortalCatalogSectionKind.RECENT)) {
                assertEquals(listOf(outside), model.state.value.sections.single { it.kind == kind }.items)
            }
            model.updateSearchText(outside.displayName)
            advanceUntilIdle()
            val revision = model.state.value.searchRevision
            for (filter in quickCatalogFilters) {
                model.selectFilter(filter)
                advanceUntilIdle()
                val state = model.state.value
                assertEquals(outside.displayName, state.searchText)
                assertEquals(revision, state.searchRevision)
                assertEquals(filter, state.filter)
                assertEquals(prefs.favoritePortalIds, state.favoritePortalIds)
                val showsOutside = state.sections.any { outside in it.items }
                assertEquals(filter.isPersonal || filter == PortalCatalogFilter.ALL, showsOutside)
            }
            model.state.value.onSelectRegionScope(PortalCatalogRegionScope.ALL)
            model.selectFilter(PortalCatalogFilter.ALL)
            advanceUntilIdle()
            assertTrue(model.state.value.sections.any { outside in it.items })
            assertEquals(revision, model.state.value.searchRevision)
            collector.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun capabilityRowsUseOneStableIdEvenWhenFavoriteAndRecent() {
        for ((filter, mechanism) in listOf(
            PortalCatalogFilter.CERTIFICATE_ACCESS to PortalMechanism.CERTIFICATE_ACCESS,
            PortalCatalogFilter.ELECTRONIC_SIGNATURE to PortalMechanism.ELECTRONIC_SIGNATURE,
        )) {
            val matching = repository.portals().first { mechanism in it.observedMechanisms }
            val query = PortalCatalogQuery(filter = filter,
                favoritePortalIds = setOf(matching.portalId), recentPortalIds = listOf(matching.portalId))
            val rows = catalogDiscoverySections(query, repository::portals).single().items
            assertEquals(1, rows.count { it.portalId == matching.portalId })
            assertTrue(rows.all { mechanism in it.observedMechanisms })
            assertEquals(rows.size, rows.distinctBy { it.portalId }.size)
        }
    }

    @Test fun featureBadgesNeverInventCertificateOrSignatureFromGenericProtocols() {
        val item = repository.portals().first().copy(capabilities = emptySet(), observedMechanisms = setOf(PortalMechanism.AFIRMA))
        assertTrue(item.discoveryBadges().isEmpty())
        val advertised = item.copy(observedMechanisms = setOf(PortalMechanism.CERTIFICATE_ACCESS))
        assertEquals(listOf(PortalServiceCapability.CERTIFICATE_ACCESS), advertised.discoveryBadges())
        val supported = advertised.copy(capabilities = setOf(PortalServiceCapability.ELECTRONIC_SIGNATURE))
        assertEquals(PortalServiceCapability.entries.toList(), supported.discoveryBadges())
        assertFalse(PortalServiceCapability.ELECTRONIC_SIGNATURE in advertised.discoveryBadges())
    }

    private class FixedPreferences(private val prefs: CatalogPreferences) : CatalogPreferencesStore {
        override fun preferences(validPortalIds: Set<PortalId>) = flowOf(prefs)
        override suspend fun sanitize(validPortalIds: Set<PortalId>) = Unit
        override suspend fun selectRegion(region: PortalRegionCode, source: CatalogRegionSelectionSource): Unit =
            error("Scope must not replace the saved region")
        override suspend fun recordRecent(portalId: PortalId): Unit = error("Unexpected history change")
        override suspend fun toggleFavorite(portalId: PortalId): Unit = error("Unexpected favorite change")
    }
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CatalogDiscoveryControlsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun regionAndFeatureChipsKeepTheTextAndEmptyActionsResetIndependently() {
        val state = mutableStateOf(PortalCatalogUiState(searchText = "colegio", selectedRegion = PortalRegionCode.CEUTA))
        rule.setContent {
            JuntaFirmaTheme {
                Column {
                    val data = state.value.copy(onSelectRegionScope = { scope ->
                        state.value = state.value.copy(regionScope = scope)
                    })
                    CatalogQuickFilters(data) { state.value = state.value.copy(filter = it) }
                    CatalogFilterEmptyNotice(data, CatalogEmptyActions(
                        clearText = { state.value = state.value.copy(searchText = "") },
                        resetFilters = { state.value = state.value.copy(filter = PortalCatalogFilter.ALL,
                            regionScope = PortalCatalogRegionScope.ALL) },
                    ))
                }
            }
        }
        rule.onNodeWithTag("catalog-scope-SELECTED_AND_NATIONAL").performScrollTo().performClick()
        rule.onNodeWithTag("catalog-filter-CERTIFICATE_ACCESS").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals("colegio", state.value.searchText)
            assertEquals(PortalCatalogFilter.CERTIFICATE_ACCESS, state.value.filter)
            assertEquals(PortalCatalogRegionScope.SELECTED_AND_NATIONAL, state.value.regionScope)
        }
        rule.onNodeWithTag("catalog-clear-filters").performClick()
        rule.runOnIdle {
            assertEquals("colegio", state.value.searchText)
            assertEquals(PortalCatalogRegionScope.ALL, state.value.regionScope)
        }
        rule.onNodeWithTag("catalog-filter-ELECTRONIC_SIGNATURE").performScrollTo().performClick()
        rule.onNodeWithTag("catalog-clear-search").performClick()
        rule.runOnIdle {
            assertEquals("", state.value.searchText)
            assertEquals(PortalCatalogFilter.ELECTRONIC_SIGNATURE, state.value.filter)
        }
    }
}
