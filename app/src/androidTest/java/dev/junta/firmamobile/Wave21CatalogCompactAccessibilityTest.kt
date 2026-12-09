package dev.junta.firmamobile

import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.catalog.CatalogEmptyActions
import dev.junta.firmamobile.catalog.CatalogFilterEmptyNotice
import dev.junta.firmamobile.catalog.CatalogPortalCard
import dev.junta.firmamobile.catalog.CatalogQuickFilters
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogItem
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.PortalGovernmentLevel
import dev.junta.firmamobile.catalog.PortalId
import dev.junta.firmamobile.catalog.PortalInventoryStatus
import dev.junta.firmamobile.catalog.PortalMechanism
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.PortalSupportStatus
import dev.junta.firmamobile.catalog.PublicCatalogStatus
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

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave21CatalogCompactAccessibilityTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun selectedChoicesResetAndFavoriteAreReachableAt320DpAnd200Percent() {
        val portal = longPortal()
        val state = mutableStateOf(PortalCatalogUiState(
            selectedRegion = PortalRegionCode.ANDALUSIA,
            filter = PortalCatalogFilter.ELECTRONIC_SIGNATURE,
            regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL,
            searchText = "missing", favoritePortalIds = setOf(portal.portalId),
        ))
        var opened = 0
        var toggled = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val config = Configuration(LocalConfiguration.current).apply { screenWidthDp = 320; fontScale = 2f }
                    CompositionLocalProvider(
                        LocalConfiguration provides config,
                        LocalDensity provides Density(LocalDensity.current.density, 2f),
                    ) {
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
                                CatalogPortalCard(portal, portal.portalId in state.value.favoritePortalIds,
                                    { opened++ }, {
                                        toggled++
                                        state.value = state.value.copy(favoritePortalIds = emptySet())
                                    })
                            }
                        }
                    }
                }
            }
            rule.onNodeWithTag("catalog-filter-ELECTRONIC_SIGNATURE").assertIsDisplayed().assertIsSelected()
            rule.onNodeWithTag("catalog-scope-SELECTED_AND_NATIONAL").assertIsDisplayed().assertIsSelected()
            rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
                useUnmergedTree = true).assertCountEquals(0)
            rule.onNodeWithTag("catalog-clear-filters").performScrollTo().assertIsDisplayed().performClick()
            rule.onNodeWithTag("catalog-clear-search").performScrollTo().assertIsDisplayed().performClick()
            rule.onNodeWithTag("catalog-filter-ALL").performScrollTo().assertIsSelected()
            rule.onNodeWithTag("catalog-scope-ALL").performScrollTo().assertIsSelected()
            rule.runOnIdle {
                assertEquals("", state.value.searchText)
                assertEquals(setOf(portal.portalId), state.value.favoritePortalIds)
            }
            assertFullText(portal.displayName, 3)
            assertFullText(portal.organization, 2)
            assertFullText(portal.entryUrl.host, 0)
            // The clickable open surface intentionally merges the status into its accessible label.
            rule.onNodeWithTag("catalog-status-${portal.portalId.value}", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("catalog-favorite-${portal.portalId.value}").performScrollTo().assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performTouchInput { click() }
            rule.runOnIdle {
                assertEquals(1, toggled)
                assertEquals(0, opened)
                assertTrue(state.value.favoritePortalIds.isEmpty())
            }
        }
    }

    @Test
    fun favoriteSelectionTransitionsAt320DpAndRealSystemFontScales() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = 25_000L) {
                    context.resources.configuration.fontScale == scale
                }
                exerciseFavoriteTransitions(scale)
            }
        } finally {
            shell(
                if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original",
            )
            assertEquals(original, shell("settings get system font_scale").trim())
            rule.waitUntil(timeoutMillis = 25_000L) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseFavoriteTransitions(scale: Float) {
        val random = Random(3002)
        val concrete = longPortal()
        val seeded = List(3) { index ->
            concrete.copy(
                portalId = PortalId("wave30-seeded-$index"),
                displayName = "Portal ${random.nextInt(1000, 10000)} ${concrete.displayName}",
            )
        }
        val portals = listOf(concrete) + seeded
        val favorites = mutableStateOf(emptySet<PortalId>())
        val toggles = mutableListOf<PortalId>()
        val opens = mutableListOf<PortalId>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val labels = mutableMapOf<PortalId, Pair<String, String>>()
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                portals.forEach { portal ->
                    labels[portal.portalId] = activity.getString(
                        R.string.catalog_favorite_add_description, portal.displayName,
                    ) to activity.getString(R.string.catalog_favorite_remove_description, portal.displayName)
                }
                activity.setContent {
                    val config = Configuration(LocalConfiguration.current).apply { screenWidthDp = 320 }
                    CompositionLocalProvider(LocalConfiguration provides config) {
                        JuntaFirmaTheme {
                            Column(
                                Modifier.width(320.dp).testTag("wave30-catalog-width")
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                portals.forEach { portal ->
                                    CatalogPortalCard(
                                        portal = portal,
                                        isFavorite = portal.portalId in favorites.value,
                                        onOpen = { opens.add(it.portalId) },
                                        onToggleFavorite = {
                                            toggles.add(it.portalId)
                                            favorites.value = if (it.portalId in favorites.value) {
                                                favorites.value - it.portalId
                                            } else {
                                                favorites.value + it.portalId
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            rule.onNodeWithTag("wave30-catalog-width").assertWidthIsEqualTo(320.dp)
            val expectedToggles = mutableListOf<PortalId>()
            for (portal in listOf(concrete) + seeded.shuffled(random)) {
                val (addLabel, removeLabel) = labels.getValue(portal.portalId)
                assertFavoriteState(portal, false, addLabel)
                repeat(if (portal == concrete) 1 else random.nextInt(1, 4)) {
                    rule.onNodeWithTag("catalog-favorite-${portal.portalId.value}")
                        .performTouchInput { click() }
                    expectedToggles.add(portal.portalId)
                    assertFavoriteState(portal, true, removeLabel)
                    rule.runOnIdle {
                        assertEquals(expectedToggles, toggles)
                        assertEquals(setOf(portal.portalId), favorites.value)
                        assertTrue(opens.isEmpty())
                    }
                    rule.onNodeWithTag("catalog-favorite-${portal.portalId.value}")
                        .performTouchInput { click() }
                    expectedToggles.add(portal.portalId)
                    assertFavoriteState(portal, false, addLabel)
                    rule.runOnIdle {
                        assertEquals(expectedToggles, toggles)
                        assertTrue(favorites.value.isEmpty())
                        assertTrue(opens.isEmpty())
                    }
                }
            }
        }
    }

    private fun assertFavoriteState(portal: PortalCatalogItem, selected: Boolean, label: String) {
        rule.onNodeWithTag("catalog-favorite-${portal.portalId.value}")
            .performScrollTo().assertIsDisplayed().assertHasClickAction()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, selected))
            .assertContentDescriptionEquals(label)
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private fun assertFullText(value: String, minimumLines: Int) {
        val node = rule.onNodeWithText(value, useUnmergedTree = true)
        node.performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(action(layouts)) }
        val layout = layouts.single()
        assertFalse(value, layout.hasVisualOverflow)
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
