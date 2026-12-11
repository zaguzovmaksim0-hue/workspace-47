package dev.junta.firmamobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.catalog.CatalogAddressInput
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** A real catalog screen at narrow and wide widths, using API 36 system font scaling. */
@RunWith(Parameterized::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave31CatalogCompactSearchInstrumentedTest(
    private val language: String,
    private val fontScale: Float,
    private val widthDp: Int,
) {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun searchAndPasteStayDistinctAndReachable() {
        val state = mutableStateOf(PortalCatalogUiState())
        val opened = mutableListOf<URI>()
        lateinit var clipboard: ClipboardManager
        lateinit var hint: String
        lateinit var pasteLabel: String
        lateinit var errorLabel: String
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            withSystemFontScale(scenario) {
                scenario.onActivity { activity ->
                    assertEquals(fontScale, activity.resources.configuration.fontScale, 0.01f)
                    val config = Configuration(activity.resources.configuration).apply {
                        setLocale(Locale.forLanguageTag(language))
                        screenWidthDp = widthDp
                    }
                    val localized = activity.createConfigurationContext(config)
                    hint = localized.getString(R.string.catalog_search_or_address) + "\n" +
                        localized.getString(R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST)
                    pasteLabel = localized.getString(R.string.catalog_address_paste)
                    errorLabel = localized.getString(R.string.catalog_address_clipboard_empty)
                    clipboard = requireNotNull(activity.getSystemService(ClipboardManager::class.java))
                    activity.setContent {
                        CompositionLocalProvider(
                            LocalConfiguration provides config,
                            LocalContext provides localized,
                            LocalResources provides localized.resources,
                        ) {
                            JuntaFirmaTheme {
                                Box(Modifier.width(widthDp.dp)) {
                                    PortalCatalogScreen(
                                        state = state.value,
                                        onSearchTextChange = { state.value = state.value.copy(searchText = it) },
                                        onSelectRegion = {},
                                        onUseLocation = {},
                                        onOpenLocationSettings = {},
                                        onOpenAppSettings = {},
                                        onDismissLocationMessage = {},
                                        onToggleFavorite = {},
                                        onOpenPortal = { error("Search must not open a portal") },
                                        onBackToCertificate = {},
                                        onUserMessageShown = {},
                                        onOpenPublicWeb = { opened += it },
                                    )
                                }
                            }
                        }
                    }
                }
                try {
                    rule.onNodeWithTag("catalog-list").performScrollToIndex(1)
                    val field = rule.onNodeWithTag("public-web-address")
                    val paste = rule.onNodeWithTag("catalog-address-paste", useUnmergedTree = true)
                    val clear = rule.onNodeWithTag("catalog-address-clear", useUnmergedTree = true)
                    val error = rule.onNodeWithTag("catalog-address-error", useUnmergedTree = true)
                    val confirm = rule.onNodeWithTag("public-web-open-confirm")
                    val hintNode = rule.onNodeWithTag("catalog-address-hint")
                    assertReadable(hintNode, hint)
                    field.performScrollTo().assertIsDisplayed().assertWidthIsAtLeast(260.dp)
                    assertEquals(fontScale, field.fetchSemanticsNode().layoutInfo.density.fontScale, 0.01f)
                    val listWidth = rule.onNodeWithTag("catalog-list").getUnclippedBoundsInRoot().width.value
                    assertEquals(widthDp.toFloat(), listWidth, 1f)
                    clear.assertDoesNotExist()
                    error.assertDoesNotExist()
                    confirm.assertDoesNotExist()
                    assertPasteOutside(field, paste, pasteLabel)

                    // Empty clipboard produces an error without consuming the draft or navigating.
                    rule.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("synthetic", "")) }
                    paste.performClick()
                    error.performScrollTo().assertIsDisplayed().assert(
                        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                    )
                    assertReadable(error, errorLabel)
                    assertPasteOutside(field, paste, pasteLabel)
                    clear.performScrollTo().assertIsDisplayed().assertHasClickAction()
                        .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    assertTrue(clear.getUnclippedBoundsInRoot().bottom <= paste.getUnclippedBoundsInRoot().top)
                    clear.performClick()
                    error.assertDoesNotExist()

                    for (query in listOf("AEAT", "Import@ss", "SEPE", "Cl@ve")) {
                        field.performScrollTo().performTextReplacement(query)
                        field.performImeAction()
                        field.assert(
                            SemanticsMatcher.expectValue(
                                SemanticsProperties.EditableText,
                                AnnotatedString(query),
                            ),
                        )
                        assertReadable(field, query)
                        rule.runOnIdle {
                            assertEquals(query, state.value.searchText)
                            assertTrue(opened.isEmpty())
                        }
                        confirm.assertDoesNotExist()
                        paste.assertDoesNotExist()
                        error.assertDoesNotExist()
                        clear.performScrollTo().assertIsDisplayed()
                        val fieldBounds = field.getUnclippedBoundsInRoot()
                        val clearBounds = clear.getUnclippedBoundsInRoot()
                        // The separate action never overlaps the field; 192dp leaves 160dp after padding.
                        field.assertWidthIsAtLeast(192.dp)
                        clear.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                        val density = clear.fetchSemanticsNode().layoutInfo.density
                        with(density) {
                            // Compare actual pixels against the rounded physical minimum, not float dp.
                            assertTrue(clearBounds.height.roundToPx() >= 48.dp.roundToPx())
                            assertTrue(clearBounds.width.roundToPx() >= 48.dp.roundToPx())
                            assertTrue(clearBounds.left.roundToPx() >= fieldBounds.right.roundToPx())
                        }
                        clear.performClick()
                        rule.runOnIdle { assertEquals("", state.value.searchText) }
                    }

                    val address = "https://example.invalid/wave31?q=synthetic"
                    rule.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("synthetic", address)) }
                    paste.performScrollTo().assertIsDisplayed().performClick()
                    field.assert(
                        SemanticsMatcher.expectValue(
                            SemanticsProperties.EditableText,
                            AnnotatedString(address),
                        ),
                    )
                    confirm.performScrollTo().assertIsDisplayed().assertHasClickAction()
                    rule.runOnIdle {
                        assertEquals("", state.value.searchText)
                        assertTrue(opened.isEmpty())
                    }
                    confirm.performClick()
                    rule.runOnIdle { assertEquals(listOf(URI(address)), opened) }
                } finally {
                    rule.runOnIdle { clipboard.clearPrimaryClip() }
                }
            }
        }
    }

    private fun assertPasteOutside(
        field: SemanticsNodeInteraction,
        paste: SemanticsNodeInteraction,
        label: String,
    ) {
        paste.performScrollTo().assertIsDisplayed().assertHasClickAction()
            .assertWidthIsAtLeast(260.dp).assertHeightIsAtLeast(48.dp)
        assertReadable(rule.onNodeWithText(label, useUnmergedTree = true), label)
        assertTrue(field.getUnclippedBoundsInRoot().bottom <= paste.getUnclippedBoundsInRoot().top)
    }

    private fun assertReadable(node: SemanticsNodeInteraction, value: String) {
        node.performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        // Check actual line geometry and text coverage; API 36 can report false hasVisualOverflow.
        assertEquals(value.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertFalse(layout.isLineEllipsized(line))
            assertTrue(layout.getLineLeft(line) >= -1f)
            assertTrue(layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue(layout.getLineBottom(line) <= layout.size.height + 1f)
        }
    }

    private fun withSystemFontScale(scenario: ActivityScenario<ComponentActivity>, block: () -> Unit) {
        val original = shell("settings get system font_scale")
        val originalScale = original.toFloatOrNull()
        require(original == "null" || originalScale?.let { it.isFinite() && it > 0 } == true)
        val expectedOriginal = originalScale ?: 1f
        val applyCommand = "settings put system font_scale $fontScale"
        var primary: Throwable? = null
        try {
            // Keep a real Activity alive while Android delivers the system font_scale change.
            shell(applyCommand)
            assertEquals(fontScale, shell("settings get system font_scale").toFloat(), 0.01f)
            awaitFontScale(scenario, fontScale, applyCommand)
            block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                val restoreCommand = if (original == "null") {
                    "settings delete system font_scale"
                } else {
                    "settings put system font_scale $original"
                }
                shell(restoreCommand)
                val restored = shell("settings get system font_scale")
                if (original == "null") assertEquals("null", restored)
                else assertEquals(requireNotNull(originalScale), restored.toFloat(), 0.01f)
                awaitFontScale(scenario, expectedOriginal, restoreCommand)
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                if (primary !== failure) primary.addSuppressed(failure)
            }
        }
    }

    private fun awaitFontScale(
        scenario: ActivityScenario<ComponentActivity>,
        expected: Float,
        reapplyCommand: String,
    ) {
        val scaleApplied = {
            var actualScale = Float.NaN
            scenario.onActivity { actualScale = it.resources.configuration.fontScale }
            abs(actualScale - expected) < 0.01f
        }
        try {
            rule.waitUntil(timeoutMillis = 5_000, condition = scaleApplied)
        } catch (_: ComposeTimeoutException) {
            shell(reapplyCommand)
            scenario.recreate()
            rule.waitUntil(timeoutMillis = 25_000, condition = scaleApplied)
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText().trim() }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}, fontScale={1}, widthDp={2}")
        fun parameters(): List<Array<Any>> =
            listOf("es", "en", "ca", "eu", "gl").flatMap { language ->
                listOf(1f, 2f).map { scale -> arrayOf<Any>(language, scale, 320) }
            } + listOf(arrayOf<Any>("es", 1.5f, 400))
    }
}
