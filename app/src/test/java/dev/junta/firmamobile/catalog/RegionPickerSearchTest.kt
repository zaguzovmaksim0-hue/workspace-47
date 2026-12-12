package dev.junta.firmamobile.catalog

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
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
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    private val regionalQueries = mapOf(
        "Andalucía" to PortalRegionCode.ANDALUSIA,
        "Aragón" to PortalRegionCode.ARAGON,
        "Asturies" to PortalRegionCode.ASTURIAS,
        "Principado de Asturias" to PortalRegionCode.ASTURIAS,
        "Cantabria" to PortalRegionCode.CANTABRIA,
        "Castilla y León" to PortalRegionCode.CASTILE_AND_LEON,
        "Castilla-La Mancha" to PortalRegionCode.CASTILE_LA_MANCHA,
        "Canarias" to PortalRegionCode.CANARY_ISLANDS,
        "Catalunya" to PortalRegionCode.CATALONIA,
        "Extremadura" to PortalRegionCode.EXTREMADURA,
        "Galiza" to PortalRegionCode.GALICIA,
        "Illes Balears" to PortalRegionCode.BALEARIC_ISLANDS,
        "Balears" to PortalRegionCode.BALEARIC_ISLANDS,
        "Islas Baleares" to PortalRegionCode.BALEARIC_ISLANDS,
        "Murcia" to PortalRegionCode.MURCIA,
        "Madrid" to PortalRegionCode.MADRID,
        "Nafarroa" to PortalRegionCode.NAVARRE,
        "Euskadi" to PortalRegionCode.BASQUE_COUNTRY,
        "Euskal Herria" to PortalRegionCode.BASQUE_COUNTRY,
        "La Rioja" to PortalRegionCode.LA_RIOJA,
        "Comunitat Valenciana" to PortalRegionCode.VALENCIAN_COMMUNITY,
        "País Valencià" to PortalRegionCode.VALENCIAN_COMMUNITY,
        "Comunidad Valenciana" to PortalRegionCode.VALENCIAN_COMMUNITY,
        "Ceuta" to PortalRegionCode.CEUTA,
        "Melilla" to PortalRegionCode.MELILLA,
        "CLM" to PortalRegionCode.CASTILE_LA_MANCHA,
        "CyL" to PortalRegionCode.CASTILE_AND_LEON,
        "PV" to PortalRegionCode.BASQUE_COUNTRY,
        "IB" to PortalRegionCode.BALEARIC_ISLANDS,
        "CV" to PortalRegionCode.VALENCIAN_COMMUNITY,
        "RM" to PortalRegionCode.MURCIA,
    )

    private val regionResources = mapOf(
        PortalRegionCode.SPAIN to R.string.region_spain,
        PortalRegionCode.ANDALUSIA to R.string.region_andalusia,
        PortalRegionCode.ARAGON to R.string.region_aragon,
        PortalRegionCode.ASTURIAS to R.string.region_asturias,
        PortalRegionCode.CANTABRIA to R.string.region_cantabria,
        PortalRegionCode.CASTILE_AND_LEON to R.string.region_castile_and_leon,
        PortalRegionCode.CASTILE_LA_MANCHA to R.string.region_castile_la_mancha,
        PortalRegionCode.CANARY_ISLANDS to R.string.region_canary_islands,
        PortalRegionCode.CATALONIA to R.string.region_catalonia,
        PortalRegionCode.EXTREMADURA to R.string.region_extremadura,
        PortalRegionCode.GALICIA to R.string.region_galicia,
        PortalRegionCode.BALEARIC_ISLANDS to R.string.region_balearic_islands,
        PortalRegionCode.MURCIA to R.string.region_murcia,
        PortalRegionCode.MADRID to R.string.region_madrid,
        PortalRegionCode.NAVARRE to R.string.region_navarre,
        PortalRegionCode.BASQUE_COUNTRY to R.string.region_basque_country,
        PortalRegionCode.LA_RIOJA to R.string.region_la_rioja,
        PortalRegionCode.VALENCIAN_COMMUNITY to R.string.region_valencian_community,
        PortalRegionCode.CEUTA to R.string.region_ceuta,
        PortalRegionCode.MELILLA to R.string.region_melilla,
    )

    private fun namesForLocale(language: String): Map<PortalRegionCode, String> {
        val context = RuntimeEnvironment.getApplication()
        val config = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
        }
        val localized = context.createConfigurationContext(config)
        return regionResources.mapValues { (_, id) -> localized.getString(id) }
    }

    @Test
    fun seededRegionalAliasesAndAcronymsMatchUniquelyInAllFiveLocales() {
        val random = Random(2601)
        val spanishNames = namesForLocale("es")
        for (language in listOf("es", "en", "ca", "eu", "gl").shuffled(random)) {
            val names = namesForLocale(language)
            for ((name, expected) in regionalQueries.entries.shuffled(random)) {
                repeat(8) {
                    val query = randomAliasVariant(name, random)
                    val selected = PortalRegionCode.entries.random(random)
                    assertEquals(
                        "$language: $query",
                        listOf(expected),
                        filterRegionPickerRegions(selected, query, names, spanishNames),
                    )
                }
            }
        }
    }

    private fun randomAliasVariant(name: String, random: Random): String {
        val variant = when (random.nextInt(3)) {
            0 -> name
            1 -> Normalizer.normalize(name, Normalizer.Form.NFD)
            else -> normalizeRegionPickerQuery(name)
        }
        val mixed = variant.map { char ->
            when {
                char == ' ' || char == '-' -> listOf(" ", "  ", "\t", "\u00a0", "-").random(random)
                random.nextBoolean() -> char.uppercaseChar().toString()
                else -> char.lowercaseChar().toString()
            }
        }.joinToString("")
        return " \t$mixed\u00a0"
    }

    @Test
    fun regionalAliasesAndExactAcronymsHaveConcreteRegressions() {
        for ((query, expected) in regionalQueries) {
            assertEquals(query, listOf(expected), filterRegionPickerRegions(
                PortalRegionCode.SPAIN, query, local, spanish,
            ))
        }
        assertEquals(listOf(PortalRegionCode.CASTILE_LA_MANCHA), filterRegionPickerRegions(
            PortalRegionCode.SPAIN, "Castilla – La Mancha", local, spanish,
        ))
        assertEquals(
            listOf(PortalRegionCode.CASTILE_LA_MANCHA, PortalRegionCode.CASTILE_AND_LEON),
            filterRegionPickerRegions(PortalRegionCode.CASTILE_LA_MANCHA, "castilla", local, spanish),
        )
    }

    @Test
    fun acronymsNeverMatchSubstringsOfUnrelatedNamesOrOtherQueries() {
        val spanishNames = namesForLocale("es")
        val acronyms = regionalQueries.filterKeys { it.length <= 3 }
        for (language in listOf("es", "en", "ca", "eu", "gl")) {
            val names = namesForLocale(language)
            for ((acronym, expected) in acronyms) {
                val unrelatedNames = names.mapValues { (region, name) ->
                    if (region == expected) name else "$name x${acronym}x"
                }
                assertEquals(listOf(expected), filterRegionPickerRegions(
                    PortalRegionCode.SPAIN, "($acronym)", unrelatedNames, spanishNames,
                ))
                for (unknown in listOf("x${acronym}x", "$acronym CCAA", "CCAA")) {
                    assertTrue(filterRegionPickerRegions(
                        expected, unknown, names, spanishNames,
                    ).isEmpty())
                }
            }
        }
    }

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
    fun provinceAndNationalQueriesWorkInEveryLocaleWithoutWideningPortalSearch() {
        val spanishNames = namesForLocale("es")
        val queries = mapOf(
            "Cádi" to PortalRegionCode.ANDALUSIA,
            "Malaga" to PortalRegionCode.ANDALUSIA,
            "A Coruña" to PortalRegionCode.GALICIA,
            "Araba/Álava" to PortalRegionCode.BASQUE_COUNTRY,
            "Santa Cruz de Tener" to PortalRegionCode.CANARY_ISLANDS,
            "Provincia de Huesca" to PortalRegionCode.ARAGON,
            "València" to PortalRegionCode.VALENCIAN_COMMUNITY,
            "AGE" to PortalRegionCode.SPAIN,
            "All of Spain" to PortalRegionCode.SPAIN,
        )
        val allNames = listOf("es", "ca", "gl", "en", "eu").associateWith(::namesForLocale)
        for ((locale, names) in allNames) {
            fun results(query: String) = filterRegionPickerRegions(
                PortalRegionCode.MADRID, query, names, spanishNames,
            )
            for ((query, expected) in queries) {
                assertEquals("$locale: $query", listOf(expected), results(query))
            }
            for (labels in allNames.values) {
                for ((expected, label) in labels) {
                    assertEquals("$locale: $label", listOf(expected), results(label))
                }
            }
            assertTrue(results("Cádiz/Bilbao").isEmpty())
            assertTrue(results("Cádiz desconocido").isEmpty())
        }
        assertTrue("Cádiz" !in PortalRegionResolver.searchNames(PortalRegionCode.ANDALUSIA))
    }

    @Test
    @Config(qualifiers = "eu-rES-w320dp-h640dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun longRegionOrProvinceHintWrapsAtDoubleFontInsteadOfHidingTheProvinceOption() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                JuntaFirmaTheme {
                    // The search column gets 240dp on a 600dp-wide landscape layout.
                    Box(Modifier.width(240.dp)) {
                        RegionPickerSearchContent(
                            selectedRegion = PortalRegionCode.MADRID,
                            nameResources = regionResources,
                            heading = {},
                            location = {},
                            option = { _, _ -> },
                        )
                    }
                }
            }
        }
        // Two text lines are taller than the 48dp field or a single double-scale line.
        val search = rule.onNodeWithTag("region-picker-search")
        search.assertIsDisplayed().assertHeightIsAtLeast(64.dp)
        search.performClick().performTextReplacement("Araba")
        rule.onNodeWithTag("region-picker-search-clear").assertIsDisplayed().performClick()
        search.assertIsDisplayed().assertHeightIsAtLeast(64.dp)
    }

    @Test
    fun manualProvinceSearchNeedsNeitherLocationNorAutomaticSelection() {
        val selections = mutableListOf<PortalRegionCode>()
        var locationCalls = 0
        openPicker(selections, onLocation = { locationCalls++ })
        val search = rule.onNodeWithTag("region-picker-search")
        search.performClick().performTextReplacement("CADIZ")
        search.performImeAction()
        scrollTo(regionOption("Andalusia"))
        option("Andalusia").assertIsDisplayed()
        rule.runOnIdle {
            assertTrue(selections.isEmpty())
            assertEquals(0, locationCalls)
        }
        option("Andalusia").performClick()
        rule.runOnIdle {
            assertEquals(listOf(PortalRegionCode.ANDALUSIA), selections)
            assertEquals(0, locationCalls)
        }
    }

    @Test
    fun rejectedPasteSurvivesEditorEmptyEchoUntilExplicitClearOrReplacement() {
        val random = Random(732)
        repeat(128) {
            val before = if (random.nextBoolean()) "" else "Madrid"
            val rejected = nextRegionPickerDraft(before, "Cádiz".padEnd(random.nextInt(181, 8193)))
            assertEquals(null, rejected)
            assertEquals(null, nextRegionPickerDraft(rejected, ""))
            assertEquals("Cádiz", nextRegionPickerDraft(rejected, "Cádiz"))
            assertEquals("", nextRegionPickerDraft("Cádiz", ""))
        }
    }

    @Test
    fun oversizedPasteShowsRecoverableMessageWithoutSavingThePasteOrChangingRegion() {
        val selections = mutableListOf<PortalRegionCode>()
        var locationCalls = 0
        openPicker(selections, onLocation = { locationCalls++ })
        val search = rule.onNodeWithTag("region-picker-search")
        search.performClick().performTextReplacement("Madrid".padEnd(8192))
        search.performImeAction()
        assertEquals("", search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        scrollTo(hasText("Enter just the region or province name."))
        rule.onNodeWithText("Enter just the region or province name.").assertIsDisplayed()
        option("Community of Madrid").assertDoesNotExist()
        rule.onNodeWithTag("region-picker-empty-clear").performClick()
        search.performClick().performTextReplacement("Madrid")
        search.performImeAction()
        scrollTo(regionOption("Community of Madrid"))
        option("Community of Madrid").assertIsSelected()
        rule.runOnIdle {
            assertTrue(selections.isEmpty())
            assertEquals(0, locationCalls)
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

        rule.onNodeWithTag("region-picker-search").assertIsDisplayed()
        search.performClick().performTextReplacement("xyz-no-region")
        search.performImeAction()
        scrollTo(hasTestTag("region-picker-empty-clear"))
        rule.onNodeWithTag("region-picker-empty-clear").assertIsDisplayed().performClick()
        rule.onNodeWithTag("region-picker-empty").assertDoesNotExist()
        scrollTo(regionOption("Community of Madrid"))
        option("Community of Madrid").assertIsSelected()
        rule.runOnIdle { assertTrue(selections.isEmpty()) }

        rule.onNodeWithTag("region-picker-search").assertIsDisplayed()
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
        rule.onNodeWithTag("region-picker-search").assertIsDisplayed()
    }

    private fun scrollTo(matcher: SemanticsMatcher) =
        rule.onNodeWithTag("region-picker-list").performScrollToNode(matcher)

    private fun regionOption(name: String) =
        hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)

    private fun option(name: String) = rule.onNode(regionOption(name))
}
