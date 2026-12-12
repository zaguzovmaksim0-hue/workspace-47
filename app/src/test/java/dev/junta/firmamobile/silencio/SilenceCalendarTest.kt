package dev.junta.firmamobile.silencio

import java.time.LocalDate
import java.time.YearMonth
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class SilenceCalendarTest {
    @Test
    fun incompleteAndExtremeSpansReturnUnknownInsteadOfGuessingOrCrashing() {
        val end = LocalDate.MAX
        val calendar = SilenceCalendar(end.minusDays(2), end, setOf(end))
        assertNull(calendar.rollForward(end))
        assertNull(calendar.certificateDue(end))
        assertNull(calendar.certificateDue(end.minusDays(2)))
        val future = SilenceCalendar(date("2026-05-01"), date("2026-05-31"), emptySet())
        assertNull(future.rollForward(date("2026-04-30")))
        assertEquals(ReviewIssue.INVALID_DATES, ordinary().estimate(end.toString()).issue())
        assertEquals(ReviewIssue.INVALID_DATES, ordinary("2016-10-01").estimate().issue())
    }

    @Test
    fun leapDayAndClosuresAcrossJurisdictionsAreNotSkipped() {
        val days = calendar("2024-02-29", "2024-03-01", "2024-03-04")
        val item = ordinary("2024-01-31").copy(term = ResolutionTerm.Months(1))
        val due = date("2024-03-05")
        assertEquals(SilenceEstimate.Pending(due), item.estimate("2024-03-04", days))
        assertEquals(due, (item.estimate("2024-03-06", days) as SilenceEstimate.Possible).due)
    }

    @Test
    fun seededMonthEndAndFifteenBusinessDaysUseAnIndependentCalendarOracle() {
        val random = Random(214031)
        val first = date("2024-01-01")
        val last = date("2030-12-31")
        val holidays = List(256) { first.plusDays(random.nextInt(2100).toLong()) }.toSet()
        val calendar = SilenceCalendar(first, last, holidays)
        fun workingDays(start: LocalDate) = generateSequence(start) { it.plusDays(1) }
            .filter { it.dayOfWeek.value <= 5 && it !in holidays }
        repeat(1024) {
            val start = first.plusDays(random.nextInt(1800).toLong())
            val months = 1 + random.nextInt(6)
            val month = YearMonth.from(start).plusMonths(months.toLong())
            val nominal = month.atDay(minOf(month.lengthOfMonth(), start.dayOfMonth))
            val due = workingDays(nominal).first()
            val item = ordinary(start.toString()).copy(term = ResolutionTerm.Months(months))
            assertEquals(SilenceEstimate.Pending(due), assessSilence(item, due, calendar))
            val dayAfter = due.plusDays(1)
            val result = assessSilence(item, dayAfter, calendar) as SilenceEstimate.Possible
            assertEquals(due, result.due)
            assertEquals(workingDays(dayAfter).take(15).last(), result.certificates?.automatic)
        }
    }
}
