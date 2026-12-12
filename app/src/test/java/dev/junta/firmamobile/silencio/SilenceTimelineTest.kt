package dev.junta.firmamobile.silencio

import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

internal class SilenceTimelineTest {
    private val item = ordinary("2026-01-12")
    private val notice = date("2026-02-04")
    private val limit = date("2026-02-17")
    private val prompt = Suspension.Correction(notice, date("2026-02-10"), limit)

    private fun filed(vararg periods: Suspension) = item.copy(timeline = VerifiedTimeline(periods.toList()))

    @Test
    fun correctionUsesActualIntervalAndRollsOnceAtTheEnd() {
        // Nominal April 12 (Sunday) + six elapsed days = Saturday April 18. Monday is closed too.
        val result = filed(prompt).estimate(dates = calendar("2026-04-20")) as SilenceEstimate.Possible
        assertEquals(date("2026-04-21"), result.due)
        assertEquals(date("2026-04-13"), (filed(prompt.copy(end = notice)).estimate() as SilenceEstimate.Possible).due)
    }

    @Test
    fun unresolvedCorrectionNeverTurnsIntoAutomaticGrant() {
        val open = filed(prompt.copy(end = null))
        assertEquals(SilenceEstimate.Suspended(notice), open.estimate("2026-02-12"))
        assertEquals(SilenceEstimate.Suspended(notice), open.estimate("2026-02-17"))
        val unpaid = open.estimate() as SilenceEstimate.Review
        assertEquals(ReviewIssue.UNRESOLVED_CORRECTION, unpaid.issue)
        assertEquals(date("2026-04-27"), unpaid.due)
        val late = filed(prompt.copy(end = limit.plusDays(2)))
        assertEquals(unpaid, late.estimate())
    }

    @Test
    fun reportHasAThreeMonthCapEvenIfReceivedLate() {
        val report = Suspension.Report(date("2026-02-10"), null)
        assertEquals(SilenceEstimate.Suspended(report.from), filed(report).estimate("2026-05-09"))
        // 89 elapsed days, not 90; April 12 + 89 = July 10.
        val expected = date("2026-07-10")
        assertEquals(expected, (filed(report).estimate() as SilenceEstimate.Possible).due)
        val late = report.copy(end = date("2026-08-11"))
        assertEquals(expected, (filed(late).estimate() as SilenceEstimate.Possible).due)
    }

    @Test
    fun invalidChronologyCannotReopenTheCase() {
        val invalid = listOf(
            prompt.copy(from = date("2026-01-10")),
            prompt.copy(end = notice.minusDays(1)),
            prompt.copy(grantedThrough = notice.minusDays(1)),
            Suspension.Report(date("2026-05-01"), null),
            Suspension.Report(date("2026-02-10"), date("2027-01-01")),
        )
        invalid.forEach { assertEquals(ReviewIssue.PAUSE_CHRONOLOGY, filed(it).estimate().issue()) }
        val interruption = item.copy(timeline = VerifiedTimeline(partyInterruption = true))
        assertEquals(ReviewIssue.PARTY_INTERRUPTION, interruption.estimate().issue())
        val many = item.copy(timeline = VerifiedTimeline(List(129) { prompt }))
        assertEquals(ReviewIssue.TOO_MANY_PAUSES, many.estimate().issue())
    }

    @Test
    fun extensionOrderIsBoundedAndDoesNotEraseCompletedPauses() {
        val valid = Extension(date("2026-03-31"), 6)
        val timeline = VerifiedTimeline(listOf(prompt), valid)
        val result = item.copy(timeline = timeline).estimate() as SilenceEstimate.Possible
        assertEquals(date("2026-07-20"), result.due)
        val invalid = listOf(
            valid.copy(notified = date("2026-04-30")),
            valid.copy(notified = date("2025-12-31")),
            valid.copy(totalMonthsFromStart = 7),
            valid.copy(totalMonthsFromStart = 3),
        )
        for (order in invalid) {
            val updated = item.copy(timeline = VerifiedTimeline(extension = order))
            assertEquals(ReviewIssue.INVALID_EXTENSION, updated.estimate().issue())
        }
    }

    @Test
    fun snapshotSurvivesChangesAndOverlappingPeriodsCountOnce() {
        val mutable = mutableListOf<Suspension>(prompt)
        val timeline = VerifiedTimeline(mutable)
        mutable.clear()
        val from = date("2026-02-06")
        val overlap = Suspension.Report(from, date("2026-02-10"))
        val expected = filed(prompt).estimate()
        assertEquals(expected, item.copy(timeline = timeline).estimate())
        assertEquals(expected, filed(overlap, prompt, prompt).estimate())
    }

    @Test
    fun seededIntervalsMatchAnIndependentSetOfCalendarDates() {
        val random = Random(122196)
        val base = date("2026-01-12")
        repeat(1024) {
            val days = mutableSetOf<LocalDate>()
            val intervals = List(random.nextInt(10)) {
                val from = base.plusDays(random.nextInt(70).toLong())
                val count = random.nextInt(20)
                repeat(count) { days += from.plusDays(it.toLong()) }
                val reason = Suspension.Cause.entries.randomCause(random)
                Suspension.Documented(from, from.plusDays(count.toLong()), reason)
            }
            val result = item.copy(timeline = VerifiedTimeline(intervals)).estimate() as SilenceEstimate.Possible
            var expected = date("2026-04-12").plusDays(days.size.toLong())
            while (expected.dayOfWeek.value > 5) expected = expected.plusDays(1)
            assertEquals(expected, result.due)
        }
    }

    private fun List<Suspension.Cause>.randomCause(source: Random): Suspension.Cause = this[source.nextInt(size)]
}
