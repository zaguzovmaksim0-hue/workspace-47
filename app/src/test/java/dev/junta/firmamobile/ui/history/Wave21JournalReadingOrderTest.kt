package dev.junta.firmamobile.ui.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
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
@Config(sdk = [35], qualifiers = "es-rES-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave21JournalReadingOrderTest {
    @get:Rule val rule = createComposeRule()

    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 10, 25)

    @Test
    fun seededFiltersAndConfirmationTransitionsNeverMutateTheDetachedView() {
        val random = Random(2104)
        repeat(160) {
            val journal = InMemoryOperationJournal()
            repeat(random.nextInt(0, 65)) {
                val instant = today.atStartOfDay(zone).toInstant().plusSeconds(random.nextLong(-172800, 172801))
                journal.append(OperationKind.VERIFY, LocalOutcome.entries.random(random), instant)
            }
            val snapshot = journal.snapshot()
            val bytes = OperationJournalJson.toUtf8(snapshot)
            val days = listOf(JournalDayFilter.All, JournalDayFilter.Today, JournalDayFilter.Yesterday) +
                journalAvailableDates(snapshot, zone).map { JournalDayFilter.Date(it) }
            repeat(12) {
                val day = days.random(random)
                val outcome = VerificationJournalFilter.entries.random(random)
                val status = JournalExportStatus.entries.random(random)
                val state = VerificationJournalState(snapshot, status)
                val actual = presentJournalList(snapshot, outcome, zone, day, today)
                val expected = snapshot.entries.filter { day.matches(it, zone, today) && outcome.matches(it) }
                    .sortedByDescending { it.sequence }
                assertEquals(expected, actual.rows.map { it.entry })
                assertEquals(expected.size, actual.view.visibleCount)
                assertEquals(snapshot.entries.size, actual.view.totalCount)
                val confirmation = JournalClearConfirmation(state)
                confirmation.request()
                assertEquals(state.canClear, confirmation.pending)
                when (random.nextInt(3)) {
                    0 -> {
                        confirmation.cancel()
                        confirmation.confirm(state) { error("Cancelled confirmation cleared the journal") }
                    }
                    1 -> confirmation.confirm(state.copy(snapshot = journal.snapshot())) {
                        error("A different detached snapshot was cleared")
                    }
                    else -> {
                        val changed = JournalExportStatus.entries.first { it != status }
                        confirmation.confirm(state.copy(exportStatus = changed)) {
                            error("Stale export state was accepted")
                        }
                    }
                }
                assertFalse(confirmation.pending)
                assertEquals(snapshot.entries, journal.snapshot().entries)
                assertArrayEquals(bytes, OperationJournalJson.toUtf8(snapshot))
            }
            val state = VerificationJournalState(snapshot)
            val confirmed = JournalClearConfirmation(state)
            var calls = 0
            confirmed.request()
            repeat(2) { confirmed.confirm(state) { calls++; journal.clear() } }
            assertEquals(if (state.canClear) 1 else 0, calls)
            assertTrue(journal.snapshot().entries.isEmpty())
            assertArrayEquals(bytes, OperationJournalJson.toUtf8(snapshot))
        }
    }

    @Test
    fun nativeNarrowDoubleFontLatestEntryPrecedesManagementAndShortcutReturnsToEntries() {
        val journal = InMemoryOperationJournal().apply {
            repeat(20) {
                append(OperationKind.VERIFY, LocalOutcome.COMPLETED, today.atStartOfDay(zone).toInstant())
            }
        }
        val snapshot = journal.snapshot()
        var exported = 0
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    Box(Modifier.size(320.dp, 480.dp)) {
                        verificationJournalContent(VerificationJournalState(snapshot), zone, today,
                            onExport = { exported++ }, onClear = { error("Cancelled clear invoked") })
                    }
                }
            }
        }
        val latest = node("row-20")
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        node("management-shortcut").performClick()
        node("management").assertIsDisplayed()
        node("management-shortcut").performClick()
        latest.assertIsDisplayed()
        node("management-shortcut").performClick()
        node("export").performScrollTo().performClick()
        node("clear").performScrollTo().performClick()
        node("clear-cancel").performScrollTo().performClick()
        node("clear-confirmation").assertDoesNotExist()
        assertEquals(1, exported)
        assertEquals(snapshot.entries, journal.snapshot().entries)
        node("list").performScrollToKey("management")
        node("management-shortcut").performClick()
        latest.assertIsDisplayed()

        node("list").performScrollToKey("controls")
        node("filter-FAILED").performScrollTo().performClick()
        node("list").performScrollToKey("controls")
        node("management-shortcut").performClick()
        node("management").assertIsDisplayed()
        node("management-shortcut").performClick()
        node("overview").assertIsDisplayed()
        latest.assertDoesNotExist()
    }

    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")
}
