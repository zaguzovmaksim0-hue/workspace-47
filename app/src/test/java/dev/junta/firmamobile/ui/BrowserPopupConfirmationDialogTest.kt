package dev.junta.firmamobile.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserPopupConfirmationDialogTest {
    @get:Rule val rule = createComposeRule()
    private val events = mutableListOf<String>()

    @Test fun aPendingWindowDoesNothingUntilTheUserConfirms() {
        show()
        rule.onNodeWithTag("browser-popup-confirmation").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.browser_popup_confirmation_message)).assertIsDisplayed()
        assertEquals(emptyList<String>(), events)
        rule.onNodeWithText(text(R.string.browser_popup_confirmation_open)).performClick()
        assertEquals(listOf("confirm"), events)
    }

    @Test fun cancellationNeverApprovesThePendingWindow() {
        show()
        rule.onNodeWithTag("browser-popup-cancel").assertIsDisplayed().performClick()
        assertEquals(listOf("cancel"), events)
    }

    @Test fun eachLocaleExplainsTheReasonUnknownDestinationAndSeparatePermissionsWithoutJargon() {
        val expectations = mapOf(
            "es" to listOf(
                "no has pulsado para abrirla", "Aún no sabemos qué página se abrirá.",
                "se abrirá por separado", "no se aplican a la nueva", "no da permiso para usar tu certificado",
            ),
            "en" to listOf(
                "you did not tap to open it", "We do not yet know which page will open.",
                "will open separately", "will not apply to the new one",
                "does not give permission to use your certificate",
            ),
            "ca" to listOf(
                "no heu premut per obrir-la", "Encara no sabem quina pàgina s’obrirà.",
                "s’obrirà per separat", "no s’apliquen a la nova",
                "no dona permís per utilitzar el vostre certificat",
            ),
            "eu" to listOf(
                "ezer sakatu ez baduzu ere", "Oraindik ez dakigu zein orri irekiko den.",
                "bereiz irekiko da", "ez dute balio leiho berrian",
                "ez du zure ziurtagiria erabiltzeko baimenik ematen",
            ),
            "gl" to listOf(
                "non premeches para abrila", "Aínda non sabemos que páxina se abrirá.",
                "abrirase por separado", "non se aplican á nova", "non dá permiso para usar o teu certificado",
            ),
        )
        val jargon = listOf(
            "pulsación directa", "heredar los permisos", "direct tap", "inheriting", "pulsació directa",
            "heretar", "zuzenean sakatu gabe", "baimenak jaso gabe", "herdar", "independente",
        )
        val app = RuntimeEnvironment.getApplication()
        for ((locale, expected) in expectations) {
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(locale))
            }
            val resources = app.createConfigurationContext(config).resources
            val message = resources.getString(R.string.browser_popup_confirmation_message)
            val paragraphs = message.split("\n\n")
            assertEquals(locale, 3, paragraphs.size)
            assertTrue(locale, paragraphs[0].contains(expected[0]))
            assertEquals(locale, expected[1], paragraphs[1])
            expected.drop(2).forEach { assertTrue("$locale: missing $it", paragraphs[2].contains(it)) }
            jargon.forEach { assertFalse("$locale: obsolete copy $it", message.contains(it, ignoreCase = true)) }
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactActionsAtDoubleFontHaveBoundedWrappedLabelsAndAccessibleTargets() {
        RuntimeEnvironment.setFontScale(2f)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    BrowserPopupConfirmationDialog(
                        onConfirm = { events += "confirm" },
                        onCancel = { events += "cancel" }
                    )
                }
            }
        }
        for (id in listOf(R.string.browser_popup_confirmation_open, R.string.browser_popup_confirmation_cancel)) {
            val label = text(id)
            rule.onNodeWithText(label).assertIsDisplayed().assertHasClickAction()
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertTrue("Missing layout: $label", layouts.isNotEmpty())
            layouts.forEach { layout ->
                assertTrue(label, layout.layoutInput.softWrap)
                assertTrue(label, layout.layoutInput.constraints.hasBoundedWidth)
                assertEquals(label, 2f, layout.layoutInput.density.fontScale, 0.001f)
                assertFalse(label, layout.hasVisualOverflow)
                assertEquals(label, label.length, layout.getLineEnd(layout.lineCount - 1))
            }
        }
        rule.runOnIdle { assertEquals(emptyList<String>(), events) }
        rule.onNodeWithTag("browser-popup-cancel").performClick()
        rule.runOnIdle { assertEquals(listOf("cancel"), events) }
    }

    private fun show() {
        rule.setContent {
            JuntaFirmaTheme {
                BrowserPopupConfirmationDialog(onConfirm = { events += "confirm" }, onCancel = { events += "cancel" })
            }
        }
    }
    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)
}
