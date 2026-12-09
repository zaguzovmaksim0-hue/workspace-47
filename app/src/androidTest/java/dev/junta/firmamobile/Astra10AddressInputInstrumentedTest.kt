package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.PublicWebOpenDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Astra10AddressInputInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun systemLargeTextDialogClearsWithoutNavigationAndImeOpensTheExactAddressOnce() {
        withRealLargeText {
            val opened = mutableListOf<URI>()
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    assertEquals(2f, activity.resources.configuration.fontScale, 0f)
                    activity.setContent { JuntaFirmaTheme { PublicWebOpenDialog({ opened += it }, {}) } }
                }
                val field = rule.onNodeWithTag("public-web-address")
                val clear = rule.onNodeWithTag("public-web-address-clear")
                val confirm = rule.onNodeWithTag("public-web-open-confirm")
                val destination = "sede.administracion.gob.es/cita?origen=a%2Fb#paso"
                clear.assertDoesNotExist()
                field.performTextReplacement("http://sede.example.es")
                field.performImeAction()
                confirm.assertIsNotEnabled()
                clear.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
                clear.assertDoesNotExist()
                field.performTextReplacement(destination)
                val layouts = mutableListOf<TextLayoutResult>()
                rule.onNodeWithTag("public-web-destination", true).performScrollTo()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                assertFalse(layouts.single().hasVisualOverflow)
                field.performImeAction()
                confirm.assertIsNotEnabled()
                rule.runOnIdle { assertEquals(listOf(URI("https://$destination")), opened) }
            }
        }
    }

    private fun withRealLargeText(checkDialog: () -> Unit) {
        val original = shell("get system font_scale")
        require(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            shell("put system font_scale 2.0")
            rule.waitUntil(timeoutMillis = 10_000) { context.resources.configuration.fontScale == 2f }
            checkDialog()
        } finally {
            if (original == "null") shell("delete system font_scale") else shell("put system font_scale $original")
            assertEquals(original, shell("get system font_scale"))
            val restored = original.toFloatOrNull() ?: 1f
            rule.waitUntil(timeoutMillis = 10_000) { context.resources.configuration.fontScale == restored }
        }
    }

    private fun shell(arguments: String): String {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        return ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("settings --user current $arguments"))
            .bufferedReader().use { it.readText().trim() }
    }
}
