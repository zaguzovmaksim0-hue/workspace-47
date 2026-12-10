package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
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
import dev.junta.firmamobile.ui.history.verificationJournalHome
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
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
                exerciseHomeRestoration(scale)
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
    }

    /**
     * The real home owns the saveable state. No viewport or saved position is supplied by this test.
     * Keep only the in-memory journal fixture across recreation, just as a configuration change
     * can retain process-local data. Recreate while the dialog is absent to test the home registry.
     */
    private fun exerciseHomeRestoration(scale: Float) {
        val journal = restorationJournal()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            installHome(scenario, journal, scale)
            openJournal()
            selectRestorationFilters()
            assertRestorationFilters()
            node("list").performScrollToIndex(6)
            node("row-41").assertIsDisplayed()
            val aligned = homeRowOffset()
            assertEquals(0f, aligned, 1f)
            node("list").performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
                assertTrue(scrollBy(0f, 37f))
            }
            val before = homeRowOffset()
            assertEquals("Expected a 37 px intra-row scroll", aligned - 37f, before, 1f)
            node("row-41").assertIsDisplayed()

            closeJournal()
            openJournal()
            assertRestoredHome(before)

            closeJournal()
            scenario.recreate()
            installHome(scenario, journal, scale)
            openJournal()
            assertRestoredHome(before)
        }
    }

    private fun restorationJournal(): InMemoryOperationJournal {
        val date = today.atTime(12, 0).atZone(ZoneId.systemDefault())
        return InMemoryOperationJournal(capacity = 64).apply {
            repeat(16) {
                append(OperationKind.VERIFY, LocalOutcome.COMPLETED, date.toInstant())
                append(OperationKind.SIGN, LocalOutcome.COMPLETED, date.toInstant())
                append(OperationKind.VERIFY, LocalOutcome.FAILED, date.toInstant())
                append(OperationKind.VERIFY, LocalOutcome.COMPLETED, date.minusDays(1).toInstant())
            }
        }
    }

    private fun installHome(
        scenario: ActivityScenario<ComponentActivity>,
        journal: InMemoryOperationJournal,
        scale: Float,
    ) {
        scenario.onActivity { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0f)
            activity.setContent {
                JuntaFirmaTheme {
                    Column { verificationJournalHome(journal) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun openJournal() {
        rule.onNodeWithTag("open-verification-journal").assertIsDisplayed().performClick()
        node("dialog").assertIsDisplayed()
    }

    private fun closeJournal() {
        node("close").performClick()
        node("dialog").assertDoesNotExist()
    }

    private fun selectRestorationFilters() {
        node("day-selector").performScrollTo().performClick()
        node("day-$today").performScrollTo().performClick()
        node("kind-selector").performScrollTo().performClick()
        node("kind-VERIFY").performScrollTo().performClick()
        node("filter-COMPLETED").performScrollTo().performClick()
        node("overview").assertIsDisplayed()
        val axis = node("list").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(0f, rule.runOnIdle { axis.value() }, 0f)
    }

    private fun assertRestoredHome(before: Float) {
        node("row-41").assertIsDisplayed()
        assertEquals(before, homeRowOffset(), 1f)
        assertRestorationFilters()
        assertEquals(before, homeRowOffset(), 1f)
    }

    private fun assertRestorationFilters() {
        val indexForKey = node("list").fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
        rule.runOnIdle {
            assertEquals(1, indexForKey(61L))
            assertEquals(6, indexForKey(41L))
            assertEquals(16, indexForKey(1L))
            assertEquals(17, indexForKey("management"))
            assertEquals("Kind filter", -1, indexForKey(62L))
            assertEquals("Outcome filter", -1, indexForKey(63L))
            assertEquals("Date filter", -1, indexForKey(64L))
        }
    }

    private fun homeRowOffset(): Float {
        rule.waitForIdle()
        val list = node("list").fetchSemanticsNode()
        val row = node("row-41").fetchSemanticsNode()
        // ScrollAxisRange is an estimated accessibility coordinate, not an encoded index/offset.
        // Unclipped geometry of the known stable key measures its actual offset inside the viewport.
        return rule.runOnIdle { row.positionInRoot.y - list.positionInRoot.y }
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
