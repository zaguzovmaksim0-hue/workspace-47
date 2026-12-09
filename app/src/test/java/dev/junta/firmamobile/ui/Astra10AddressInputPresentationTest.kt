package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.catalog.CatalogAddressCard
import dev.junta.firmamobile.catalog.CatalogAddressInput
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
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

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h640dp")
class Astra10AddressInputPresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun longSpanishHostsWrapInFullAndPasteNeverCrowdsTheNarrowField() {
        RuntimeEnvironment.setFontScale(2f)
        var pasted = 0
        rule.setContent {
            JuntaFirmaTheme {
                var draft by remember { mutableStateOf(CatalogAddressInput.empty()) }
                val density = Density(LocalDensity.current.density, 2f)
                CompositionLocalProvider(LocalDensity provides density) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        CatalogAddressCard(
                            draft, { draft = draft.edit(it) }, { pasted++ }, { draft = draft.clear() }, {},
                        )
                    }
                }
            }
        }
        rule.onNode(hasTestTag("catalog-address-paste") and hasAnyAncestor(hasTestTag(FIELD)), true)
            .assertDoesNotExist()
        node("catalog-address-paste").performScrollTo().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            .performClick()
        for (host in listOf("sede.agenciatributaria.gob.es", "sede.administracion.gob.es")) {
            node(FIELD).performTextReplacement("https://$host/tramite?ticket=fixture")
            val result = fullLayout(rule.onNodeWithTag("catalog-address-host", true).performScrollTo())
            assertEquals(RuntimeEnvironment.getApplication().getString(R.string.catalog_address_destination, host),
                result.layoutInput.text.text)
            assertTrue("The actual host should wrap, not ellipsize", result.lineCount > 1)
            node("catalog-address-clear").performScrollTo().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                .performClick()
            node("catalog-address-host").assertDoesNotExist()
        }
        rule.runOnIdle { assertEquals(1, pasted) }
    }

    @Test fun dialogWrapsAndClearOrInvalidGoCannotOpenAnAddress() {
        RuntimeEnvironment.setFontScale(2f)
        val opened = mutableListOf<URI>()
        val app = RuntimeEnvironment.getApplication()
        val host = "sede.agenciatributaria.gob.es"
        rule.setContent { JuntaFirmaTheme { PublicWebOpenDialog({ opened += it }, {}) } }
        node("public-web-address-clear").assertDoesNotExist()
        val title = rule.onNodeWithText(app.getString(R.string.public_web_open_title), useUnmergedTree = true)
        fullLayout(title.performScrollTo())
        node(FIELD).performTextReplacement("http://$host")
        node(FIELD).performImeAction()
        node("public-web-open-confirm").assertIsNotEnabled()
        node("public-web-address-clear").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        node("public-web-address-clear").assertDoesNotExist()
        node(FIELD).performTextReplacement("$host/cita?v=a%2Fb#paso")
        fullLayout(rule.onNodeWithTag("public-web-destination", true).performScrollTo())
        fullLayout(rule.onNodeWithText(app.getString(R.string.public_browsing_open), useUnmergedTree = true))
        fullLayout(rule.onNodeWithText(app.getString(R.string.cancel), useUnmergedTree = true))
        node(FIELD).performImeAction()
        node("public-web-open-confirm").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(listOf(URI("https://$host/cita?v=a%2Fb#paso")), opened) }
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)

    private fun fullLayout(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        return results.single().also {
            assertFalse("Clipped text: ${it.layoutInput.text}", it.hasVisualOverflow)
            assertEquals(it.layoutInput.text.length, it.getLineEnd(it.lineCount - 1, visibleEnd = false))
        }
    }

    private companion object { const val FIELD = "public-web-address" }
}

class Astra10AddressSubmissionPropertyTest {
    @Test fun seededOnlyCurrentAcceptedDraftIsSubmittedAndThePreviewIsOnlyItsHost() {
        val random = Random(0xA103)
        repeat(512) { i ->
            val host = "sede-${random.nextInt(10000)}.example.es"
            val valid = random.nextBoolean()
            val draft = if (valid) "$host/entrada?ticket=$i#paso" else "http://$host/entrada"
            val current = if (random.nextBoolean()) draft else draft + "x"
            val open = random.nextBoolean()
            val accepted = PublicBrowserAddress.parseUserInput(draft)
            assertEquals(if (valid) host else null, CatalogAddressInput.empty().edit(draft).hostPreview)
            val expected = if (valid && open && current == draft) URI("https://$draft") else null
            assertEquals(expected, currentPublicAddress(open, current, draft, accepted))
        }
    }
}
