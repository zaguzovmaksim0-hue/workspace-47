package dev.junta.firmamobile.catalog

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class Wave12CatalogAddressUxTest {
    @Test
    fun exampleOpensOnlyOnSubmitAndClearDoesNotNavigate() {
        val host = "sede.agenciatributaria.gob.es"
        assertEquals(host, CatalogAddressInput.EXAMPLE_HOST)
        val draft = CatalogAddressInput.empty().edit("  $host  ")
        assertFalse(draft.opening)
        assertTrue(draft.showClearAction)
        assertEquals("https://$host", draft.submit().destination.toString())
        val cleared = draft.clear()
        assertFalse(cleared.showClearAction)
        assertNull(cleared.submit().destination)
    }

    @Test
    fun seededEntryAndHintsNeverChangeOrPartiallyOpenAnAddress() {
        val rng = Random(0xCA12)
        repeat(240) { index ->
            val host = "sede${rng.nextInt(999)}.example.org"
            val suffix = "/trámite/$index?q=a%2Fb#paso"
            val spaces = " ".repeat(rng.nextInt(1, 5))
            val (typed, expectedError) = when (index % 6) {
                0 -> "$spaces$host$suffix$spaces" to null
                1 -> "https://$host$suffix" to null
                2 -> "${listOf("http", "ftp", "file").random(rng)}://$host" to CatalogAddressInput.Error.INVALID
                3 -> spaces to CatalogAddressInput.Error.EMPTY
                4 -> "x".repeat(CatalogAddressInput.MAX_INPUT_CHARS + 1) to CatalogAddressInput.Error.TOO_LONG
                else -> "" to CatalogAddressInput.Error.EMPTY
            }
            val draft = CatalogAddressInput.empty().edit(typed)
            assertEquals(draft.text.isNotEmpty(), draft.showClearAction)
            val result = draft.submit()
            assertEquals(expectedError, result.state.error)
            if (expectedError == null) {
                assertEquals(host, draft.hostPreview)
                assertEquals("https://$host$suffix", result.destination.toString())
                assertNull(result.state.submit().destination)
            } else {
                assertNull(result.destination)
                assertFalse(result.state.opening)
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w360dp-h960dp")
class Wave12CatalogAddressLayoutTest {
    @get:Rule val rule = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun clearIsATouchTargetOnlyForRealTextAndRestoresTheExample() {
        val opened = mutableListOf<String>()
        rule.setContent {
            JuntaFirmaTheme {
                var draft by remember { mutableStateOf(CatalogAddressInput.empty()) }
                CatalogAddressCard(
                    draft,
                    onEdit = { draft = draft.edit(it) },
                    onPaste = { draft = draft.paste(null) },
                    onClear = { draft = draft.clear() },
                    onSubmit = {
                        val result = draft.submit()
                        draft = result.state
                        result.destination?.let { opened += it.toString() }
                    },
                )
            }
        }
        val example = context.getString(R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST)
        val clear = rule.onNodeWithTag("catalog-address-clear")
        rule.onNodeWithText(example, useUnmergedTree = true).assertIsDisplayed()
        clear.assertDoesNotExist()
        rule.onNodeWithTag("catalog-address-paste").performClick()
        clear.assertDoesNotExist()
        rule.onNodeWithTag("public-web-address").performTextReplacement("http://portal.example")
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        rule.onNodeWithText(context.getString(R.string.wave12_catalog_address_invalid), useUnmergedTree = true)
            .assertIsDisplayed()
        clear.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithText(example, useUnmergedTree = true).assertIsDisplayed()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
    }

    @Test
    fun largeTextOnNarrowHeroKeepsBackCountAndRegionAction() {
        val region = "Comunidad Foral de Navarra"
        var changes = 0
        var backs = 0
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                JuntaFirmaTheme {
                    Box(Modifier.width(280.dp)) {
                        CatalogHero(region, 193, { backs++ }, { changes++ })
                    }
                }
            }
        }
        val count = context.resources.getQuantityString(R.plurals.catalog_section_service_count, 193, 193)
        rule.onNodeWithText(count).assertIsDisplayed()
        rule.onNodeWithText(region, useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("catalog-region-selector").assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithContentDescription(context.getString(R.string.catalog_back_to_certificate))
            .assertWidthIsAtLeast(48.dp).performClick()
        rule.runOnIdle { assertEquals(1, changes); assertEquals(1, backs) }
    }
}
