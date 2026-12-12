package dev.junta.firmamobile.ui.expat

import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpatGlossaryDialogTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val visible = mutableStateOf(true)

    @Test
    fun packagedResourceSearchSwitchAndCloseForgetTypedText() = show {
        rule.onNodeWithTag("expat-search").performTextReplacement("tasa 790-012")
        rule.onNodeWithTag("expat-language").performClick()
        rule.onNodeWithText("Русский").performClick()
        showTerm("Бланк полицейского сбора")
        rule.onNodeWithTag("expat-language").performClick()
        rule.onNodeWithText("Українська").performClick()
        showTerm("Бланк збору поліції")
        rule.onNodeWithTag("expat-close").performClick()
        rule.onNodeWithTag("expat-search").assertDoesNotExist()
        rule.runOnIdle { visible.value = true }
        rule.onNodeWithTag("expat-clear").assertDoesNotExist()
        rule.onNodeWithText("tasa 790-012").assertDoesNotExist()
        rule.onNodeWithText("English").assertIsDisplayed()
    }

    @Test
    fun largeFontKeepsCloseReachableAndOversizedPasteIsNeverPartiallyMatched() = show(2f) {
        rule.onNodeWithTag("expat-language").performClick()
        rule.onNodeWithText("Українська").performClick()
        val close = rule.onNodeWithTag("expat-close").assertIsDisplayed()
        assertTrue(close.getUnclippedBoundsInRoot().width >= 48.dp)
        rule.onNodeWithTag("expat-search").performTextReplacement("Subsanar" + " ".repeat(120))
        showTerm("No hay coincidencias")
        rule.onNodeWithTag("expat-clear").performClick()
        rule.onNodeWithTag("expat-search").performTextReplacement("Subsanar")
        showTerm("Виправити помилку")
    }

    @Test
    @Config(sdk = [35], qualifiers = "eu-rES-w640dp-h320dp-land-mdpi")
    fun shortLandscapeLargeTextNoMatchAndRecovery() = show(1.8f) {
        rule.onNodeWithText("Itxi").assertIsDisplayed()
        rule.onNodeWithTag("expat-search").performTextReplacement("zzzz")
        showTerm("Ez dago bat datorren terminorik")
        rule.onNodeWithTag("expat-clear").performClick()
        rule.onNodeWithTag("expat-search").performTextReplacement("subsanar")
        showTerm("Correct a mistake")
        rule.onNodeWithTag("expat-close").assertIsDisplayed().performClick()
        rule.onNodeWithTag("expat-search").assertDoesNotExist()
    }

    private fun showTerm(text: String) {
        rule.onNodeWithTag("expat-results").performScrollToNode(hasText(text, substring = true))
        rule.onNodeWithText(text, substring = true).assertIsDisplayed()
    }

    private fun show(scale: Float = 1f, check: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val component = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(component)
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(component)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    JuntaFirmaTheme {
                        val copy = rememberPortalCopy()
                        val density = Density(LocalDensity.current.density, scale)
                        CompositionLocalProvider(LocalDensity provides density) {
                            if (visible.value && copy != null) {
                                ExpatGlossaryDialog(copy = copy, onDismiss = { visible.value = false })
                            }
                        }
                    }
                }
            }
            rule.waitUntil(10_000) {
                runCatching { rule.onNodeWithTag("expat-search").fetchSemanticsNode() }.isSuccess
            }
            check()
        }
    }
}
