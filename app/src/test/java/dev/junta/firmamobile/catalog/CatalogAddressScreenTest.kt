package dev.junta.firmamobile.catalog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import dev.junta.firmamobile.testing.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Isolated JVM Compose components: no MainActivity, WebView, external service
 * or device/emulator E2E. The callback records a URI instead of opening it. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w400dp-h1200dp")
class CatalogAddressScreenTest {
    @get:Rule val rule = createComposeRule()
    private val opened = mutableListOf<URI>()
    private val ui = mutableStateOf(PortalCatalogUiState())
    private val visible = mutableStateOf(true)
    private var portalOpens = 0

    @Test fun searchFieldReplacesSeparateAddressCardWithoutAnOpeningDialog() {
        showCatalog()
        rule.onNodeWithTag("public-web-address").assertIsDisplayed()
        rule.onNodeWithTag("public-web-address").assertExists()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        rule.onNodeWithTag("public-web-open-dialog").assertDoesNotExist()
        rule.onNodeWithTag("catalog-open-public-web").assertDoesNotExist()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
    }

    @Test fun keyboardOpensABareDomainOnceAndRetainsExactRequestComponents() {
        showCatalog()
        val raw = "portal.example/a%2Fb?token=not-logged+x&v=%252F#section"
        rule.onNodeWithTag("public-web-address").performTextReplacement(raw)
        rule.onNodeWithTag("public-web-address").performImeAction()
        rule.runOnIdle { assertEquals(listOf(URI("https://$raw")), opened); assertEquals(0, portalOpens) }
    }

    @Test fun invalidInputShowsInlineErrorAndCorrectingItKeepsTheSameScreen() {
        showCatalog()
        rule.onNodeWithTag("public-web-address").performTextReplacement("http://portal.example")
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertIsDisplayed()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
        rule.onNodeWithTag("public-web-address").performTextReplacement("portal.example/correct")
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        rule.runOnIdle { assertEquals(URI("https://portal.example/correct"), opened.single()) }
    }

    @Test fun clipboardIsNotReadIntoTheFieldUntilTheUserPressesPasteAndThenOpen() {
        val clipboard = clipboard()
        clipboard.setPrimaryClip(ClipData.newPlainText("synthetic", "portal.example/pasted?state=one%2Ftwo"))
        showCatalog()
        rule.onNodeWithTag("public-web-address").assertTextContains("")
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        rule.onNodeWithTag("catalog-address-paste").performClick()
        rule.onNodeWithTag("public-web-address").assertTextContains("portal.example/pasted?state=one%2Ftwo")
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        rule.runOnIdle { assertEquals("https://portal.example/pasted?state=one%2Ftwo", opened.single().toASCIIString()) }
    }

    @Test fun pastingAServiceNameSearchesWithoutShowingAnAddressErrorOrOpeningAnything() {
        clipboard().setPrimaryClip(ClipData.newPlainText("synthetic", "  vida laboral  "))
        showCatalog()
        rule.onNodeWithTag("catalog-address-paste").performClick()
        val field = rule.onNodeWithTag("public-web-address")
        field.assertTextContains("vida laboral").performClick()
        field.performImeAction()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals("vida laboral", ui.value.searchText)
            assertTrue(opened.isEmpty())
            assertEquals(0, portalOpens)
        }
    }

    @Test fun pastingTheClaveNameLeavesTheFieldInSearchMode() {
        val text = "¿Registro en Cl@ve?"
        showCatalog()
        clipboard().setPrimaryClip(ClipData.newPlainText("synthetic", text))
        rule.onNodeWithTag("catalog-address-paste").performClick()
        val field = rule.onNodeWithTag("public-web-address")
        field.assertTextContains(text).performClick()
        field.performImeAction()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(text, ui.value.searchText)
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun retainedAddressCannotReopenOnEditorEchoAfterRejectedReplacement() {
        val random = kotlin.random.Random(732_128)
        repeat(128) {
            val old = "portal.example/procedure/" + random.nextInt(9999)
            val state = mutableStateOf(CatalogAddressSync.initial(CatalogSearchUpdate("", 0L, true)))
            val controller = CatalogAddressController(state) {}
            controller.edit(old)
            when (it % 3) {
                0 -> controller.edit(old.padEnd(8193, 'a'))
                1 -> controller.paste(null)
                else -> controller.paste(old.padEnd(8193, 'a'))
            }
            assertEquals(old, controller.input.text)
            controller.edit(old) // Field synchronization, not a new paste or a correction.
            assertNotNull(controller.input.error)
            assertNull(controller.submit())
            if (it % 2 == 0) {
                controller.paste(old)
                assertEquals(URI("https://$old"), controller.submit())
            } else {
                controller.edit("$old/new")
                assertEquals(URI("https://$old/new"), controller.submit())
            }
            assertNull(controller.submit())
        }
    }

    @Test fun oversizedEditorReplacementNeverOpensThePreviousAddressOnGo() {
        showCatalog()
        val field = rule.onNodeWithTag("public-web-address")
        field.performTextReplacement("portal.example/original")
        field.performTextReplacement("other.example/".padEnd(8193, 'x'))
        field.performImeAction()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
        field.performTextReplacement("portal.example/corrected")
        field.performImeAction()
        rule.runOnIdle { assertEquals(listOf(URI("https://portal.example/corrected")), opened) }
    }

    @Test fun clipboardContentUrisAndOversizeTextAreNotCoercedOrPartiallyOpened() {
        showCatalog()
        clipboard().setPrimaryClip(ClipData.newRawUri("synthetic", Uri.parse("content://unreachable.synthetic.example/secret")))
        rule.onNodeWithTag("catalog-address-paste").performClick()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        clipboard().setPrimaryClip(ClipData.newPlainText("synthetic", "https://portal.example/" + "a".repeat(9000)))
        rule.onNodeWithTag("catalog-address-paste").performClick()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        rule.onNodeWithTag("catalog-address-clear").performClick()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
    }

    @Test fun liveSearchShowsExampleFriendlyErrorAndClearRestoresSearch() {
        showCatalog()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val example = context.getString(R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST)
        val clear = rule.onNodeWithTag("catalog-address-clear")
        rule.onNodeWithText(context.getString(R.string.catalog_search_or_address), useUnmergedTree = true)
            .assertIsDisplayed()
        rule.onNodeWithText(example, useUnmergedTree = true).assertIsDisplayed()
        clear.assertDoesNotExist()

        rule.onNodeWithTag("public-web-address").performTextReplacement("http://portal.example")
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        rule.onNodeWithText(context.getString(R.string.wave12_catalog_address_invalid), useUnmergedTree = true)
            .assertIsDisplayed()
        clear.assertIsDisplayed().performClick()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText(example, useUnmergedTree = true).assertIsDisplayed()
        clear.assertDoesNotExist()
        rule.onNodeWithTag("catalog-address-paste").assertIsDisplayed()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()

        rule.onNodeWithTag("public-web-address").performTextReplacement("valencia")
        rule.runOnIdle { assertEquals("valencia", ui.value.searchText) }
        clear.performClick()
        rule.runOnIdle {
            assertEquals("", ui.value.searchText)
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun liveEmptyDraftWithPasteErrorCanBeClearedOrRetried() {
        showCatalog()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val example = context.getString(R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST)
        val paste = rule.onNodeWithTag("catalog-address-paste")
        val clear = rule.onNodeWithTag("catalog-address-clear")
        clipboard().setPrimaryClip(ClipData.newPlainText("synthetic", "https://portal.example/" + "a".repeat(9000)))
        paste.performClick()
        rule.onNodeWithText(context.getString(R.string.wave12_catalog_address_too_long), useUnmergedTree = true)
            .assertIsDisplayed()
        paste.assertIsDisplayed()
        clear.assertIsDisplayed().performClick()
        rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText(example, useUnmergedTree = true).assertIsDisplayed()
        clear.assertDoesNotExist()
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        paste.assertIsDisplayed()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
    }

    @Test fun leavingCatalogDropsTheTransientAddressRatherThanSavingAUrl() {
        showCatalog()
        rule.onNodeWithTag("public-web-address").performTextReplacement("portal.example/private?token=one")
        rule.runOnIdle { visible.value = false }
        rule.runOnIdle { visible.value = true }
        rule.onNodeWithTag("public-web-open-confirm").assertDoesNotExist()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
    }

    @Test fun largeTextAndNarrowCardUseAFullWidthOpenButtonWithoutHorizontalClipping() {
        rule.setContent {
            JuntaFirmaTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.6f)) {
                    var state by remember { mutableStateOf(CatalogAddressInput.empty().edit("portal.example")) }
                    Box(Modifier.width(280.dp).verticalScroll(rememberScrollState()).testTag("narrow-card")) {
                        CatalogAddressCard(state, { state = state.edit(it) }, {}, { state = state.clear() }, {
                            val result = state.submit(); state = result.state; result.destination?.let(opened::add)
                        })
                    }
                }
            }
        }
        rule.onNodeWithTag("catalog-address-paste").assertDoesNotExist()
        rule.onNodeWithTag("public-web-open-confirm").performScrollTo().assertIsDisplayed()
        val card = rule.onNodeWithTag("narrow-card").fetchSemanticsNode().boundsInRoot
        for (tag in listOf("public-web-address", "catalog-address-clear", "public-web-open-confirm")) {
            val rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue(tag, rect.left >= card.left && rect.right <= card.right + 1f)
        }
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        rule.runOnIdle { assertEquals(URI("https://portal.example"), opened.single()) }
    }

    private fun clipboard() = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java)
    private fun showCatalog() {
        rule.setContent {
            JuntaFirmaTheme {
                if (visible.value) PortalCatalogScreen(
                    state = ui.value, onSearchTextChange = { ui.value = ui.value.copy(searchText = it) },
                    onSelectRegion = {}, onUseLocation = {}, onOpenLocationSettings = {}, onOpenAppSettings = {},
                    onDismissLocationMessage = {}, onToggleFavorite = {}, onOpenPortal = { portalOpens++ },
                    onBackToCertificate = {}, onUserMessageShown = {},
                    onOpenPublicWeb = { opened += it },
                )
            }
        }
    }
}
