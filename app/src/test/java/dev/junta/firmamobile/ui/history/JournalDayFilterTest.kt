package dev.junta.firmamobile.ui.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

class JournalDayFilterTest {
    @Test
    fun seededDayAndOutcomePartitionsPreserveGlobalSnapshotAndExport() {
        val random = Random(1803)
        val anchors = listOf("2026-03-29T01:00:00Z", "2026-10-25T01:00:00Z").map(Instant::parse)
        val zones = listOf("Europe/Madrid", "Atlantic/Canary", "Pacific/Kiritimati", "America/New_York")
        repeat(150) {
            val anchor = anchors.random(random)
            val zone = ZoneId.of(zones.random(random))
            val today = anchor.atZone(zone).toLocalDate()
            val journal = InMemoryOperationJournal(64)
            repeat(random.nextInt(65)) {
                journal.append(OperationKind.VERIFY, LocalOutcome.entries.random(random),
                    anchor.plusSeconds(random.nextLong(-172800, 172801)))
            }
            journal.append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.MAX)
            val snapshot = journal.snapshot()
            val before = OperationJournalJson.toUtf8(snapshot)
            val dates = snapshot.entries.filter { it.occurredAt != Instant.MAX }
                .map { it.occurredAt.atZone(zone).toLocalDate() }.distinct().sortedDescending()
            assertEquals(dates, journalAvailableDates(snapshot, zone))
            val days = listOf(JournalDayFilter.All, JournalDayFilter.Today, JournalDayFilter.Yesterday) +
                dates.map { JournalDayFilter.Date(it) }
            for (day in days) {
                val expected = snapshot.entries.filter { entry ->
                    val date = if (entry.occurredAt == Instant.MAX) null else entry.occurredAt.atZone(zone).toLocalDate()
                    when (day) {
                        JournalDayFilter.All -> true
                        JournalDayFilter.Today -> date == today
                        JournalDayFilter.Yesterday -> date == today.minusDays(1)
                        is JournalDayFilter.Date -> date == day.value
                    }
                }
                for (outcome in VerificationJournalFilter.entries) {
                    val view = presentJournalList(snapshot, outcome, zone, day, today)
                    val rows = expected.filter(outcome::matches).sortedByDescending { it.sequence }
                    assertEquals(rows, view.view.rows)
                    assertEquals(rows, view.rows.map { it.entry })
                    assertEquals(rows.size, view.view.visibleCount)
                    assertEquals(snapshot.entries.size, view.view.totalCount)
                    assertEquals(rows.isEmpty(), view.view.isFilterEmpty)
                    for (category in VerificationJournalFilter.entries) {
                        assertEquals(expected.count(category::matches), view.counts.getValue(category))
                    }
                }
            }
            assertEquals(JournalFilters(), JournalFilters(VerificationJournalFilter.FAILED, JournalDayFilter.Today)
                .copy(outcome = VerificationJournalFilter.ALL, day = JournalDayFilter.All))
            assertArrayEquals(before, OperationJournalJson.toUtf8(snapshot))
            assertEquals(snapshot.entries, journal.snapshot().entries)
        }
    }

    @Test
    fun springAndAutumnDaysAreCalendarDaysAndUnknownTimeOnlyAppearsInAllDays() {
        val zone = ZoneId.of("Europe/Madrid")
        for (today in listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25))) {
            val start = today.atStartOfDay(zone).toInstant()
            val end = today.plusDays(1).atStartOfDay(zone).toInstant()
            val journal = InMemoryOperationJournal()
            for (time in listOf(start.minusNanos(1), start, end.minusNanos(1), end, Instant.MIN, Instant.MAX)) {
                journal.append(OperationKind.VERIFY, LocalOutcome.COMPLETED, time)
            }
            val snapshot = journal.snapshot()
            fun sequences(day: JournalDayFilter) =
                presentJournalList(snapshot, VerificationJournalFilter.ALL, zone, day, today).view.rows.map { it.sequence }
            assertEquals(listOf(3L, 2L), sequences(JournalDayFilter.Today))
            assertEquals(listOf(1L), sequences(JournalDayFilter.Yesterday))
            assertEquals(listOf(3L, 2L), sequences(JournalDayFilter.Date(today)))
            assertEquals((6L downTo 1L).toList(), sequences(JournalDayFilter.All))
            assertTrue(journalAvailableDates(snapshot, zone).size == 3)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class JournalDayFilterComposeTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun landscapeDoubleFontEmptyIntersectionResetsBothFilters() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 10, 25)
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, today.atStartOfDay(zone).toInstant())
            append(OperationKind.VERIFY, LocalOutcome.FAILED, today.minusDays(1).atStartOfDay(zone).toInstant())
        }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    Box(Modifier.size(560.dp, 300.dp)) {
                        verificationJournalContent(VerificationJournalState(journal.snapshot()), zone, today, {}, { false })
                    }
                }
            }
        }
        node("day-selector").performScrollTo().performClick()
        node("day-today").performScrollTo().performClick()
        node("filter-FAILED").performScrollTo().performClick()
        node("reset-filters").performScrollTo().performClick()
        node("filter-ALL").performScrollTo().assertIsSelected()
        node("row-1").performScrollTo().assertExists()
        node("row-2").performScrollTo().assertExists()
        assertEquals(2, journal.snapshot().entries.size)
    }

    @Test
    fun todaySelectionTracksMidnightAndTimeZoneChanges() {
        assertRelativeDayRefresh("today", setOf(2), setOf(3), setOf(2, 3))
    }

    @Test
    fun yesterdaySelectionTracksMidnightAndTimeZoneChanges() {
        assertRelativeDayRefresh("yesterday", setOf(1), setOf(2), setOf(1))
    }

    private fun assertRelativeDayRefresh(
        dayTag: String,
        beforeMidnight: Set<Int>,
        afterMidnight: Set<Int>,
        afterZoneChange: Set<Int>,
    ) {
        val utc = ZoneId.of("UTC")
        val date = LocalDate.of(2026, 10, 25)
        val calendar = mutableStateOf(utc to date)
        val journal = InMemoryOperationJournal().apply {
            for (stamp in listOf("2026-10-24T12:00:00Z", "2026-10-25T12:00:00Z", "2026-10-26T00:10:00Z")) {
                append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.parse(stamp))
            }
        }
        val state = VerificationJournalState(journal.snapshot())
        rule.setContent {
            val (zone, today) = calendar.value
            JuntaFirmaTheme {
                verificationJournalContent(state, zone, today, {}, { false })
            }
        }
        node("day-selector").performScrollTo().performClick()
        node("day-$dayTag").performScrollTo().performClick()
        assertVisibleRows(beforeMidnight)

        rule.runOnIdle { calendar.value = utc to date.plusDays(1) }
        assertVisibleRows(afterMidnight)

        // At 00:15 UTC on the 26th, New York is still on the 25th.
        rule.runOnIdle { calendar.value = ZoneId.of("America/New_York") to date }
        assertVisibleRows(afterZoneChange)
    }

    private fun assertVisibleRows(expected: Set<Int>) {
        for (sequence in 1..3) {
            val row = node("row-$sequence")
            if (sequence in expected) row.performScrollTo().assertExists() else row.assertDoesNotExist()
        }
    }

    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")
}
