package dev.junta.firmamobile.catalog.search

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalRegionCode
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.Locale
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-rES-w320dp-h480dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogNationalActionTest {
    @get:Rule val rule = createComposeRule()

    @Test fun oneTapChangesOnlyGeographyAndTheActualCountWrapsAtDoubleScaleInFiveLanguages() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val repository = PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        )
        val index = checkNotNull(repository.intentIndex(resources))
        val query = PortalCatalogQuery(
            searchText = "padrón",
            selectedRegion = PortalRegionCode.CATALONIA,
            regionScope = PortalCatalogRegionScope.SELECTED_AND_NATIONAL,
        )
        val matches = index.find(query.searchText, query.selectedRegion?.ordinal)
        val escape = checkNotNull(CatalogNationalEscape.resolve(query, matches, index.taxonomy.copy))
        val language = mutableStateOf(Locale.forLanguageTag("es"))
        val actions = mutableListOf<PortalCatalogRegionScope>()
        rule.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply { setLocale(language.value) }
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalConfiguration provides configuration,
            ) {
                JuntaFirmaTheme {
                    Column(Modifier.width(280.dp).verticalScroll(rememberScrollState())) {
                        CatalogNationalAction(escape) { actions.add(it) }
                    }
                }
            }
        }
        for ((ordinal, tag) in listOf("es", "ca", "eu", "gl", "en").withIndex()) {
            val locale = Locale.forLanguageTag(tag)
            rule.runOnIdle { language.value = locale }
            val label = escape.label(locale)
            assertTrue(label, "(2)" in label)
            for (text in listOf(escape.title(locale), label, escape.hint(locale))) assertFullText(text)
            val button = rule.onNodeWithTag("catalog-all-spain")
            button.performScrollTo().assertHeightIsAtLeast(48.dp).assertHasClickAction().performClick()
            rule.runOnIdle { assertEquals(List(ordinal + 1) { PortalCatalogRegionScope.ALL }, actions) }
        }
    }

    private fun assertFullText(value: String) {
        val node = rule.onNodeWithText(value, useUnmergedTree = true)
        node.performScrollTo().assertIsDisplayed()
        val result = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(action(result)) }
        val layout = result.single()
        assertFalse(value, layout.didOverflowHeight)
        assertEquals(value.length, layout.getLineEnd(layout.lineCount - 1))
        for (offset in value.indices.filterNot { value[it].isWhitespace() }) {
            val bounds = layout.getBoundingBox(offset)
            val details = "$value[$offset]: $bounds in ${layout.size}; line ${layout.getLineForOffset(offset)}"
            assertTrue(details, bounds.left >= -0.5f && bounds.right <= layout.size.width + 0.5f)
            assertTrue(details, bounds.top >= -0.5f && bounds.bottom <= layout.size.height + 0.5f)
        }
    }
}
