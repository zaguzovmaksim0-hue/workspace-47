package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.network.ConnectivityPhase
import dev.junta.firmamobile.network.ConnectivityPhaseReport
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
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

class Wave19ConnectivityPresentationTest {
    private val outcomes = mapOf(
        ConnectivityDiagnosticResult.InvalidTarget to R.string.connectivity_invalid,
        ConnectivityDiagnosticResult.DnsFailed(1) to R.string.wave19_connectivity_dns_advice,
        ConnectivityDiagnosticResult.TcpTimedOut(2) to R.string.wave19_connectivity_timeout_advice,
        ConnectivityDiagnosticResult.TcpRefusedOrUnreachable(2) to R.string.wave19_connectivity_tcp_advice,
        ConnectivityDiagnosticResult.TlsFailed(3) to R.string.wave19_connectivity_tls_advice,
        ConnectivityDiagnosticResult.Reachable(1, 2, 3) to R.string.connectivity_reachable,
        ConnectivityDiagnosticResult.Cancelled to R.string.wave19_connectivity_cancelled_advice,
    )

    @Test fun everyResultHasAdviceAndEveryPhaseHasCorrectStatusForAllReportStates() {
        outcomes.forEach { (result, id) -> assertEquals(id, connectivityResultText(result)) }
        for (result in outcomes.keys.toList() + listOf(null)) {
            for (phase in ConnectivityPhase.entries) {
                assertEquals(
                    if (result == null) R.string.connectivity_pending else R.string.wave19_connectivity_not_checked,
                    connectivityPhaseStatus(null, result),
                )
                assertEquals(R.string.connectivity_pass,
                    connectivityPhaseStatus(ConnectivityPhaseReport(phase, true, 1), result))
                assertEquals(R.string.connectivity_fail,
                    connectivityPhaseStatus(ConnectivityPhaseReport(phase, false, 1), result))
            }
        }
        assertEquals(
            listOf(R.string.wave19_connectivity_phase_dns, R.string.wave19_connectivity_phase_tcp,
                R.string.wave19_connectivity_phase_tls),
            ConnectivityPhase.entries.map(::connectivityPhaseLabel),
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "en-rUS-w320dp-h568dp-mdpi")
class Wave19ConnectivityPresentationComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun summaryDetailsAndRetryAtDoubleFontScale() {
        RuntimeEnvironment.setFontScale(2f)
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://portal.example.invalid"))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    BrowserConnectivityDiagnosticsSheet(target, probe = { _, report ->
                        calls++
                        if (calls == 1) {
                            report(ConnectivityPhaseReport(ConnectivityPhase.DNS, false, 7))
                            ConnectivityDiagnosticResult.DnsFailed(7)
                        } else {
                            gate.await()
                            ConnectivityPhase.entries.forEach { report(ConnectivityPhaseReport(it, true, 8)) }
                            ConnectivityDiagnosticResult.Reachable(8, 8, 8)
                        }
                    }, onClose = {})
                }
            }
        }
        val dns = text(R.string.wave19_connectivity_phase_dns, "DNS")
        rule.onNodeWithText(text(R.string.wave19_connectivity_dns_advice)).performScrollTo().assertIsDisplayed()
        assertTextFits(text(R.string.wave19_connectivity_dns_advice))
        assertTextFits(text(R.string.wave19_connectivity_show))
        rule.onNodeWithText(dns).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.wave19_connectivity_show)).performScrollTo().performClick()
        rule.onNodeWithText(dns).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(text(R.string.connectivity_fail, 7)).performScrollTo().assertIsDisplayed()
        assertEquals(2, rule.onAllNodesWithText(text(R.string.wave19_connectivity_not_checked)).fetchSemanticsNodes().size)
        assertTextFits(dns)
        assertTextFits(text(R.string.connectivity_fail, 7))
        assertTextFits(text(R.string.wave19_connectivity_not_checked), count = 2)
        assertTextFits(text(R.string.wave19_connectivity_hide))
        rule.onNodeWithText(text(R.string.connectivity_pending)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.wave19_connectivity_hide)).performScrollTo().performClick()
        rule.onNodeWithText(dns).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.connectivity_again)).assertIsEnabled().performClick()
        rule.onNodeWithText(text(R.string.connectivity_again)).assertIsNotEnabled()
        rule.onNodeWithText(text(R.string.wave19_connectivity_show)).performScrollTo().performClick()
        assertEquals(3, rule.onAllNodesWithText(text(R.string.connectivity_pending)).fetchSemanticsNodes().size)
        assertTextFits(text(R.string.connectivity_pending), count = 3)
        gate.complete(Unit)
        val reachable = text(R.string.connectivity_reachable)
        assertTrue(reachable.contains("does not confirm"))
        rule.onNodeWithText(reachable).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(text(R.string.connectivity_pending)).assertDoesNotExist()
        assertEquals(3, rule.onAllNodesWithText(text(R.string.connectivity_pass, 8)).fetchSemanticsNodes().size)
        assertTextFits(reachable)
        assertTextFits(text(R.string.connectivity_pass, 8), count = 3)
        rule.onNodeWithText(text(R.string.connectivity_scope)).performScrollTo().assertIsDisplayed()
        assertTextFits(text(R.string.connectivity_scope))
        assertTextFits(text(R.string.connectivity_diagnose), scroll = false)
        assertTextFits(text(R.string.connectivity_again), scroll = false)
        assertTextFits(text(R.string.connectivity_close), scroll = false)
        rule.onNodeWithText(text(R.string.connectivity_close)).assertIsDisplayed()
        rule.runOnIdle { assertEquals(2, calls) }
    }

    private fun assertTextFits(label: String, count: Int = 1, scroll: Boolean = true) {
        val nodes = rule.onAllNodesWithText(label, useUnmergedTree = true)
        assertEquals(label, count, nodes.fetchSemanticsNodes().size)
        repeat(count) { index ->
            val node = nodes[index]
            if (scroll) node.performScrollTo()
            node.assertIsDisplayed()
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            assertTrue("No text layout: $label", results.isNotEmpty())
            results.forEach { layout ->
                assertTrue(
                    "Clipped: $label; visual=${layout.hasVisualOverflow}, width=${layout.didOverflowWidth}, " +
                        "height=${layout.didOverflowHeight}, size=${layout.size}, lines=${layout.lineCount}",
                    !layout.hasVisualOverflow,
                )
                assertTrue("No lines: $label", layout.lineCount > 0)
                assertEquals(label, label.length, layout.getLineEnd(layout.lineCount - 1))
            }
        }
    }

    private fun text(id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)
}
