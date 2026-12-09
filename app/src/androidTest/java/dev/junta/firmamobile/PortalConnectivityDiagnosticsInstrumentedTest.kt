package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.network.ConnectivityPhase
import dev.junta.firmamobile.network.ConnectivityPhaseReport
import dev.junta.firmamobile.network.DnsLookup
import dev.junta.firmamobile.network.PortalConnectivityDiagnostics
import dev.junta.firmamobile.network.SocketConnector
import dev.junta.firmamobile.network.TlsHandshakeProbe
import dev.junta.firmamobile.ui.BrowserConnectivityDiagnosticsSheet
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortalConnectivityDiagnosticsInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    // The sheet has no injection seam at this revision. A null target is its only
    // guaranteed offline UI path. The real injectable engine is exercised below.
    @Test fun invalidTargetShowsLocalizedAdviceAndCanClose() {
        val open = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var advice: String
            lateinit var retry: String
            lateinit var close: String
            scenario.onActivity { activity ->
                advice = activity.getString(R.string.connectivity_invalid)
                retry = activity.getString(R.string.connectivity_again)
                close = activity.getString(R.string.connectivity_close)
                activity.setContent {
                    JuntaFirmaTheme {
                        if (open.value) BrowserConnectivityDiagnosticsSheet(null) { open.value = false }
                    }
                }
            }
            rule.waitUntil(timeoutMillis = 5_000) {
                rule.onAllNodes(androidx.compose.ui.test.hasText(advice)).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText(advice).assertIsDisplayed()
            rule.onNodeWithText(retry).assertIsNotEnabled()
            rule.onNodeWithText(close).performClick()
            rule.waitForIdle()
            rule.onNodeWithText(advice).assertDoesNotExist()
            rule.onNodeWithText(retry).assertDoesNotExist()
        }
    }

    @Test fun scriptedEngineReportsReachableThenTcpAndDnsFailuresWithoutStalePhases() {
        runBlocking {
            withTimeout(10_000) {
                var dnsFails = false
                var tcpFails = false
                var gate = CompletableDeferred<Unit>()
                val entered = CompletableDeferred<Unit>()
                val reports = mutableListOf<ConnectivityPhaseReport>()
                val engine = PortalConnectivityDiagnostics(
                    dns = DnsLookup {
                        entered.complete(Unit)
                        gate.await()
                        if (dnsFails) emptyList() else listOf(publicFixture())
                    },
                    tcp = SocketConnector { _, _, _, _ -> if (tcpFails) throw IOException("scripted TCP") },
                    tls = TlsHandshakeProbe { _, _, _ -> },
                    clockMs = { 0L },
                )
                val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://portal.example.invalid"))
                val pending = async { engine.probe(target, reports::add) }
                entered.await()
                assertFalse(pending.isCompleted)
                assertTrue(reports.isEmpty())
                gate.complete(Unit)
                assertEquals(ConnectivityDiagnosticResult.Reachable(0, 0, 0), pending.await())
                assertEquals(ConnectivityPhase.entries, reports.map { it.phase })
                assertTrue(reports.all { it.passed })

                reports.clear()
                tcpFails = true
                assertEquals(ConnectivityDiagnosticResult.TcpRefusedOrUnreachable(0),
                    engine.probe(target, reports::add))
                assertEquals(listOf(ConnectivityPhase.DNS, ConnectivityPhase.TCP), reports.map { it.phase })
                assertEquals(listOf(true, false), reports.map { it.passed })

                reports.clear()
                gate = CompletableDeferred(Unit)
                dnsFails = true
                val rerun = async { engine.probe(target, reports::add) }
                assertTrue(reports.isEmpty())
                gate.complete(Unit)
                assertEquals(ConnectivityDiagnosticResult.DnsFailed(0), rerun.await())
                assertEquals(listOf(ConnectivityPhase.DNS), reports.map { it.phase })
                assertFalse(reports.single().passed)
            }
        }
    }

    @Test fun cancellationWhilePendingStopsScriptedEngineBeforeTcpOrTls() {
        runBlocking {
            withTimeout(10_000) {
                val entered = CompletableDeferred<Unit>()
                val gate = CompletableDeferred<Unit>()
                val exited = CompletableDeferred<Unit>()
                val reports = mutableListOf<ConnectivityPhaseReport>()
                val engine = PortalConnectivityDiagnostics(
                    dns = DnsLookup {
                        entered.complete(Unit)
                        try {
                            gate.await()
                            listOf(publicFixture())
                        } finally { exited.complete(Unit) }
                    },
                    tcp = SocketConnector { _, _, _, _ -> error("TCP must not run") },
                    tls = TlsHandshakeProbe { _, _, _ -> error("TLS must not run") },
                )
                val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://portal.example.invalid"))
                val pending = async { engine.probe(target, reports::add) }
                entered.await()
                pending.cancelAndJoin()
                assertTrue(exited.isCompleted)
                gate.complete(Unit)
                assertTrue(pending.isCancelled)
                assertTrue(reports.isEmpty())
            }
        }
    }

    // getByAddress does not perform DNS; no fake connector calls Socket.connect.
    private fun publicFixture(): InetAddress = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
}
