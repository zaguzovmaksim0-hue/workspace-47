package dev.junta.firmamobile

import android.content.res.Resources
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.network.ConnectivityDiagnosticResult
import dev.junta.firmamobile.network.ConnectivityDiagnosticTarget
import dev.junta.firmamobile.network.ConnectivityPhase
import dev.junta.firmamobile.network.ConnectivityPhaseReport
import dev.junta.firmamobile.ui.BrowserConnectivityDiagnosticsSheet
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave28ConnectivityAnnouncementInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val target = checkNotNull(ConnectivityDiagnosticTarget.parse("https://portal.example.invalid"))
    private val statusTag = "connectivity-summary-status"

    @Test
    fun seededScriptsAnnounceOnlyTerminalSummary() {
        val random = Random(2802)
        val scripts = List(30) { it % 7 }.shuffled(random).map { scriptFor(it, random.nextLong(1, 1_000)) }
        val active = mutableStateOf<ProbeScript?>(null)
        withWave14Content({
            active.value?.let { script ->
                BrowserConnectivityDiagnosticsSheet(
                    if (script.result == ConnectivityDiagnosticResult.InvalidTarget) null else target,
                    probe = script::run,
                    onClose = { active.value = null },
                )
            }
        }) { activity ->
            val strings = activity.resources
            scripts.forEach { script ->
                rule.runOnIdle { active.value = script }
                rule.waitUntil(5_000) { script.started.isCompleted }
                assertChecking(strings)
                val statusId = rule.onNodeWithTag(statusTag).fetchSemanticsNode().id
                assertCollapsed(strings)
                finishScript(script, strings)
                assertTerminal(script, strings)
                assertEquals(statusId, rule.onNodeWithTag(statusTag).fetchSemanticsNode().id)
                assertCollapsed(strings)
                val retry = rule.onNodeWithText(strings.getString(R.string.connectivity_again))
                if (script.result == ConnectivityDiagnosticResult.InvalidTarget) {
                    retry.assertIsNotEnabled()
                    rule.onNodeWithTag(statusTag)
                        .assert(hasText(strings.getString(R.string.wave19_connectivity_invalid_advice)))
                } else {
                    retry.assertIsEnabled()
                }
                rule.onNodeWithText(strings.getString(R.string.connectivity_close)).performClick()
                rule.onNodeWithTag(statusTag).assertDoesNotExist()
                rule.onAllNodes(polite, useUnmergedTree = true).assertCountEquals(0)
            }
        }
    }

    @Test
    fun tlsFailureRetryReachableAndCloseCancelAtRealFontScales() {
        val original = shell("settings get system font_scale").trim()
        val originalScale = original.toFloatOrNull() ?: 1f
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                // On API 36 an inactive application context can retain an old fontScale until an Activity launches.
                exerciseRetry(scale)
            }
        } finally {
            val restore = if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original"
            shell(restore)
            assertEquals(original, shell("settings get system font_scale").trim())
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                awaitActivityFontScale(scenario, originalScale)
            }
        }
    }

    private fun awaitActivityFontScale(scenario: ActivityScenario<ComponentActivity>, scale: Float) {
        rule.waitUntil(FONT_SCALE_TIMEOUT) {
            var ready = false
            scenario.onActivity { ready = abs(it.resources.configuration.fontScale - scale) < FONT_SCALE_EPSILON }
            ready
        }
    }

    private fun exerciseRetry(scale: Float) {
        val failure = scriptFor(3, 41)
        val success = scriptFor(4, 73)
        val pending = scriptFor(4, 91)
        val scripts = ArrayDeque(listOf(failure, success, pending))
        val open = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            awaitActivityFontScale(scenario, scale)
            lateinit var activity: ComponentActivity
            scenario.onActivity {
                activity = it
                assertEquals(scale, it.resources.configuration.fontScale, FONT_SCALE_EPSILON)
                it.setContent {
                    JuntaFirmaTheme {
                        if (open.value) {
                            BrowserConnectivityDiagnosticsSheet(
                                target,
                                probe = { probeTarget, report -> scripts.removeFirst().run(probeTarget, report) },
                                onClose = { open.value = false },
                            )
                        }
                    }
                }
            }
            val strings = activity.resources
            val tls = strings.getString(R.string.wave19_connectivity_phase_tls, "TLS")
            val retry = rule.onNodeWithText(strings.getString(R.string.connectivity_again))
            rule.waitUntil(5_000) { failure.started.isCompleted }
            assertChecking(strings)
            val statusId = rule.onNodeWithTag(statusTag).fetchSemanticsNode().id
            assertCollapsed(strings)
            finishScript(failure, strings)
            assertTerminal(failure, strings)
            assertCollapsed(strings)
            rule.onNodeWithText(strings.getString(R.string.wave19_connectivity_show))
                .performScrollTo().performClick()
            rule.onNodeWithText(tls).performScrollTo().assertIsDisplayed()
            val failedPhase = rule.onNodeWithText(strings.getString(R.string.connectivity_fail, 41L))
            failedPhase.performScrollTo().assertIsDisplayed()

            retry.assertIsDisplayed().assertIsEnabled().performClick()
            rule.waitUntil(5_000) { success.started.isCompleted }
            assertChecking(strings)
            failedPhase.assertDoesNotExist()
            rule.onNodeWithText(strings.getString(failure.expected)).assertDoesNotExist()
            rule.onAllNodesWithText(strings.getString(R.string.connectivity_pending)).assertCountEquals(3)
            finishScript(success, strings)
            assertTerminal(success, strings)
            assertEquals(statusId, rule.onNodeWithTag(statusTag).fetchSemanticsNode().id)
            failedPhase.assertDoesNotExist()
            rule.onAllNodesWithText(strings.getString(R.string.connectivity_pass, 73L)).assertCountEquals(3)

            retry.assertIsDisplayed().assertIsEnabled().performClick()
            rule.waitUntil(5_000) { pending.started.isCompleted }
            assertChecking(strings)
            rule.onNodeWithText(strings.getString(R.string.connectivity_close)).assertIsDisplayed().performClick()
            rule.waitUntil(5_000) { pending.exited.isCompleted }
            assertFalse(pending.finished.isCompleted)
            rule.onNodeWithTag(statusTag).assertDoesNotExist()
            rule.onAllNodes(polite, useUnmergedTree = true).assertCountEquals(0)
            rule.runOnIdle { assertEquals(0, scripts.size) }
        }
    }

    private fun assertCollapsed(strings: Resources) {
        val labels = listOf(
            R.string.wave19_connectivity_phase_dns to "DNS",
            R.string.wave19_connectivity_phase_tcp to "TCP",
            R.string.wave19_connectivity_phase_tls to "TLS",
        )
        labels.forEach { (label, phase) -> rule.onNodeWithText(strings.getString(label, phase)).assertDoesNotExist() }
    }

    private fun assertChecking(strings: Resources) {
        rule.onNodeWithTag(statusTag)
            .assert(hasText(strings.getString(R.string.connectivity_checking)))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        rule.onAllNodes(polite, useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithText(strings.getString(R.string.connectivity_again)).assertIsNotEnabled()
    }

    private fun finishScript(script: ProbeScript, strings: Resources) {
        script.reports.indices.forEach { index ->
            script.steps.trySend(Unit).getOrThrow()
            rule.waitUntil(5_000) { script.delivered.get() == index + 1 }
            assertChecking(strings)
        }
        script.steps.trySend(Unit).getOrThrow()
        rule.waitUntil(5_000) { script.finished.isCompleted }
    }

    private fun assertTerminal(script: ProbeScript, strings: Resources) {
        rule.onNodeWithTag(statusTag).performScrollTo().assertIsDisplayed()
            .assert(polite).assert(hasText(strings.getString(script.expected)))
        rule.onAllNodes(polite, useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithText(strings.getString(R.string.connectivity_checking)).assertDoesNotExist()
    }

    private fun scriptFor(kind: Int, elapsed: Long): ProbeScript {
        val dns = ConnectivityPhaseReport(ConnectivityPhase.DNS, true, elapsed)
        val tcp = ConnectivityPhaseReport(ConnectivityPhase.TCP, true, elapsed)
        val tls = ConnectivityPhaseReport(ConnectivityPhase.TLS, true, elapsed)
        return when (kind) {
            0 -> ProbeScript(
                ConnectivityDiagnosticResult.DnsFailed(elapsed),
                R.string.wave19_connectivity_dns_advice, listOf(dns.copy(passed = false)),
            )
            1 -> ProbeScript(
                ConnectivityDiagnosticResult.TcpTimedOut(elapsed),
                R.string.wave19_connectivity_timeout_advice, listOf(dns, tcp.copy(passed = false)),
            )
            2 -> ProbeScript(
                ConnectivityDiagnosticResult.TcpRefusedOrUnreachable(elapsed),
                R.string.wave19_connectivity_tcp_advice, listOf(dns, tcp.copy(passed = false)),
            )
            3 -> ProbeScript(
                ConnectivityDiagnosticResult.TlsFailed(elapsed),
                R.string.wave19_connectivity_tls_advice, listOf(dns, tcp, tls.copy(passed = false)),
            )
            4 -> ProbeScript(
                ConnectivityDiagnosticResult.Reachable(elapsed, elapsed, elapsed),
                R.string.connectivity_reachable, listOf(dns, tcp, tls),
            )
            5 -> ProbeScript(ConnectivityDiagnosticResult.InvalidTarget, R.string.connectivity_invalid, emptyList())
            else -> ProbeScript(
                ConnectivityDiagnosticResult.Cancelled, R.string.wave19_connectivity_cancelled_advice, listOf(dns),
            )
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private class ProbeScript(
        val result: ConnectivityDiagnosticResult,
        val expected: Int,
        val reports: List<ConnectivityPhaseReport>,
    ) {
        val steps = Channel<Unit>(Channel.UNLIMITED)
        val started = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val exited = CompletableDeferred<Unit>()
        val delivered = AtomicInteger()

        suspend fun run(
            target: ConnectivityDiagnosticTarget?,
            report: (ConnectivityPhaseReport) -> Unit,
        ): ConnectivityDiagnosticResult {
            assertEquals(result == ConnectivityDiagnosticResult.InvalidTarget, target == null)
            started.complete(Unit)
            try {
                reports.forEach {
                    steps.receive()
                    report(it)
                    delivered.incrementAndGet()
                }
                steps.receive()
                finished.complete(Unit)
                return result
            } finally {
                exited.complete(Unit)
                steps.cancel()
            }
        }
    }

    private companion object {
        const val FONT_SCALE_TIMEOUT = 30_000L
        const val FONT_SCALE_EPSILON = 0.01f
    }
}
