package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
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
@Config(sdk = [35], qualifiers = "w360dp-h800dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave14ListAndPanelDensityTest {
    @get:Rule val rule = createComposeRule()

    @Test fun ordinaryRowsAndPanelsUseCompactMinimumsWithoutShrinkingTheirTargets() {
        rule.setContent {
            JuntaFirmaTheme {
                Column(Modifier.width(320.dp)) {
                    JuntaListPanel {
                        JuntaToolRow(R.drawable.ic_ui_document, "Abrir", {}, Modifier.testTag("single"))
                        JuntaListDivider()
                        JuntaToolRow(R.drawable.ic_ui_document, "Enviar", {}, Modifier.testTag("double"), "Copia")
                    }
                    JuntaElevatedPanel(testTag = "panel") {
                        Box(Modifier.fillMaxWidth().height(8.dp).testTag("inside"))
                    }
                }
            }
        }
        val single = rule.onNodeWithTag("single").assertHasClickAction().assertHeightIsEqualTo(56.dp)
        rule.onNodeWithTag("double").assertHasClickAction().assertHeightIsEqualTo(64.dp)
        val title = rule.onNodeWithText("Abrir", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(68.dp, title.left - single.getUnclippedBoundsInRoot().left)
        val panel = rule.onNodeWithTag("panel").getUnclippedBoundsInRoot()
        val inside = rule.onNodeWithTag("inside").getUnclippedBoundsInRoot()
        assertEquals(16.dp, inside.left - panel.left)
        assertEquals(16.dp, panel.right - inside.right)
        assertEquals(16.dp, inside.top - panel.top)
        assertEquals(16.dp, panel.bottom - inside.bottom)
    }

    @Test fun longActionLabelsAndSectionHeadingsAreNotEllipsizedAtPhoneWidths() {
        val widths = listOf(320, 360)
        val samples = widths.flatMap { width -> listOf(1.3f, 1.6f, 2f).map { scale -> width to scale } }
            .shuffled(Random(1401))
        val screen = mutableStateOf(samples.first())
        val primary = "Continuar con el certificado seleccionado para presentar la solicitud en el registro"
        val secondary = "Compartir una copia del justificante de presentación del procedimiento"
        val main = "Administrazio publikoaren egoitza elektronikora ziurtagiriarekin sartu"
        val section = "Certificats disponibles per presentar sol·licituds a les administracions públiques"
        rule.setContent {
            val (width, scale) = screen.value
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                JuntaFirmaTheme {
                    Column(Modifier.width(width.dp).verticalScroll(rememberScrollState())) {
                        JuntaPrimaryButton(primary, {}, Modifier.testTag("primary"), iconRes = R.drawable.ic_ui_document)
                        JuntaOutlinedAction(secondary, {}, Modifier.testTag("secondary"), iconRes = R.drawable.ic_ui_lock)
                        JuntaMainKey(main, {}, R.drawable.ic_ui_document, Modifier.testTag("main"))
                        FirmaSectionRule(section, count = "123")
                    }
                }
            }
        }
        for (sample in samples) {
            rule.runOnIdle { screen.value = sample }
            listOf("primary", "secondary", "main").forEach { tag ->
                rule.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assertHasClickAction()
            }
            for (label in listOf(primary, secondary, main, section)) {
                val layout = measuredText(label)
                assertFalse("Clipped at ${sample}: ${label}", layout.hasVisualOverflow)
                assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
                if (sample == (320 to 2f) && label == primary) assertTrue(layout.lineCount > 2)
            }
        }
    }

    @Test fun longTwoLineRowGrowsInsteadOfClippingItsExplanation() {
        val subtitle = "Comprueba los datos de tu solicitud antes de continuar con el trámite electrónico"
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme {
                    Box(Modifier.width(320.dp)) {
                        JuntaToolRow(R.drawable.ic_ui_document, "Justificante", {}, Modifier.testTag("row"), subtitle)
                    }
                }
            }
        }
        val layout = measuredText(subtitle)
        assertFalse(layout.hasVisualOverflow)
        assertTrue(layout.lineCount > 1)
        val bounds = rule.onNodeWithTag("row").getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top > 64.dp)
    }

    private fun measuredText(label: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(action(results)) }
        return results.single()
    }
}
