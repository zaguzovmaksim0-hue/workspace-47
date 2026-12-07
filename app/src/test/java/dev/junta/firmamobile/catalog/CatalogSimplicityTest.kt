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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.*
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
    private val opened = mutableListOf<PortalOpenTarget?>(); private val universal = mutableListOf<PortalOpenTarget?>()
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
            assertTrue(universal.isEmpty())
            assertTrue(favorites.isEmpty())
        }
    }

    @Test fun longPressOffersExplicitUniversalRecoveryWithoutOpeningAutomatically() {
        showOne(); scrollToCard()
        rule.onNodeWithText(portal.displayName).performTouchInput { longClick() }
        rule.onNodeWithTag("catalog-site-options").assertIsDisplayed()
        rule.runOnIdle { assertTrue(opened.isEmpty()); assertTrue(universal.isEmpty()) }
        rule.onNodeWithTag("catalog-open-profile-${portal.portalId.value}").assertDoesNotExist()
        rule.onNodeWithText("Abrir en modo universal (sin perfil)").assertIsDisplayed()
        rule.onNodeWithTag("catalog-open-universal-${portal.portalId.value}").performClick()
        rule.runOnIdle {
            assertTrue(opened.isEmpty())
            assertEquals(listOf(PortalOpenTarget.PublicWeb(checkNotNull(repo.resolveLaunch(portal)).entryUrl)), universal)
        }
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
    }

    @Test fun screenReaderOptionsRetainFavoriteManagementWithoutASecondFavoriteButton() {
        showOne(); scrollToCard()
        val actions = rule.onNodeWithTag(cardTag()).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle { assertEquals(1, actions.size); assertTrue(actions.single().action()) }
        rule.onNodeWithTag("catalog-option-favorite").performClick()
        rule.runOnIdle { assertEquals(listOf(portal.portalId), favorites); assertTrue(opened.isEmpty()) }
        rule.onNodeWithTag("catalog-site-options").assertDoesNotExist()
    }

    @Test fun visibleOptionsKeyHasAnIndependentTouchTargetAndDoesNotOpenThePortal() {
        showOne()
        val tag = "catalog-options-${portal.portalId.value}"
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasTestTag(tag))
        rule.onNodeWithTag(tag)
            .assertIsDisplayed()
            .assertContentDescriptionEquals(text(dev.junta.firmamobile.R.string.catalog_site_options))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { click() }
        rule.onNodeWithTag("catalog-site-options").assertIsDisplayed()
        rule.runOnIdle {
            assertTrue(opened.isEmpty())
            assertTrue(universal.isEmpty())
            assertTrue(favorites.isEmpty())
        }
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
        assertTrue("183 catalog rows must remain lazy; composed=$composed", composed in 1..24)
    }

    @Test fun onePrimaryButtonFitsANarrowCardWithLargeText() {
        rule.setContent {
            JuntaFirmaTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.8f)) {
                    Box(Modifier.width(280.dp).verticalScroll(rememberScrollState())) {
                        CatalogPortalCard(portal, false, { opened += repo.resolveOpenTarget(it) }, {}, {})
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
                    { opened += repo.resolveOpenTarget(it) }, {}, {},
                    onOpenUniversalPortal = { universal += repo.resolveUniversalOpenTarget(it) })
            }
        }
    }
}
