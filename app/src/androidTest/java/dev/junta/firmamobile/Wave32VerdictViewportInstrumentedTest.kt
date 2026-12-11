package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.offlineverification.OfflineDocumentSource
import dev.junta.firmamobile.ui.offlineverification.OfflineInputKind
import dev.junta.firmamobile.ui.offlineverification.OfflineOpenedDocument
import dev.junta.firmamobile.ui.offlineverification.OfflineSelection
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationContent
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationOutcome
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real controller and scrollable content; deterministic worker timing, no external picker or crypto. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave32VerdictViewportInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun latestIdenticalVerdictReturnsToViewportAt320dpAndBothFontScales() {
        val rawScale = shell("settings get system font_scale").trim()
        check(rawScale == "null" || rawScale.toFloatOrNull()?.isFinite() == true)
        val initialScale = rawScale.toFloatOrNull() ?: 1f
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                // On API 36 an inactive application context can retain an old fontScale until an Activity launches.
                exercise(scale)
            }
        } finally {
            shell(
                if (rawScale == "null") "settings delete system font_scale"
                else "settings put system font_scale $rawScale",
            )
            assertEquals(rawScale, shell("settings get system font_scale").trim())
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                awaitActivityFontScale(scenario, initialScale)
            }
        }
    }

    private fun awaitActivityFontScale(scenario: ActivityScenario<ComponentActivity>, scale: Float) {
        rule.waitUntil(TIMEOUT) {
            var ready = false
            scenario.onActivity { ready = abs(it.resources.configuration.fontScale - scale) < 0.01f }
            ready
        }
    }

    private fun exercise(scale: Float) {
        val worker = GatedDispatcher()
        lateinit var owner: OfflineVerificationController
        var pending: OfflineSelection? = null
        var checks = 0
        var expectedWidthPx = 0
        lateinit var headline: String
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            awaitActivityFontScale(scenario, scale)
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0.01f)
                expectedWidthPx = (320 * activity.resources.displayMetrics.density).roundToInt()
                headline = activity.getString(R.string.offline_verification_verified)
                owner = OfflineVerificationController(activity.lifecycleScope, worker) { _, _ ->
                    checks++
                    OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
                }
                owner.completeSelection(checkNotNull(owner.beginSelection(OfflineInputKind.CMS)), FixtureDocument)
                activity.setContent {
                    val state by owner.state.collectAsState()
                    MaterialTheme {
                        Box(Modifier.requiredWidth(320.dp).height(240.dp).testTag("verdict-viewport")) {
                            OfflineVerificationContent(
                                state, owner,
                                { pending = owner.beginSelection(OfflineInputKind.CMS) },
                                {},
                            )
                        }
                    }
                }
                owner.verify()
            }
            try {
                rule.waitForIdle()
                assertEquals(expectedWidthPx, rule.onNodeWithTag("verdict-viewport").fetchSemanticsNode().size.width)
                assertVerdict(headline)
                click("details")
                scrollBelowVerdict()

                // The entire busy -> identical terminal transition happens inside one UI action:
                // no Compose frame can observe the intermediate busy state.
                node("verify").performSemanticsAction(SemanticsActions.OnClick) { action ->
                    assertTrue(action())
                    assertEquals(2L, owner.state.value.verdictGeneration)
                    assertEquals(OfflineVerificationOutcome.VERIFIED, owner.state.value.outcome)
                }
                assertVerdict(headline)

                scrollBelowVerdict()
                rule.runOnIdle { worker.paused = true }
                click("verify")
                node("progress").assertExists()
                node("result").assertDoesNotExist()
                rule.runOnIdle {
                    assertTrue(owner.state.value.busy)
                    assertEquals(2L, owner.state.value.verdictGeneration)
                    worker.release()
                    assertEquals(3L, owner.state.value.verdictGeneration)
                }
                assertVerdict(headline)

                scrollBelowVerdict()
                val before = scrollOffset()
                // Drive the picker action via semantics without auto-scrolling to its button.
                node("pick-cms").performSemanticsAction(SemanticsActions.OnClick)
                rule.runOnIdle {
                    assertEquals(3L, owner.state.value.verdictGeneration)
                    owner.completeSelection(checkNotNull(pending), null)
                }
                rule.waitForIdle()
                assertEquals(before, scrollOffset(), 0f)
                node("result").assertIsNotDisplayed()
                rule.runOnIdle {
                    assertEquals(3L, owner.state.value.verdictGeneration)
                    assertEquals(3, checks)
                    assertEquals(OfflineVerificationOutcome.VERIFIED, owner.state.value.outcome)
                }
            } finally {
                rule.runOnIdle { owner.close(); worker.release() }
            }
        }
    }

    private fun scrollBelowVerdict() {
        node("verify").performScrollTo().assertIsDisplayed()
        node("result").assertIsNotDisplayed()
        assertTrue(scrollOffset() > 0f)
    }

    private fun assertVerdict(headline: String) {
        // Never use performScrollTo here: only the production effect may return the viewport.
        rule.waitForIdle()
        node("result").assertIsDisplayed().assertTextEquals(headline)
        assertEquals(0f, scrollOffset(), 0f)
    }

    private fun scrollOffset(): Float {
        val axis = rule.onNode(hasScrollAction()).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
        return axis.value()
    }

    private fun node(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")

    private fun click(suffix: String) {
        node(suffix).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private object FixtureDocument : OfflineDocumentSource {
        override fun declaredSize() = 2L
        override fun open() = OfflineOpenedDocument(declaredSize(), byteArrayOf(0x30, 0).inputStream())
    }

    /** Main-thread-only gate: delayed runs suspend until release, immediate runs never dispatch. */
    private class GatedDispatcher : CoroutineDispatcher() {
        var paused = false
        private val queued = ArrayDeque<Runnable>()

        override fun isDispatchNeeded(context: CoroutineContext): Boolean =
            paused || Dispatchers.Main.immediate.isDispatchNeeded(context)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (paused) queued.addLast(block) else Dispatchers.Main.immediate.dispatch(context, block)
        }

        fun release() {
            paused = false
            while (queued.isNotEmpty()) queued.removeFirst().run()
        }
    }

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
