package dev.junta.firmamobile.catalog.search

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogPreferences
import dev.junta.firmamobile.catalog.CatalogPreferencesStore
import dev.junta.firmamobile.catalog.CatalogRegionSelectionSource
import dev.junta.firmamobile.catalog.CatalogViewportState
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
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class CatalogLifeEventJourneyTest {
    @get:Rule val rule = createComposeRule()
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources
    private val madrid = PortalId("madrid-sede")
    private val seville = PortalId("sevilla-sede")
    private val tax = PortalId("aeat-sede")
    private val driving = PortalId("dgt-sede")
    private val history = PortalId("tgss-importass")
    private val unemployment = PortalId("age-sepe-sede-directa")
    private val saved = CatalogPreferences(
        selectedRegion = PortalRegionCode.CATALONIA,
        favoritePortalIds = setOf(madrid, history, tax),
        recentPortalIds = listOf(history, unemployment, madrid),
    )
    private val vm = PortalCatalogViewModel(
        PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        ),
        Store(saved), RegionDetector { RegionDetectionResult.Unavailable }, Dispatchers.Unconfined, resources,
    )
    private val language = mutableStateOf(Locale.forLanguageTag("es"))
    private val opened = mutableListOf<PortalId>()

    @After fun releaseCatalog() = vm.viewModelScope.cancel()

    @Test fun choosingAWholeTopicNeedsNoNestedSectionAndClearingItRestoresTheOriginalHome() {
        show()
        val previous = ids()
        assertTrue(previous.size > 192)
        node("catalog-topic-driving").assertHeightIsAtLeast(48.dp).performClick()
        node("catalog-topic-driving").assertIsSelected()
        assertEquals(listOf(driving), ids())
        node("catalog-open-dgt-sede").performClick()
        assertEquals(listOf(driving), opened)
        node("catalog-topic-driving").performClick()
        node("catalog-topic-driving").assertIsNotSelected()
        assertEquals(previous, ids())
        unchanged("")
    }

    @Test fun switchingTopicsPreservesIdentifiersPunctuationAndTheVisibleQuery() {
        show()
        val cases = listOf(
            Triple("dgt-sede", "driving", driving),
            Triple("¿Modelo-303?", "taxes", tax),
            Triple("PR004A", "general", PortalId("galicia-sede")),
        )
        for ((text, key, expected) in cases) {
            node("public-web-address").performTextReplacement(text)
            val original = ids()
            assertEquals(text, expected, original.first())
            val revision = vm.state.value.searchRevision
            node("catalog-topic-work").performClick()
            assertTrue(text, ids().isEmpty())
            node("catalog-topic-$key").performClick()
            node("catalog-topic-$key").assertIsSelected()
            assertEquals(text, expected, ids().first())
            node("catalog-topic-$key").performClick()
            assertEquals(original, ids())
            unchanged(text)
            assertEquals(revision, vm.state.value.searchRevision)
        }
        node("public-web-address").performTextReplacement("PR004B")
        node("catalog-topic-general").performClick()
        assertTrue(ids().isEmpty())
        node("catalog-remove-topic").performClick()
        assertTrue(ids().isEmpty())
        unchanged("PR004B")
        assertTrue(opened.isEmpty())
    }

    @Test fun aPendingAddressRemainsLocalAndDoesNotShareTheHomeViewportWithATopic() {
        show()
        val address = "https://example.invalid/?case=303"
        node("public-web-address").performTextReplacement(address)
        node("catalog-topic-driving").performClick()
        node("catalog-topic-driving").assertIsSelected()
        node("public-web-address").assertTextContains(address)
        rule.runOnIdle {
            val state = vm.state.value
            assertEquals("", state.searchText)
            val home = CatalogViewportState.Context("", state.filter, state.regionScope, state.selectedRegion)
            val viewport = checkNotNull(state.viewport)
            assertTrue(viewport.peek(home.copy(topic = CatalogTopic.DRIVING)) != null)
            assertEquals(null, viewport.peek(home))
        }
        node("catalog-topic-driving").performClick()
        node("public-web-address").assertTextContains(address)
        assertEquals("", vm.state.value.searchText)
        assertTrue(opened.isEmpty())
    }

    @Test fun exactTaxCodeCanBeNarrowedAndRecoveredInAllFiveLanguages() {
        show()
        node("public-web-address").performTextReplacement("Modelo 303")
        val revision = rule.runOnIdle { vm.state.value.searchRevision }
        val labels = mapOf(
            "es" to "Trabajo", "ca" to "Feina", "eu" to "Lana", "gl" to "Traballo", "en" to "Work",
        )
        for ((tag, label) in labels) {
            rule.runOnIdle { language.value = Locale.forLanguageTag(tag) }
            node("catalog-topic-work").assertTextContains(label).performClick()
            assertTrue(ids().isEmpty())
            node("catalog-remove-topic").assertHeightIsAtLeast(48.dp).performClick()
            assertEquals(listOf(tax), ids())
            node("catalog-topic-taxes").performClick()
            node("catalog-topic-taxes").assertIsSelected()
            assertEquals(listOf(tax), ids())
            node("catalog-open-aeat-sede").performClick()
            node("catalog-topic-taxes").performClick()
            unchanged("Modelo 303")
            assertEquals(revision, vm.state.value.searchRevision)
        }
        assertEquals(List(labels.size) { tax }, opened)
    }

    @Test fun showingAllOfSpainRetainsTheIndependentTopicAndElectronicSignatureFilter() {
        show()
        node("public-web-address").performTextReplacement("Padrón")
        node("catalog-scope-SELECTED_AND_NATIONAL").performClick()
        node("catalog-topic-residency").performClick()
        assertEquals(listOf(madrid), ids())
        node("catalog-all-spain").assertTextContains("Ver en toda España (2)")
        node("catalog-filter-ELECTRONIC_SIGNATURE").performClick()
        assertTrue(ids().isEmpty())
        node("catalog-all-spain").assertTextContains("Ver en toda España (1)").performClick()
        assertEquals(listOf(seville), ids())
        node("catalog-topic-residency").assertIsSelected()
        assertEquals(PortalCatalogFilter.ELECTRONIC_SIGNATURE, vm.state.value.filter)
        assertEquals(PortalCatalogRegionScope.ALL, vm.state.value.regionScope)
        node("catalog-open-sevilla-sede").performClick()
        assertEquals(listOf(seville), opened)
        unchanged("Padrón")
    }

    @Test fun personalViewsIntersectWithoutChangingRecentOrderOrSavedRegion() {
        show()
        node("catalog-scope-SELECTED_AND_NATIONAL").performClick()
        node("catalog-topic-work").performClick()
        node("catalog-filter-RECENT").performClick()
        assertEquals(listOf(history, unemployment), ids())
        node("catalog-filter-FAVORITES").performClick()
        assertEquals(listOf(history), ids())
        node("catalog-topic-work").assertIsSelected().performClick()
        assertEquals(saved.favoritePortalIds, ids().toSet())
        assertEquals(PortalCatalogFilter.FAVORITES, vm.state.value.filter)
        assertEquals(PortalCatalogRegionScope.SELECTED_AND_NATIONAL, vm.state.value.regionScope)
        unchanged("")
    }

    private fun ids() = rule.runOnIdle { vm.state.value.sections.flatMap { it.items }.map { it.portalId } }

    private fun unchanged(text: String) {
        val state = rule.runOnIdle { vm.state.value }
        assertEquals(text, state.searchText)
        assertEquals(saved.selectedRegion, state.selectedRegion)
        assertEquals(saved.favoritePortalIds, state.favoritePortalIds)
        assertEquals(saved.recentPortalIds, state.recentPortalIds)
        node("public-web-address").assertTextContains(text)
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag).also {
        val list = rule.onNode(hasScrollToIndexAction())
        // A chip's nearest scrollable parent is horizontal. Bring its lazy item on screen first,
        // even if Compose has kept the row composed above the viewport at 200% font scale.
        if (tag.startsWith("catalog-topic-")) {
            list.performScrollToKey("catalog-filters")
        } else {
            list.performScrollToNode(hasTestTag(tag))
        }
        it.performScrollTo().assertIsDisplayed()
    }

    private fun show() {
        rule.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply { setLocale(language.value) }
            CompositionLocalProvider(
                LocalConfiguration provides configuration,
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                JuntaFirmaTheme {
                    PortalCatalogScreen(
                        vm.state.collectAsState().value, vm.searchSink, {}, {}, {}, {}, {}, {},
                        { opened.add(it.portalId) }, {}, {},
                        onOpenPublicWeb = { error("A topic must never submit an address") },
                        onSelectFilter = vm::selectFilter,
                    )
                }
            }
        }
    }

    private class Store(private val saved: CatalogPreferences) : CatalogPreferencesStore {
        override fun preferences(validPortalIds: Set<PortalId>) = flowOf(saved)
        override suspend fun sanitize(validPortalIds: Set<PortalId>) = Unit
        override suspend fun selectRegion(region: PortalRegionCode, source: CatalogRegionSelectionSource): Unit =
            error("Changing a topic must not replace the saved region")
        override suspend fun recordRecent(portalId: PortalId): Unit = error("Unexpected history change")
        override suspend fun toggleFavorite(portalId: PortalId): Unit = error("Unexpected favorite change")
    }
}
