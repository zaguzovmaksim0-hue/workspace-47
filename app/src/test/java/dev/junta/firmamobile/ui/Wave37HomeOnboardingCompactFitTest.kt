package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave37HomeOnboardingCompactFitTest {
    @get:Rule val rule = createComposeRule()

    private data class Viewport(val width: Int, val scale: Float)

    @Test
    @Config(qualifiers = "es-rES-w320dp-h640dp-mdpi")
    fun narrowPhoneAtDoubleFontKeepsAllInstructionsAndANavigableHeading() {
        val phone = Viewport(320, 2f)
        showHome { phone }
        assertGuideFits(phone)
    }

    @Test
    fun ordinaryPhoneSpendsItsHeightOnTheInstructionsRatherThanEmptySpace() {
        val phone = Viewport(390, 1f)
        showHome { phone }
        val lines = assertGuideFits(phone)
        val reader = rule.onNodeWithTag("jfm-certificate-card").getUnclippedBoundsInRoot()
        val textHeight = lines.fold(0.dp) { total, line -> total + line.height }
        assertTrue("Spare height: ${reader.height - textHeight}", reader.height - textHeight <= 32.dp)
    }

    @Test
    fun differentAvailableWidthsAndTextScalesKeepTheSameReadingOrderAndFullText() {
        val random = Random(3705)
        val samples = List(10) { Viewport(random.nextInt(320, 391), random.nextInt(100, 201) / 100f) }
        val screen = mutableStateOf(samples.first())
        showHome { screen.value }
        samples.forEach { sample ->
            rule.runOnIdle { screen.value = sample }
            assertGuideFits(sample)
        }
    }

    private fun showHome(viewport: () -> Viewport) {
        rule.setContent {
            val phone = viewport()
            val density = Density(LocalDensity.current.density, phone.scale)
            CompositionLocalProvider(LocalDensity provides density) {
                Box(Modifier.width(phone.width.dp)) { JuntaFirmaTheme { AppRoot() } }
            }
        }
    }

    private fun assertGuideFits(phone: Viewport): List<DpRect> {
        val home = rule.onNodeWithTag("jfm-home-background").getUnclippedBoundsInRoot()
        assertEquals(phone.width.dp, home.width)
        val reader = rule.onNodeWithTag("jfm-certificate-card").getUnclippedBoundsInRoot()
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val app = RuntimeEnvironment.getApplication()
        val labels = listOf(R.string.certificate_copy, R.string.home_onboarding_export, R.string.home_onboarding_browse)
        val bounds = labels.map { id ->
            val label = app.getString(id)
            val node = rule.onNodeWithText(label, useUnmergedTree = true)
            if (id == R.string.certificate_copy) node.assert(heading)
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(phone.scale, layout.layoutInput.density.fontScale, 0f)
            assertFalse("Overflow at $phone: $label", layout.hasVisualOverflow)
            assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
            if (phone == Viewport(320, 2f) && id == R.string.home_onboarding_browse) assertTrue(layout.lineCount > 1)
            node.getUnclippedBoundsInRoot()
        }
        assertTrue(bounds.all { it.width > 0.dp && it.left >= reader.left && it.right <= reader.right })
        assertTrue(bounds.zipWithNext().all { (first, second) -> first.bottom <= second.top })
        return bounds
    }
}
