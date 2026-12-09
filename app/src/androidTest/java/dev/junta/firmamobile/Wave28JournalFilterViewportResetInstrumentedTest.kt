package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.history.JournalDayFilter
import dev.junta.firmamobile.ui.history.JournalExportStatus
import dev.junta.firmamobile.ui.history.JournalFilters
import dev.junta.firmamobile.ui.history.JournalViewport
import dev.junta.firmamobile.ui.history.VerificationJournalFilter
import dev.junta.firmamobile.ui.history.VerificationJournalState
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave28JournalFilterViewportResetInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 10, 25)

    @Test
    fun explicitChangesResetButPassiveEventsPreserveAtBothSystemFontScales() {
        val original = shell("settings get system font_scale")
        val originalScale = instrumentation.targetContext.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
                awaitScale(scale)
                exercise(scale)
            }
        } finally {
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale"))
            awaitScale(originalScale)
        }
    }

    private fun exercise(scale: Float) {
        val journal = InMemoryOperationJournal().apply {
            repeat(32) {
                val kind = if (it % 2 == 0) OperationKind.SIGN else OperationKind.VERIFY
                append(kind, LocalOutcome.COMPLETED, today.atStartOfDay(zone).toInstant())
            }
        }
        val state = mutableStateOf(VerificationJournalState(journal.snapshot()))
        val viewport = JournalViewport(LazyListState())
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                activity.setContent {
                    MaterialTheme {
                        Box(Modifier.size(320.dp, 480.dp)) {
                            viewport.render(state.value, zone, today, onExport = {}, onClear = { false })
                        }
                    }
                }
            }
            val checks = ViewportChecks(viewport)
            checks.regression()
            checks.scrollDeep(6)
            val before = checks.position()
            rule.runOnIdle { state.value = state.value.copy(exportStatus = JournalExportStatus.EXPORTED) }
            assertEquals(before, checks.position())
            checks.seededSequence()
            checks.assertSavedFiltersAndPosition()
        }
    }

    private inner class ViewportChecks(private val viewport: JournalViewport) {
        private val kinds = listOf(null, OperationKind.SIGN, OperationKind.VERIFY)

        fun regression() {
            // The selector is inside the scrollable overview, not a sticky toolbar.
            // Dispatch its actual production callback from deep in the list without scrolling back first.
            scrollDeep(10)
            rule.runOnIdle { viewport.changeFilters(JournalFilters(kind = OperationKind.SIGN)) }
            assertTop()
            node("list").performScrollToKey(31L)
            node("row-31").assertIsDisplayed()
            assertExpansionPreserves()

            // Exercise the real dropdown as well, from a nonzero offset within the overview.
            rule.runOnIdle { viewport.scrollState.requestScrollToItem(0, 8) }
            val offset = position()
            assertTrue(offset.second > 0)
            selectKind("SIGN")
            assertEquals(offset, position())
            selectKind("VERIFY")
            assertTop()
            node("list").performScrollToKey(32L)
            node("row-32").assertIsDisplayed()

            scrollDeep(6)
            rule.runOnIdle { viewport.changeFilters(JournalFilters()) }
            assertTop()
            scrollDeep(6)
            rule.runOnIdle { viewport.changeFilters(JournalFilters(day = JournalDayFilter.Today)) }
            assertTop()
            scrollDeep(6)
            rule.runOnIdle {
                viewport.changeFilters(
                    JournalFilters(day = JournalDayFilter.Today, outcome = VerificationJournalFilter.FAILED),
                )
            }
            assertTop()
            node("reset-filters").performScrollTo().performClick()
            assertTop()
        }

        fun seededSequence() {
            val random = Random(2803)
            repeat(48) {
                when (random.nextInt(4)) {
                    0 -> scrollDeep(random.nextInt(3, 10))
                    1 -> assertExpansionPreserves()
                    2 -> {
                        val before = position()
                        rule.runOnIdle { viewport.changeFilters(viewport.filters.copy()) }
                        assertEquals(before, position())
                    }
                    else -> {
                        val next = kinds.filter { it != viewport.filters.kind }.random(random)
                        scrollDeep(random.nextInt(3, 10))
                        rule.runOnIdle { viewport.changeFilters(JournalFilters(kind = next)) }
                        assertTop()
                    }
                }
            }
        }

        private fun assertExpansionPreserves() {
            node("list").performScrollToKey("management")
            node("details").performScrollTo().assertIsDisplayed()
            val before = position()
            assertTrue(before.first > 0)
            node("details").performClick()
            assertEquals(before, position())
            node("details").performClick()
            assertEquals(before, position())
        }

        fun scrollDeep(index: Int) {
            rule.runOnIdle { viewport.scrollState.requestScrollToItem(index, 7) }
            assertEquals(index to 7, position())
        }

        private fun selectKind(kind: String) {
            node("kind-selector").assertIsDisplayed().performClick()
            node("kind-$kind").performScrollTo().performClick()
        }

        private fun assertTop() {
            assertEquals(0 to 0, position())
            node("overview").assertIsDisplayed()
        }

        fun position(): Pair<Int, Int> {
            rule.waitForIdle()
            return rule.runOnIdle {
                viewport.scrollState.firstVisibleItemIndex to viewport.scrollState.firstVisibleItemScrollOffset
            }
        }

        fun assertSavedFiltersAndPosition() {
            rule.runOnIdle { viewport.changeFilters(JournalFilters(kind = OperationKind.VERIFY)) }
            scrollDeep(6)
            val before = position()
            rule.runOnIdle {
                val restoredScroll = LazyListState(before.first, before.second)
                val saver = JournalViewport.saver(restoredScroll)
                val saved = with(saver) { SaverScope { true }.save(viewport) }
                val restored = requireNotNull(saver.restore(requireNotNull(saved)))
                assertEquals(viewport.filters, restored.filters)
                assertEquals(before.first, restored.scrollState.firstVisibleItemIndex)
                assertEquals(before.second, restored.scrollState.firstVisibleItemScrollOffset)
            }
        }
    }

    private fun awaitScale(scale: Float) {
        rule.waitUntil(timeoutMillis = 20_000L) {
            instrumentation.targetContext.resources.configuration.fontScale == scale
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }

    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")
}
