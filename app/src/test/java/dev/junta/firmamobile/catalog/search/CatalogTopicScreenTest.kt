package dev.junta.firmamobile.catalog.search

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.PortalCatalogRepository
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
@Config(qualifiers = "es-rES-w320dp-h640dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogTopicScreenTest {
    @get:Rule val rule = createComposeRule()

    @Test fun eachStandaloneTopicCanBeReadChosenAndClearedInOneTapAtDoubleScale() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val repository = PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        )
        val taxonomy = checkNotNull(repository.intentIndex(resources)).taxonomy
        val selected = mutableStateOf<CatalogTopic?>(null)
        val language = mutableStateOf(Locale.forLanguageTag("es"))
        val taps = mutableListOf<CatalogTopic?>()
        val onSelect: (CatalogTopic?) -> Unit = {
            taps.add(it)
            selected.value = it
        }
        rule.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply { setLocale(language.value) }
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalConfiguration provides configuration,
            ) {
                JuntaFirmaTheme {
                    Column(Modifier.width(280.dp)) {
                        val facet = CatalogTopicFacet(taxonomy, selected.value)
                        CatalogTopicBar(facet, onSelect)
                        CatalogClearTopic(facet, onSelect)
                    }
                }
            }
        }
        var expectedTaps = 0
        for (tag in listOf("es", "ca", "eu", "gl", "en")) {
            val locale = Locale.forLanguageTag(tag)
            rule.runOnIdle { language.value = locale }
            for (topic in CatalogTopic.entries) {
                val chip = rule.onNodeWithTag("catalog-topic-" + topic.key)
                chip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsNotSelected()
                chip.performClick()
                chip.performScrollTo().assertIsSelected()
                val facet = CatalogTopicFacet(taxonomy, topic)
                assertLabel(facet.label(topic, locale))
                rule.runOnIdle {
                    assertEquals(++expectedTaps, taps.size)
                    assertEquals(topic, taps.last())
                }
                val action = chip.fetchSemanticsNode().config[SemanticsActions.OnClick].label
                assertEquals(facet.clearLabel(locale), action)
                if (topic == CatalogTopic.TAXES) {
                    rule.onNodeWithTag("catalog-remove-topic").assertHeightIsAtLeast(48.dp).performClick()
                } else {
                    chip.performClick()
                }
                rule.runOnIdle {
                    assertEquals(++expectedTaps, taps.size)
                    assertEquals(null, taps.last())
                }
                rule.onNodeWithTag("catalog-remove-topic").assertDoesNotExist()
            }
        }
    }

    private fun assertLabel(value: String) {
        val node = rule.onNodeWithText(value, useUnmergedTree = true)
        val result = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(action(result)) }
        val layout = result.single()
        // An intrinsic-width chip can allocate a paragraph wider than its text (e.g. 230px
        // for 91.75px of ink). Check actual lines and glyphs instead of allocation width.
        assertFalse(value, layout.didOverflowHeight)
        for (offset in value.indices.filterNot { value[it].isWhitespace() }) {
            val glyph = layout.getBoundingBox(offset)
            val details = "$value[$offset]: $glyph in ${layout.size}"
            assertTrue(details, glyph.left >= -0.5f && glyph.right <= layout.size.width + 0.5f)
            assertTrue(details, glyph.top >= -0.5f && glyph.bottom <= layout.size.height + 0.5f)
        }
        assertEquals(value.length, layout.getLineEnd(layout.lineCount - 1))
    }
}
