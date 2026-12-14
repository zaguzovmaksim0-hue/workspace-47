package dev.junta.firmamobile.catalog.search

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.catalog.CatalogRegionSelectionSource
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogViewModel
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.RegionDetectionResult
import dev.junta.firmamobile.catalog.RegionDetector
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w320dp-h640dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogNationalJourneyTest {
    @get:Rule val rule = createComposeRule()
    private val madrid = PortalId("madrid-sede")
    private val seville = PortalId("sevilla-sede")
    private val saved = CatalogPreferences(
        selectedRegion = PortalRegionCode.CATALONIA,
        favoritePortalIds = setOf(madrid),
        recentPortalIds = listOf(PortalId("age-mi-carpeta-ciudadana"), madrid),
    )
    private val vm = PortalCatalogViewModel(
        PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        ),
        Store(saved), RegionDetector { RegionDetectionResult.Unavailable }, Dispatchers.Unconfined,
        ApplicationProvider.getApplicationContext<Context>().resources,
    )
    private val opened = mutableListOf<PortalId>()

    @After fun releaseCatalog() = vm.viewModelScope.cancel()

    @Test fun aTopicSurvivesVerifiedModeAndGuidanceCannotNavigateWithoutUserAction() {
        val destinations = mutableListOf<java.net.URI>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    PortalCatalogScreen(
                        vm.state.collectAsState().value, vm.searchSink, {}, {}, {}, {}, {}, {},
                        { opened.add(it.portalId) }, {}, {},
                        onOpenPublicWeb = { destinations.add(it) }, onSelectFilter = vm::selectFilter,
                    )
                }
            }
        }
        fun show(tag: String) = rule.onNodeWithTag(tag).also {
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(tag))
            it.performScrollTo().assertIsDisplayed()
        }
        show("catalog-toggle-filters").performClick()
        show("catalog-topic-work").performClick()
        show("catalog-toggle-filters").performClick()
        show("catalog-selection-summary").assertTextContains("Trabajo", substring = true)
        rule.onNodeWithTag("catalog-topic-work").assertDoesNotExist()
        show("catalog-filter-VERIFIED").performClick()
        show("catalog-filter-VERIFIED").assertIsSelected()
        val result = rule.runOnIdle { vm.state.value }
        assertEquals(CatalogTopic.WORK, result.intent?.topic)
        assertEquals(true, result.intent?.verifiedOnly)
        show("catalog-filter-ALL").performClick()
        show("catalog-toggle-filters").performClick()
        show("catalog-topic-work").assertIsSelected()
        show("catalog-guided-scenarios").performClick()
        rule.onNodeWithTag("scenario-tgss-vida-laboral").performScrollTo().performClick()
        // The action stays pinned outside the independently scrollable guide.
        rule.onNodeWithTag("scenario-open").assertIsDisplayed().assertHasClickAction()
        assertEquals(0, destinations.size)
        rule.onNodeWithTag("scenario-open").performClick()
        rule.waitForIdle()
        val expected = dev.junta.firmamobile.catalog.scenarios.GuidedScenarioCatalog.findById("tgss-vida-laboral")
        assertEquals(checkNotNull(expected).officialUrl, destinations.single())
        assertEquals(0, opened.size)
    }

    @Test fun exactCodeDoesNotNavigateAndDestinationCardNeverEchoesTheQuery() {
        val destinations = mutableListOf<java.net.URI>()
        rule.setContent {
            JuntaFirmaTheme {
                PortalCatalogScreen(
                    vm.state.collectAsState().value, vm.searchSink, {}, {}, {}, {}, {}, {},
                    { opened.add(it.portalId) }, {}, {},
                    onOpenPublicWeb = { destinations.add(it) }, onSelectFilter = vm::selectFilter,
                )
            }
        }
        val input = rule.onNodeWithTag("public-web-address")
        input.performTextReplacement("ERR-11")
        rule.onNodeWithTag("portal-code-hint").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        input.performTextReplacement("https://sede.dgt.gob.es/es/?discard=private")
        rule.onNodeWithTag("portal-code-hint").assertDoesNotExist()
        val title = ApplicationProvider.getApplicationContext<Context>()
            .getString(dev.junta.firmamobile.R.string.catalog_address_destination, "sede.dgt.gob.es")
        rule.onNodeWithTag("catalog-address-host").performScrollTo().assertTextContains(title)
        assertEquals(0, destinations.size)
        assertEquals(0, opened.size)
    }

    @Test fun relatedSavedCardRemainsVisibleAndDoesNotInflateTheCountryCount() {
        journey(PortalCatalogFilter.ALL, listOf(madrid), setOf(madrid, seville))
    }

    @Test fun actualEmptyViewWidensOnlyTheSelectedSignatureCapability() {
        journey(PortalCatalogFilter.ELECTRONIC_SIGNATURE, emptyList(), setOf(seville))
    }

    private fun journey(filter: PortalCatalogFilter, before: List<PortalId>, expected: Set<PortalId>) {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    PortalCatalogScreen(
                        vm.state.collectAsState().value, vm.searchSink, {}, {}, {}, {}, {}, {},
                        { opened.add(it.portalId) }, {}, {}, onSelectFilter = vm::selectFilter,
                    )
                }
            }
        }
        fun node(tag: String) = rule.onNodeWithTag(tag).also {
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(tag))
            it.performScrollTo().assertIsDisplayed()
        }
        node("public-web-address").performTextReplacement("Padrón")
        node("catalog-toggle-filters").performClick()
        node("catalog-scope-SELECTED_AND_NATIONAL").performClick()
        if (filter != PortalCatalogFilter.ALL) node("catalog-filter-" + filter.name).performClick()
        val initial = rule.runOnIdle { vm.state.value }
        assertEquals(PortalCatalogRegionScope.SELECTED_AND_NATIONAL, initial.regionScope)
        assertEquals(before, initial.sections.flatMap { it.items }.map { it.portalId })
        assertEquals("Padrón", initial.searchText)
        assertEquals(filter, initial.filter)
        node("catalog-all-spain").assertTextContains("Ver en toda España (" + expected.size + ")")
            .assertHasClickAction().performClick()
        val after = rule.runOnIdle { vm.state.value }
        assertEquals(PortalCatalogRegionScope.ALL, after.regionScope)
        assertEquals(initial.searchText, after.searchText)
        assertEquals(initial.searchRevision, after.searchRevision)
        assertEquals(filter, after.filter)
        assertEquals(saved.selectedRegion, after.selectedRegion)
        assertEquals(saved.favoritePortalIds, after.favoritePortalIds)
        assertEquals(saved.recentPortalIds, after.recentPortalIds)
        val ids = after.sections.flatMap { it.items }.map { it.portalId }
        assertEquals(expected, ids.toSet())
        assertEquals(expected.size, ids.size)
        node("public-web-address").assertTextContains("Padrón")
        node("catalog-open-sevilla-sede").performClick()
        rule.runOnIdle { assertEquals(listOf(seville), opened) }
    }

    private class Store(private val saved: CatalogPreferences) : CatalogPreferencesStore {
        override fun preferences(validPortalIds: Set<PortalId>) = flowOf(saved)
        override suspend fun sanitize(validPortalIds: Set<PortalId>) = Unit
        override suspend fun selectRegion(region: PortalRegionCode, source: CatalogRegionSelectionSource): Unit =
            error("Widening must not replace the saved region")
        override suspend fun recordRecent(portalId: PortalId): Unit = error("Unexpected history change")
        override suspend fun toggleFavorite(portalId: PortalId): Unit = error("Unexpected favorite change")
    }
}
