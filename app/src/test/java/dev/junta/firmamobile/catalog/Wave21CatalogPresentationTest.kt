package dev.junta.firmamobile.catalog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class Wave21CatalogPresentationTest {
    @Test
    fun seededEmptyActionsRespectSelectionAndNeverRemoveSavedSites() {
        val random = Random(2103)
        repeat(256) {
            val filter = quickCatalogFilters.random(random)
            val scope = PortalCatalogRegionScope.entries.random(random)
            val search = if (random.nextBoolean()) "solicitud" else ""
            val favorites = if (random.nextBoolean()) setOf(PortalId("saved")) else emptySet()
            val recent = if (random.nextBoolean()) listOf(PortalId("recent")) else emptyList()
            val initial = PortalCatalogUiState(
                filter = filter, regionScope = scope, searchText = search,
                favoritePortalIds = favorites, recentPortalIds = recent,
                selectedRegion = PortalRegionCode.entries.random(random),
            )
            val presentation = CatalogFilterPresentation.from(initial)
            val emptyPersonal = (filter == PortalCatalogFilter.FAVORITES && favorites.isEmpty()) ||
                (filter == PortalCatalogFilter.RECENT && recent.isEmpty())
            assertEquals(filter, presentation.filter)
            assertEquals(scope, presentation.regionScope)
            assertEquals(initial.selectedRegion, presentation.selectedRegion)
            assertEquals(emptyPersonal, presentation.personalCollectionEmpty)
            val expectedTitle = when {
                emptyPersonal && filter == PortalCatalogFilter.FAVORITES -> R.string.wave21_catalog_no_favorites
                emptyPersonal && filter == PortalCatalogFilter.RECENT -> R.string.wave21_catalog_no_recents
                else -> R.string.catalog_empty_title
            }
            assertEquals(expectedTitle, presentation.emptyCopy().title)
            val available = presentation.availableEmptyActions()
            assertTrue(available.size <= 2)
            assertEquals(available.size, available.distinct().size)
            assertEquals(search.isNotEmpty() && !emptyPersonal, CatalogEmptyAction.CLEAR_SEARCH in available)
            val filtered = filter != PortalCatalogFilter.ALL || scope != PortalCatalogRegionScope.ALL
            assertEquals(filtered && search.isNotEmpty() && !filter.isPersonal,
                CatalogEmptyAction.CLEAR_FILTERS in available)
            assertEquals(filter.isPersonal || (filtered && search.isEmpty()), CatalogEmptyAction.SHOW_ALL in available)
            available.forEach { action ->
                var state = initial
                action.apply(CatalogEmptyActions(
                    clearText = { state = state.copy(searchText = "") },
                    resetFilters = { state = state.copy(
                        filter = PortalCatalogFilter.ALL, regionScope = PortalCatalogRegionScope.ALL,
                    ) },
                ))
                assertEquals(favorites, state.favoritePortalIds)
                assertEquals(recent, state.recentPortalIds)
                assertEquals(initial.selectedRegion, state.selectedRegion)
                assertEquals(if (action == CatalogEmptyAction.CLEAR_FILTERS) search else "", state.searchText)
                assertEquals(if (action == CatalogEmptyAction.CLEAR_SEARCH) filter else PortalCatalogFilter.ALL,
                    state.filter)
                assertEquals(if (action == CatalogEmptyAction.CLEAR_SEARCH) scope else PortalCatalogRegionScope.ALL,
                    state.regionScope)
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w320dp-h640dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave21CatalogNativePresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test
    @Config(qualifiers = "es-rES-w380dp-h720dp")
    fun longPortalIdentityStillWrapsJustAboveTheCompactBreakpoint() {
        val portal = longPortal().copy(
            organization = "Centro de Investigaciones Energéticas, Medioambientales y Tecnológicas (CIEMAT)",
            territory = "España",
        )
        val displayed = mutableStateOf(portal)
        var opened = 0
        var toggled = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.2f)) {
                JuntaFirmaTheme {
                    // The catalog list has 20dp inset on both sides of the viewport.
                    Column(Modifier.width(340.dp).verticalScroll(rememberScrollState())) {
                        CatalogPortalCard(displayed.value, false, { opened++ }, { toggled++ })
                    }
                }
            }
        }
        assertFullText(portal.displayName, 1)
        assertFullText("${portal.organization} · España", 2)
        assertFullText(portal.destinationUrl.host, 0)
        rule.onNodeWithTag("catalog-favorite-${portal.portalId.value}").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, toggled); assertEquals(0, opened) }
        rule.onNodeWithTag("catalog-open-${portal.portalId.value}").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, toggled); assertEquals(1, opened) }

        val longHost = "sede.administracion.publica.tramites.territoriales.example.invalid"
        val direct = URI("https://$longHost")
        rule.runOnIdle { displayed.value = portal.copy(entryUrl = direct, destinationUrl = direct) }
        assertFullText(longHost, 1)
        rule.runOnIdle { displayed.value = portal.copy(destinationUrl = direct) }
        val delegated = RuntimeEnvironment.getApplication().getString(R.string.catalog_destination_host, longHost)
        assertFullText(delegated, 1)
    }

    @Test
    @Config(qualifiers = "eu-rES-w368dp-h1200dp")
    fun combinedFieldKeepsTheWholeHintNextToPasteAtIntermediateScale() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                JuntaFirmaTheme {
                    PortalCatalogScreen(
                        state = PortalCatalogUiState(), onSearchTextChange = {}, onSelectRegion = {},
                        onUseLocation = {}, onOpenLocationSettings = {}, onOpenAppSettings = {},
                        onDismissLocationMessage = {}, onToggleFavorite = {}, onOpenPortal = {},
                        onBackToCertificate = {}, onUserMessageShown = {}, onOpenPublicWeb = {},
                    )
                }
            }
        }
        rule.onNodeWithTag("catalog-address-hint").assertDoesNotExist()
        rule.onNodeWithTag("catalog-address-paste").assertIsDisplayed()
        val hint = RuntimeEnvironment.getApplication().getString(R.string.catalog_search_or_address)
        assertFullText(hint, 1)
    }

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h640dp")
    fun collapsibleTerritoryKeepsItsFullNameAndSingleTapAtDoubleScale() {
        val title = RuntimeEnvironment.getApplication().getString(R.string.region_navarre)
        val section = PortalCatalogSection(PortalCatalogSectionKind.REGION, listOf(longPortal()), PortalRegionCode.NAVARRE)
        var toggled = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    Column(Modifier.width(280.dp).verticalScroll(rememberScrollState())) {
                        CatalogSectionHeader(section, title, expanded = false, onToggle = { toggled++ })
                    }
                }
            }
        }
        assertFullText(title, 2)
        rule.onNodeWithText(title).performClick()
        rule.runOnIdle { assertEquals(1, toggled) }
    }

    @Test
    fun wrappedChoicesAndFullTextAtDoubleScale() {
        val portal = longPortal()
        val state = mutableStateOf(PortalCatalogUiState(
            filter = PortalCatalogFilter.ELECTRONIC_SIGNATURE,
            regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL,
            selectedRegion = PortalRegionCode.ANDALUSIA, searchText = "missing",
            favoritePortalIds = setOf(portal.portalId),
        ))
        var opened = 0
        var toggled = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2.0f)) {
                JuntaFirmaTheme {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        CatalogQuickFilters(state.value.copy(onSelectRegionScope = {
                            state.value = state.value.copy(regionScope = it)
                        })) { state.value = state.value.copy(filter = it) }
                        CatalogFilterEmptyNotice(state.value, CatalogEmptyActions(
                            clearText = { state.value = state.value.copy(searchText = "") },
                            resetFilters = { state.value = state.value.copy(
                                filter = PortalCatalogFilter.ALL, regionScope = PortalCatalogRegionScope.ALL,
                            ) },
                        ))
                        CatalogPortalCard(portal, true, { opened++ }, { toggled++ })
                    }
                }
            }
        }
        rule.onNodeWithTag("catalog-filter-ELECTRONIC_SIGNATURE").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("catalog-scope-SELECTED_AND_NATIONAL").assertIsDisplayed().assertIsSelected()
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            useUnmergedTree = true).assertCountEquals(0)
        quickCatalogFilters.forEach {
            rule.onNodeWithTag("catalog-filter-${it.name}").performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithTag("catalog-filter-reset").assertDoesNotExist()
        rule.onNodeWithTag("catalog-clear-filters").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals("missing", state.value.searchText)
            assertEquals(setOf(portal.portalId), state.value.favoritePortalIds)
        }
        rule.onNodeWithTag("catalog-filter-ALL").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("catalog-scope-ALL").performScrollTo().assertIsSelected()
        assertFullText(portal.displayName, 3)
        assertFullText(portal.organization, 2)
        assertFullText(portal.entryUrl.host, 0)
        rule.onNodeWithTag("catalog-favorite-${portal.portalId.value}").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, toggled); assertEquals(0, opened) }
    }

    private fun assertFullText(value: String, minimumLines: Int) {
        val node = rule.onNodeWithText(value, useUnmergedTree = true)
        node.performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(action(layouts)) }
        val layout = layouts.single()
        assertFalse(
            "$value: box=${layout.size}, paragraph=${layout.multiParagraph.width}×${layout.multiParagraph.height}",
            layout.hasVisualOverflow,
        )
        assertTrue(layout.lineCount > minimumLines)
        assertEquals(value.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private fun longPortal() = PortalCatalogItem(
        portalId = PortalId("wave21-long"), profileId = null,
        displayName = "Solicitud de reconocimiento de derechos y prestaciones de protección internacional y documentación complementaria",
        organization = "Dirección General de Atención a la Ciudadanía y Coordinación de los Servicios Públicos",
        territory = "", governmentLevel = PortalGovernmentLevel.STATE, purpose = "",
        observedMechanisms = setOf(PortalMechanism.CERTIFICATE_ACCESS, PortalMechanism.ELECTRONIC_SIGNATURE),
        observedSignatureFormats = emptySet(), capabilities = emptySet(), signatureFormats = emptySet(),
        catalogStatus = PublicCatalogStatus.E2E_VERIFIED, inventoryStatus = PortalInventoryStatus.VERIFIED_E2E,
        limitations = "", supportStatus = PortalSupportStatus.VERIFIED_E2E,
        entryUrl = URI("https://sede.example.invalid"), isEnabled = true,
        lastVerifiedOn = LocalDate.of(2026, 1, 1),
    )
}
