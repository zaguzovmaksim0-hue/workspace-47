package dev.junta.firmamobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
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
class Astra11ConnectivitySheetCompactTest {
    @get:Rule val rule = createComposeRule()

    @Test
    @Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
    fun narrowPortraitKeepsTheHeadingAndActionsWhenDetailsAreScrolled() = exerciseSheet()

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeKeepsTheHeadingAndActionsWhenDetailsAreScrolled() = exerciseSheet()

    private fun exerciseSheet() {
        RuntimeEnvironment.setFontScale(2f)
        val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://sede.agenciatributaria.gob.es"))
        val outcomes = listOf(
            ConnectivityDiagnosticResult.DnsFailed(8),
            ConnectivityDiagnosticResult.TlsFailed(9),
            ConnectivityDiagnosticResult.Reachable(1, 2, 3),
        ).shuffled(Random(3711))
        val gates = outcomes.map { CompletableDeferred<ConnectivityDiagnosticResult>() }
        var runs = 0
        var closes = 0
        rule.setContent {
            JuntaFirmaTheme {
                BrowserConnectivityDiagnosticsSheet(target, probe = { _, _ -> gates[runs++].await() }) { closes++ }
            }
        }
        val status = rule.onNodeWithTag("connectivity-summary-status")
        val retry = rule.onNodeWithText(text(R.string.connectivity_again))
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        outcomes.forEachIndexed { i, outcome ->
            retry.assertIsNotEnabled()
            status.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            gates[i].complete(outcome)
            status.performScrollTo().assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            assertFits(text(connectivityResultText(outcome)))
            if (i == 0) {
                rule.onNodeWithText(text(R.string.wave19_connectivity_show)).performScrollTo().performClick()
            }
            rule.onNodeWithText(text(R.string.wave19_connectivity_phase_tls, "TLS"))
                .performScrollTo().assertIsDisplayed()
            assertFixedControls()
            if (i != outcomes.lastIndex) retry.performClick()
        }
        rule.onNodeWithText(text(R.string.connectivity_close)).performClick()
        rule.runOnIdle {
            assertEquals(outcomes.size, runs)
            assertEquals(1, closes)
        }
    }

    private fun assertFixedControls() {
        val heading = rule.onNodeWithText(text(R.string.connectivity_diagnose)).assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val retry = rule.onNodeWithText(text(R.string.connectivity_again)).assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val close = rule.onNodeWithText(text(R.string.connectivity_close)).assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val top = heading.getUnclippedBoundsInRoot()
        val body = rule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        val first = retry.getUnclippedBoundsInRoot()
        val second = close.getUnclippedBoundsInRoot()
        assertTrue(top.bottom <= body.top && body.top < body.bottom)
        assertTrue(body.bottom <= minOf(first.top, second.top))
        assertTrue(first.bottom <= second.top || first.right <= second.left || second.right <= first.left)
        listOf(R.string.connectivity_diagnose, R.string.connectivity_again, R.string.connectivity_close)
            .forEach { assertFits(text(it)) }
    }

    private fun assertFits(label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse(label, layout.hasVisualOverflow)
        assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private fun text(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)
}
