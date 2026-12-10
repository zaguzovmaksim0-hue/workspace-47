package dev.junta.firmamobile.catalog

import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import dev.junta.firmamobile.testing.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Isolated component tests with recording callbacks, not device/browser E2E. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w400dp-h1200dp")
class CatalogSimplicityTest {
    @get:Rule val rule = createComposeRule()
    private val repo by lazy {
        PortalCatalogRepository(
            BuiltInSiteProfiles.qaRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        )
    }
    private val portal by lazy { repo.portals().first { it.isEnabled } }
    private val opened = mutableListOf<PortalOpenTarget?>()
    private val favorites = mutableListOf<PortalId>(); private var locations = 0
    private val state = mutableStateOf(PortalCatalogUiState())

    @Test fun eachCardOpensItsActiveProfileThroughTheSinglePrimaryAction() {
        showOne()
        scrollToCard()
        rule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(cardTag())), useUnmergedTree = true)
            .assertCountEquals(2)
        rule.onNodeWithTag("catalog-open-profile-${portal.portalId.value}").assertDoesNotExist()
        rule.onNodeWithTag("catalog-option-favorite").assertDoesNotExist()
        rule.onNodeWithTag("catalog-open-${portal.portalId.value}").performClick()
        rule.runOnIdle {
            assertEquals(listOf(PortalOpenTarget.InApp(checkNotNull(repo.resolveLaunch(portal)))), opened)
            assertTrue(favorites.isEmpty())
        }
    }

    @Test fun delegatedCardShowsTheActualHostBeforeTap() {
        val sepe = repo.portals().single { it.portalId == PortalId("sepe-sede") }
        val destination = checkNotNull(repo.resolveOpenTarget(sepe))
        val label = org.robolectric.RuntimeEnvironment.getApplication()
            .getString(dev.junta.firmamobile.R.string.catalog_destination_host, destination.entryUrl.host)
        rule.setContent { JuntaFirmaTheme { CatalogPortalCard(sepe, false, {}, {}) } }
        rule.onNodeWithText(sepe.displayName, useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText(sepe.entryUrl.host, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun cardHasNoLongPressOrOptionsAction() {
        showOne()
        scrollToCard()
        val open = rule.onNodeWithTag("catalog-open-${portal.portalId.value}")
        assertFalse(open.fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
        val card = rule.onNodeWithTag(cardTag())
        assertFalse(card.fetchSemanticsNode().config.contains(SemanticsActions.CustomActions))
        rule.onNodeWithTag("catalog-options-${portal.portalId.value}").assertDoesNotExist()
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
    }

    @Test fun favoriteStarHasIndependentTouchTargetAndDoesNotOpenPortal() {
        showOne()
        val tag = "catalog-favorite-${portal.portalId.value}"
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag(tag))
        rule.onNodeWithTag(tag)
            .assertIsDisplayed()
            .assertContentDescriptionEquals(
                org.robolectric.RuntimeEnvironment.getApplication().getString(
                    dev.junta.firmamobile.R.string.catalog_favorite_add_description, portal.displayName,
                ),
            )
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { click() }
        rule.runOnIdle {
            assertTrue(opened.isEmpty())
            assertEquals(listOf(portal.portalId), favorites)
        }
    }

    @Test fun pagSearchResultStarReceivesOnePhysicalTapAfterLazyListScroll() {
        val id = PortalId("age-pag-reg")
        val query = PortalCatalogQuery(
            searchText = "Punto de Acceso General", selectedRegion = PortalRegionCode.SPAIN,
        )
        state.value = PortalCatalogUiState(
            searchText = query.searchText,
            sections = catalogDiscoverySections(query, repo::portals),
        )
        show()
        val tag = "catalog-favorite-${id.value}"
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag(tag))
        rule.onNodeWithTag(tag)
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { click() }
        rule.runOnIdle {
            assertEquals(listOf(id), favorites)
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun savedFavoriteStarAnnouncesPortalAndRemoveAction() {
        rule.setContent {
            JuntaFirmaTheme {
                CatalogPortalCard(portal, true, {}, { favorites += it.portalId })
            }
        }
        val label = org.robolectric.RuntimeEnvironment.getApplication().getString(
            dev.junta.firmamobile.R.string.catalog_favorite_remove_description, portal.displayName,
        )
        rule.onNodeWithTag("catalog-favorite-${portal.portalId.value}")
            .assertContentDescriptionEquals(label)
            .performClick()
        rule.runOnIdle { assertEquals(listOf(portal.portalId), favorites) }
    }

    @Test fun filteredFavoriteSemanticsRemovesOnlyTheTargetAfterScrolling() {
        val first = repo.portals().single { it.portalId == PortalId("aeat-sede") }
        val second = repo.portals().single { it.portalId == PortalId("seguridad-social-sede") }
        val items = mutableStateOf(listOf(first, second))
        rule.setContent {
            JuntaFirmaTheme {
                PortalCatalogScreen(
                    state = PortalCatalogUiState(
                        filter = PortalCatalogFilter.FAVORITES,
                        favoritePortalIds = items.value.mapTo(mutableSetOf()) { it.portalId },
                        sections = listOf(PortalCatalogSection(PortalCatalogSectionKind.FAVORITES, items.value)),
                    ),
                    onSearchTextChange = {}, onSelectRegion = {}, onUseLocation = {},
                    onOpenLocationSettings = {}, onOpenAppSettings = {}, onDismissLocationMessage = {},
                    onToggleFavorite = { id ->
                        favorites += id
                        items.value = items.value.filterNot { it.portalId == id }
                    },
                    onOpenPortal = { opened += repo.resolveOpenTarget(it) },
                    onBackToCertificate = {}, onUserMessageShown = {},
                )
            }
        }
        val list = rule.onNodeWithTag("catalog-list")
        list.performScrollToNode(hasTestTag("catalog-verification-copy"))
        val tag = "catalog-favorite-${second.portalId.value}"
        list.performScrollToNode(hasTestTag(tag))
        rule.onNodeWithTag(tag).performScrollTo().assertIsSelected()
            .performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        rule.onNodeWithTag(tag).assertDoesNotExist()
        list.performScrollToNode(hasTestTag("catalog-favorite-${first.portalId.value}"))
        rule.onNodeWithTag("catalog-favorite-${first.portalId.value}").assertIsSelected()
        rule.runOnIdle {
            assertEquals(listOf(second.portalId), favorites)
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun releaseFallbackCardOpensCanonicalAddressWithoutBinding() {
        val release = PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry,
            BuiltInSiteProfiles.catalog,
            loadBundledPublicPortalCatalog(),
        )
        val item = release.portals().single { it.portalId.value == "junta-andalucia-ovorion" }
        rule.setContent {
            JuntaFirmaTheme {
                CatalogPortalCard(item, false, { opened += release.resolveOpenTarget(it) }, {})
            }
        }
        rule.onNodeWithTag("catalog-open-${item.portalId.value}").performClick()
        rule.runOnIdle {
            assertEquals(listOf(PortalOpenTarget.PublicWeb(item.entryUrl)), opened)
            assertTrue(favorites.isEmpty())
        }
    }

    @Test fun favoriteSectionHasTheSameSingleTapTarget() =
        assertSectionLaunch(PortalCatalogSectionKind.FAVORITES, PortalCatalogFilter.FAVORITES)

    @Test fun recentSectionHasTheSameSingleTapTarget() =
        assertSectionLaunch(PortalCatalogSectionKind.RECENT, PortalCatalogFilter.RECENT)

    private fun assertSectionLaunch(kind: PortalCatalogSectionKind, filter: PortalCatalogFilter) {
        state.value = PortalCatalogUiState(
            favoritePortalIds = setOf(portal.portalId),
            recentPortalIds = listOf(portal.portalId),
            sections = listOf(PortalCatalogSection(kind, listOf(portal))),
            filter = filter,
        )
        show()
        scrollToCard()
        val open = rule.onNodeWithTag("catalog-open-${portal.portalId.value}")
        assertFalse(open.fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
        open.performClick()
        rule.runOnIdle {
            assertEquals(listOf(repo.resolveOpenTarget(portal)), opened)
            assertTrue(favorites.isEmpty())
        }
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
    }

    @Test fun spanishCardUsesOnlyLocalizedOpenAction() = assertLocalizedOpen("Abrir sitio")

    @Test
    @Config(qualifiers = "en-rGB-w400dp-h1200dp")
    fun englishCardUsesOnlyLocalizedOpenAction() = assertLocalizedOpen("Open site")

    @Test
    @Config(qualifiers = "ca-rES-w400dp-h1200dp")
    fun catalanCardUsesOnlyLocalizedOpenAction() = assertLocalizedOpen("Obre el lloc")

    @Test
    @Config(qualifiers = "gl-rES-w400dp-h1200dp")
    fun galicianCardUsesOnlyLocalizedOpenAction() = assertLocalizedOpen("Abrir sitio")

    @Test
    @Config(qualifiers = "eu-rES-w400dp-h1200dp")
    fun basqueCardUsesOnlyLocalizedOpenAction() = assertLocalizedOpen("Ireki gunea")

    private fun assertLocalizedOpen(expectedLabel: String) {
        showOne()
        scrollToCard()
        val open = rule.onNodeWithTag("catalog-open-${portal.portalId.value}")
        val semantics = open.fetchSemanticsNode().config
        assertEquals(expectedLabel, semantics[SemanticsActions.OnClick].label)
        assertFalse(semantics.contains(SemanticsActions.OnLongClick))
        rule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(cardTag())), useUnmergedTree = true)
            .assertCountEquals(2)
        open.performClick()
        rule.runOnIdle { assertEquals(listOf(repo.resolveOpenTarget(portal)), opened) }
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
    }

    @Test fun geolocationIsHiddenUntilTheRegionPickerAndStillNeedsAnExplicitTap() {
        showOne()
        rule.onNodeWithText("Usar mi ubicación").assertDoesNotExist()
        rule.onNodeWithText(text(dev.junta.firmamobile.R.string.catalog_region_change)).performClick()
        rule.runOnIdle { assertEquals(0, locations) }
        rule.onNodeWithText("Usar mi ubicación").performClick()
        rule.runOnIdle { assertEquals(1, locations) }
    }

    @Test fun asynchronousCatalogLoadDoesNotShowTheNoResultsWarning() {
        state.value = PortalCatalogUiState(catalogLoading = true); show()
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag("catalog-loading"))
        rule.onNodeWithTag("catalog-loading").assertIsDisplayed()
        rule.runOnIdle { state.value = oneState() }
        rule.onNodeWithTag("catalog-loading").assertDoesNotExist()
        scrollToCard(); rule.onNodeWithTag("catalog-open-${portal.portalId.value}").assertIsDisplayed()
    }

    @Test fun fullCatalogKeepsOnlyABoundedVisibleSubsetComposed() {
        state.value = PortalCatalogUiState(searchText = "synthetic visible list", sections = listOf(
            PortalCatalogSection(PortalCatalogSectionKind.NATIONAL, repo.portals())))
        show()
        val cards = SemanticsMatcher("catalog card") {
            it.config.contains(SemanticsProperties.TestTag) &&
                it.config[SemanticsProperties.TestTag].startsWith("catalog-card-")
        }
        val lastPortalTag = "catalog-open-${repo.portals().last().portalId.value}"
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag(lastPortalTag))
        val composed = rule.onAllNodes(cards, useUnmergedTree = true).fetchSemanticsNodes().size
        assertTrue("The full catalog must remain lazy; composed=$composed", composed in 1..24)
    }

    @Test fun onePrimaryButtonFitsANarrowCardWithLargeText() {
        rule.setContent {
            JuntaFirmaTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.8f)) {
                    Box(Modifier.width(280.dp).verticalScroll(rememberScrollState())) {
                        CatalogPortalCard(portal, false, { opened += repo.resolveOpenTarget(it) }, {})
                    }
                }
            }
        }
        rule.onNodeWithTag("catalog-open-${portal.portalId.value}").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(listOf(repo.resolveOpenTarget(portal)), opened) }
    }

    private fun text(resource: Int) =
        org.robolectric.RuntimeEnvironment.getApplication().getString(resource)

    private fun cardTag() = "catalog-card-${portal.portalId.value}"
    private fun scrollToCard() = rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag(cardTag()))
    private fun oneState() = PortalCatalogUiState(
        searchText = "synthetic one item",
        sections = listOf(
            PortalCatalogSection(PortalCatalogSectionKind.NATIONAL, listOf(portal)),
        ),
    )
    private fun showOne() { state.value = oneState(); show() }
    private fun show() {
        rule.setContent {
            JuntaFirmaTheme {
                PortalCatalogScreen(state.value, {}, {}, { locations++ }, {}, {}, {}, { favorites += it },
                    { opened += repo.resolveOpenTarget(it) }, {}, {})
            }
        }
    }
}
