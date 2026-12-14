package dev.junta.firmamobile.catalog.search

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogDiscoveryEngine
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.shell.FirmaShellSlots
import dev.junta.firmamobile.ui.shell.LocalShellSlots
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w412dp-h3200dp-port-mdpi", sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CatalogPhonePolishTest {
    @get:Rule val rule = createComposeRule()
    private val width = mutableStateOf(412)
    private val scale = mutableStateOf(1f)

    @Test fun anEmptyHistoryStillShowsTwoRealServicesAndOpensTheRestOnRequest() {
        val rows = render()
        val heading = rule.onNodeWithText("Servicios estatales")
        rule.onNodeWithTag(rows.first()).assertIsDisplayed()
        assertTrue("first card fits above the dock", bounds(rows.first()).bottom <= 640.dp)
        rule.onNodeWithTag(rows[1]).assertIsDisplayed()
        rule.onNodeWithTag(rows[2]).assertDoesNotExist()
        heading.performClick()
        rule.onNodeWithTag(rows[2]).assertIsDisplayed()
        heading.performClick()
        rule.onNodeWithTag(rows.first()).assertIsDisplayed()
        rule.onNodeWithTag(rows[2]).assertDoesNotExist()
    }

    @Test fun focusedVidaOffersEditsAndExplainsTheSamePortalWithoutNavigating() {
        render()
        rule.onNodeWithContentDescription("Volver al certificado").assertDoesNotExist()
        rule.onNodeWithTag("catalog-suggestions").assertDoesNotExist()
        val field = rule.onNodeWithTag("public-web-address")
        field.performClick()
        rule.onNodeWithTag("catalog-suggestion-0").assertTextContains("Vida laboral").assertIsDisplayed()
        field.performTextReplacement("vida")
        rule.onNodeWithTag("catalog-reason-tgss-importass", true).assertTextContains("Tema: vida laboral")
        rule.onNodeWithTag("catalog-suggestion-1").assertTextContains("Informe de vida laboral")
        rule.onNodeWithTag("catalog-suggestion-0").performClick()
        field.assertTextContains("vida laboral")
        rule.onNodeWithTag("catalog-suggestions").assertDoesNotExist()
        rule.onNodeWithTag("catalog-open-tgss-importass").assertIsDisplayed()
        field.performClick().performTextReplacement("https://portal.example/vida")
        rule.onNodeWithTag("catalog-suggestions").assertDoesNotExist()
        rule.onNodeWithTag("public-web-open-confirm").assertIsDisplayed()
    }

    @Test fun groupBoundsStaySeparateWithAndWithoutSuggestionsAtPhoneScales() {
        render()
        val title = rule.onNodeWithTag("catalog-title", true)
        val layouts = mutableListOf<TextLayoutResult>()
        val measure = title.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(measure(layouts)) }
        assertEquals(1, layouts.single().lineCount)
        val titleLayout = layouts.single()
        assertFalse(
            "Title ${titleLayout.size}, end ${titleLayout.getLineRight(0)}, bottom ${titleLayout.getLineBottom(0)}",
            titleLayout.hasVisualOverflow,
        )
        rule.onNodeWithTag("catalog-topic-tools").assertDoesNotExist()
        rule.onNodeWithTag("catalog-scope-row").assertDoesNotExist()
        assertTrue("leave room for the list", bounds("catalog-segments").bottom < 300.dp)
        rule.onNodeWithTag("catalog-toggle-filters").assertHeightIsAtLeast(48.dp).performClick()
        checkGroups("public-web-address")
        val field = rule.onNodeWithTag("public-web-address")
        field.performClick().performTextReplacement("vida")
        for (size in listOf(412, 360, 320)) {
            for (font in listOf(1f, 1.4f, 2f)) {
                rule.runOnIdle { width.value = size; scale.value = font }
                gap("public-web-address", "catalog-suggestions", 14)
                checkGroups("catalog-suggestions")
                rule.onNodeWithTag("catalog-suggestion-0").assertHeightIsAtLeast(48.dp)
            }
        }
    }

    private fun checkGroups(previous: String) {
        gap(previous, "catalog-toggle-filters", 10)
        gap(previous, "catalog-guided-scenarios", 10)
        gap("catalog-guided-scenarios", "catalog-topic-taxes", 10)
        for (topic in CatalogTopic.entries) gap("catalog-topic-" + topic.key, "catalog-scope-row", 10)
        gap("catalog-scope-row", "catalog-access-row", 10)
        gap("catalog-access-row", "catalog-segments", 10)
        val group = bounds("catalog-segments")
        val choice = bounds("catalog-filter-ALL")
        assertTrue(choice.left >= group.left + 4.dp && choice.top >= group.top + 4.dp)
        assertTrue(choice.bottom <= group.bottom - 4.dp)
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag, true).getUnclippedBoundsInRoot()

    private fun gap(first: String, second: String, minimum: Int) {
        val distance = bounds(second).top - bounds(first).bottom
        assertTrue("$first -> $second gap $distance at ${width.value}/${scale.value}", distance >= minimum.dp)
    }

    private fun render(): List<String> {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val repository = PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        )
        val engine = CatalogDiscoveryEngine(checkNotNull(repository.intentIndex(resources)))
        fun state(query: String): PortalCatalogUiState {
            val view = engine.render(PortalCatalogQuery(searchText = query))
            return PortalCatalogUiState(query, sections = view.sections, intent = view.intent)
        }
        val start = state("")
        val model = mutableStateOf(start)
        val slots = FirmaShellSlots()
        rule.setContent {
            val config = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = width.value
                fontScale = scale.value
            }
            CompositionLocalProvider(
                LocalShellSlots provides slots,
                LocalConfiguration provides config,
                LocalDensity provides Density(LocalDensity.current.density, scale.value),
            ) {
                JuntaFirmaTheme {
                    Box(Modifier.width(width.value.dp)) {
                        PortalCatalogScreen(
                            model.value, { model.value = state(it) }, {}, {}, {}, {}, {}, {},
                            { error("unexpected portal") }, {}, {}, onOpenPublicWeb = { error("unexpected URL") },
                        )
                    }
                }
            }
        }
        return start.sections.first().items.take(3).map { "catalog-open-" + it.portalId.value }
    }
}
