package dev.junta.firmamobile.ui.history

import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Wave25JournalKindFilterTest {
    @Test
    fun seededIntersectionsKeepSequenceCountsHeadingsAndFullExport() {
        val random = Random(2504)
        val zones = listOf("Europe/Madrid", "Atlantic/Canary", "Pacific/Kiritimati", "America/New_York")
        val anchors = listOf(Instant.parse("2026-03-29T01:00:00Z"), Instant.parse("2026-10-25T01:00:00Z"))
        repeat(80) {
            val zone = ZoneId.of(zones.random(random))
            val anchor = anchors.random(random)
            val today = anchor.atZone(zone).toLocalDate()
            val journal = InMemoryOperationJournal()
            repeat(random.nextInt(65)) {
                val instant = when (random.nextInt(20)) {
                    0 -> Instant.MIN
                    1 -> Instant.MAX
                    else -> anchor.plusSeconds(random.nextLong(-172800, 172801))
                }
                journal.append(OperationKind.entries.random(random), LocalOutcome.entries.random(random), instant)
            }
            val snapshot = journal.snapshot()
            val before = OperationJournalJson.toUtf8(snapshot)
            val dates = snapshot.entries.mapNotNull { dateOf(it, zone) }.distinct().sortedDescending()
            assertEquals(dates, journalAvailableDates(snapshot, zone))
            val days = listOf(JournalDayFilter.All, JournalDayFilter.Today, JournalDayFilter.Yesterday) +
                (dates + today.plusDays(5)).distinct().map { JournalDayFilter.Date(it) }
            for (day in days) {
                for (kind in listOf(null) + OperationKind.entries) {
                    val partition = snapshot.entries.filter {
                        (kind == null || it.kind == kind) && matchesDay(dateOf(it, zone), day, today)
                    }
                    for (filter in VerificationJournalFilter.entries) {
                        val rows = partition.filter { matchesOutcome(it.outcome, filter) }
                            .sortedByDescending { it.sequence }
                        val actual = presentJournalList(snapshot, JournalFilters(filter, day, kind), zone, today)
                        assertEquals(rows, actual.view.rows)
                        assertEquals(rows, actual.rows.map { it.entry })
                        assertEquals(rows.size, actual.view.visibleCount)
                        assertEquals(snapshot.entries.size, actual.view.totalCount)
                        assertEquals(snapshot.entries.isEmpty(), actual.view.isJournalEmpty)
                        assertEquals(snapshot.entries.isNotEmpty() && rows.isEmpty(), actual.view.isFilterEmpty)
                        assertEquals(
                            VerificationJournalFilter.entries.associateWith { category ->
                                partition.count { matchesOutcome(it.outcome, category) }
                            },
                            actual.counts,
                        )
                        assertDates(rows, actual.rows, zone)
                    }
                }
            }
            assertArrayEquals(before, OperationJournalJson.toUtf8(snapshot))
            assertEquals(snapshot.entries, journal.snapshot().entries)
        }
    }

    private fun dateOf(entry: OperationJournalEntry, zone: ZoneId): LocalDate? =
        if (entry.occurredAt == Instant.MIN || entry.occurredAt == Instant.MAX) null
        else entry.occurredAt.atZone(zone).toLocalDate()

    private fun matchesDay(date: LocalDate?, day: JournalDayFilter, today: LocalDate): Boolean = when (day) {
        JournalDayFilter.All -> true
        JournalDayFilter.Today -> date == today
        JournalDayFilter.Yesterday -> date == today.minusDays(1)
        is JournalDayFilter.Date -> date == day.value
    }

    private fun matchesOutcome(outcome: LocalOutcome, filter: VerificationJournalFilter): Boolean = when (filter) {
        VerificationJournalFilter.ALL -> true
        VerificationJournalFilter.COMPLETED -> outcome == LocalOutcome.COMPLETED
        VerificationJournalFilter.CANCELLED -> outcome == LocalOutcome.CANCELLED
        VerificationJournalFilter.FAILED -> outcome == LocalOutcome.FAILED
    }

    private fun assertDates(entries: List<OperationJournalEntry>, rows: List<JournalDatedRow>, zone: ZoneId) {
        val dates = entries.map { dateOf(it, zone) }
        rows.forEachIndexed { index, row ->
            val date = dates[index]
            val first = dates.indexOf(date)
            assertEquals(date?.takeIf { index == first }, row.heading)
            assertEquals(date, row.localTime?.toLocalDate())
            val runStart = (index downTo 0).firstOrNull { it == 0 || dates[it - 1] != date }
            assertEquals(date != null && runStart != first, row.repeatDate)
        }
    }
}
