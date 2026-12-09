package dev.junta.firmamobile.catalog

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.text.Normalizer
import kotlin.random.Random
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class RegionPickerSearchTest {
    @get:Rule val rule = createComposeRule()

    private val local = mapOf(
        PortalRegionCode.BASQUE_COUNTRY to "Basque Country",
        PortalRegionCode.CATALONIA to "Catalonia",
        PortalRegionCode.CASTILE_AND_LEON to "Castile and León",
    )
    private val spanish = mapOf(
        PortalRegionCode.BASQUE_COUNTRY to "País Vasco",
        PortalRegionCode.CATALONIA to "Cataluña",
        PortalRegionCode.CASTILE_AND_LEON to "Castilla y León",
    )

    @Test
    fun seededCaseAccentWhitespaceAndBothLanguagesMatch() {
        val random = Random(1806)
        val cases = (local.entries + spanish.entries).map { it.key to it.value }
        repeat(300) {
            val (expected, name) = cases.random(random)
            val selected = PortalRegionCode.entries.random(random)
            val variant = when (random.nextInt(3)) {
                0 -> name
                1 -> Normalizer.normalize(name, Normalizer.Form.NFD)
                else -> normalizeRegionPickerQuery(name)
            }
            val query = variant.map { char ->
                if (char == ' ') listOf(" ", "  ", "\t", "\u00a0").random(random)
                else if (random.nextBoolean()) char.uppercaseChar().toString() else char.toString()
            }.joinToString("")
            val matches = filterRegionPickerRegions(selected, " \t$query\u00a0", local, spanish)
            assertEquals(listOf(expected), matches)
        }
        assertEquals("pais vasco", normalizeRegionPickerQuery("  PAI\u0301S\t\u00a0VÁSCO "))
        assertEquals(listOf(PortalRegionCode.BALEARIC_ISLANDS), filterRegionPickerRegions(
            PortalRegionCode.SPAIN, "islas baleares", local, spanish,
        ))
        assertEquals(listOf(PortalRegionCode.VALENCIAN_COMMUNITY), filterRegionPickerRegions(
            PortalRegionCode.SPAIN, "comunidad valenciana", local, spanish,
        ))
    }

    @Test
    fun everySelectedRegionIsFirstAndBlankQueryRetainsExactlyTheStableFullList() {
        val all = PortalRegionCode.entries
        for (selected in all) {
            val expected = listOf(selected) + all.filterNot { it == selected }
            for (blank in listOf("", " ", "\t\n\u00a0")) {
                val actual = filterRegionPickerRegions(selected, blank, local, spanish)
                assertEquals(expected, actual)
                assertEquals(all.size, actual.toSet().size)
            }
            assertTrue(filterRegionPickerRegions(selected, "xyz-no-region", local, spanish).isEmpty())
        }
    }

    @Test
    fun spanishQueryUsesLocalizedDisplayAndClearDoesNotSelect() {
        val selections = mutableListOf<PortalRegionCode>()
        openPicker(selections)
        val search = rule.onNodeWithTag("region-picker-search")
        search.assertIsNotFocused().performClick().performTextReplacement("PAIS   VASCO")
        search.performImeAction()
        scrollTo(regionOption("Basque Country"))
        option("Basque Country").assertIsDisplayed()
        rule.runOnIdle { assertTrue(selections.isEmpty()) }

        scrollTo(hasTestTag("region-picker-search"))
        search.performClick().performTextReplacement("xyz-no-region")
        search.performImeAction()
        scrollTo(hasTestTag("region-picker-empty-clear"))
        rule.onNodeWithTag("region-picker-empty-clear").assertIsDisplayed().performClick()
        rule.onNodeWithTag("region-picker-empty").assertDoesNotExist()
        scrollTo(regionOption("Community of Madrid"))
        option("Community of Madrid").assertIsSelected()
        rule.runOnIdle { assertTrue(selections.isEmpty()) }

        scrollTo(hasTestTag("region-picker-search"))
        search.performClick().performTextReplacement("xyz-no-region")
        rule.onNodeWithTag("region-picker-search-clear").assertIsDisplayed().performClick()
        rule.onNodeWithTag("region-picker-empty").assertDoesNotExist()
        search.performClick().performTextReplacement("Catalonia")
        search.performImeAction()
        scrollTo(regionOption("Catalonia"))
        option("Catalonia").performClick()
        rule.runOnIdle { assertEquals(listOf(PortalRegionCode.CATALONIA), selections) }
    }

    @Test
    @Config(qualifiers = "en-rUS-w640dp-h320dp-land")
    fun landscapeAtDoubleFontScaleKeepsSearchClearAndLocationReachable() {
        val selections = mutableListOf<PortalRegionCode>()
        var locationCalls = 0
        openPicker(selections, fontScale = 2f, onLocation = { locationCalls++ })
        val search = rule.onNodeWithTag("region-picker-search")
        search.assertIsDisplayed().performClick().performTextReplacement("xyz-no-region")
        search.performImeAction()
        scrollTo(hasTestTag("region-picker-empty-clear"))
        rule.onNodeWithTag("region-picker-empty-clear").assertIsDisplayed().performClick()
        scrollTo(hasText("Use my location"))
        rule.onNodeWithText("Use my location").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(1, locationCalls)
            assertTrue(selections.isEmpty())
        }
    }

    private fun openPicker(
        selections: MutableList<PortalRegionCode>,
        fontScale: Float = 1f,
        onLocation: () -> Unit = {},
    ) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                JuntaFirmaTheme {
                    PortalCatalogScreen(
                        state = PortalCatalogUiState(selectedRegion = PortalRegionCode.MADRID),
                        onSearchTextChange = {},
                        onSelectRegion = { selections += it },
                        onUseLocation = onLocation,
                        onOpenLocationSettings = {}, onOpenAppSettings = {}, onDismissLocationMessage = {},
                        onToggleFavorite = {}, onOpenPortal = {}, onBackToCertificate = {}, onUserMessageShown = {},
                    )
                }
            }
        }
        rule.onNodeWithTag("catalog-list").performScrollToNode(hasText("Change"))
        rule.onNodeWithText("Change").performClick()
        scrollTo(hasTestTag("region-picker-search"))
    }

    private fun scrollTo(matcher: SemanticsMatcher) =
        rule.onNodeWithTag("region-picker-list").performScrollToNode(matcher)

    private fun regionOption(name: String) =
        hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)

    private fun option(name: String) = rule.onNode(regionOption(name))
}
