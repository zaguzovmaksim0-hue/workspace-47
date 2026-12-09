package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.network.ConnectivityPhase
import dev.junta.firmamobile.network.ConnectivityPhaseReport
import dev.junta.firmamobile.ui.BrowserConnectivityDiagnosticsSheet
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave19ConnectivityPresentationInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun scriptedFailureRetryAndCloseNeverUseNetwork() {
        val open = mutableStateOf(true)
        val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://portal.example.invalid"))
        var calls = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var strings: android.content.res.Resources
            scenario.onActivity { activity ->
                strings = activity.resources
                activity.setContent {
                    JuntaFirmaTheme {
                        if (open.value) {
                            BrowserConnectivityDiagnosticsSheet(target, probe = { _, report ->
                                calls++
                                report(ConnectivityPhaseReport(ConnectivityPhase.DNS, true, 1))
                                if (calls == 1) {
                                    report(ConnectivityPhaseReport(ConnectivityPhase.TCP, false, 2))
                                    ConnectivityDiagnosticResult.TcpRefusedOrUnreachable(2)
                                } else {
                                    report(ConnectivityPhaseReport(ConnectivityPhase.TCP, true, 2))
                                    report(ConnectivityPhaseReport(ConnectivityPhase.TLS, true, 3))
                                    ConnectivityDiagnosticResult.Reachable(1, 2, 3)
                                }
                            }, onClose = { open.value = false })
                        }
                    }
                }
            }
            val advice = strings.getString(R.string.wave19_connectivity_tcp_advice)
            val tls = strings.getString(R.string.wave19_connectivity_phase_tls, "TLS")
            rule.onNodeWithText(advice).assertIsDisplayed()
            rule.onNodeWithText(tls).assertDoesNotExist()
            rule.onNodeWithText(strings.getString(R.string.wave19_connectivity_show)).performScrollTo().performClick()
            rule.onNodeWithText(tls).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(strings.getString(R.string.wave19_connectivity_not_checked))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(strings.getString(R.string.connectivity_pending)).assertDoesNotExist()
            rule.onNodeWithText(strings.getString(R.string.connectivity_again)).assertIsEnabled().performClick()
            val reachable = strings.getString(R.string.connectivity_reachable)
            rule.onNodeWithText(reachable).performScrollTo().assertIsDisplayed()
            assertEquals(0, rule.onAllNodesWithText(strings.getString(R.string.wave19_connectivity_not_checked))
                .fetchSemanticsNodes().size)
            rule.onNodeWithText(strings.getString(R.string.connectivity_pass, 3)).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(strings.getString(R.string.connectivity_close)).performClick()
            rule.onNodeWithText(reachable).assertDoesNotExist()
            rule.runOnIdle { assertEquals(2, calls) }
        }
    }
}
