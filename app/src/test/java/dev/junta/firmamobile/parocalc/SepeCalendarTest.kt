package dev.junta.firmamobile.parocalc

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class SepeCalendarTest {
    @Test
    fun paidVacationDelaysFirstDayInCalendarDaysAndChristmasHolidaysDoNotConsumeTheFifteenDays() {
        val covered = EmploymentEnd(LocalDate.parse("2026-12-10"), 7, 360)
        val first = LocalDate.parse("2026-12-18")
        val holidays = mutableSetOf("2026-12-25", "2027-01-01", "2027-01-06").mapTo(mutableSetOf(), LocalDate::parse)
        val calendar = SepeCalendar(first, LocalDate.parse("2027-01-31"), holidays)
        holidays.clear()
        val window = requireNotNull(calendar.afterWork(covered))
        assertEquals(first, window.firstDay)
        assertEquals(LocalDate.parse("2027-01-12"), window.timelyThrough)
        assertNull(filing.calendar.afterWork(covered))
    }

    @Test
    fun onlyBusinessDaysCountEvenWhenTheApplicationCouldStartOnSaturday() {
        val end = juneEnd.copy(lastWorked = LocalDate.parse("2026-05-29"))
        val window = requireNotNull(filing.calendar.afterWork(end))
        assertEquals(LocalDate.parse("2026-05-30"), window.firstDay)
        assertEquals(LocalDate.parse("2026-06-19"), window.timelyThrough)
        assertEquals(0, window.daysLostIfContributory(window.timelyThrough))
        assertEquals(23, window.daysLostIfContributory(LocalDate.parse("2026-06-22")))
        assertNull(filing.calendar.afterWork(end.copy(paidLeaveDays = -1)))
        assertNull(filing.calendar.afterWork(end.copy(paidLeaveDays = Int.MAX_VALUE)))
        assertNull(filing.calendar.afterWork(end.copy(lastWorked = LocalDate.MAX)))
    }

    @Test
    fun sixMonthDeadlineRollsOverOnlyTheFinalHolidayOrWeekend() {
        val calendar = filing.calendar
        // April 10 + 6 months falls on Saturday; Monday 12 October is a national holiday.
        assertEquals(LocalDate.parse("2026-10-13"), calendar.ordinaryLimit(LocalDate.parse("2026-04-10")))
        assertNull(calendar.ordinaryLimit(LocalDate.parse("2026-07-01")))
    }

    @Test
    fun seededCalendarsCountExactlyFifteenOpenDatesAndReturnTheEarliestSuchDate() {
        val random = Random(5315)
        val first = LocalDate.parse("2026-01-01")
        val calendarEnd = first.plusYears(1)
        repeat(150) {
            val closures = List(24) { first.plusDays(random.nextLong(365)) }.toSet()
            val calendar = SepeCalendar(first, calendarEnd, closures)
            val lastWork = first.plusDays(random.nextLong(270))
            val vacation = random.nextInt(31)
            val earliest = lastWork.plusDays(1L + vacation)
            val window = requireNotNull(calendar.afterWork(EmploymentEnd(lastWork, vacation, 360)))
            val workingDays = generateSequence(earliest) { it.plusDays(1) }
                .filter { it.dayOfWeek <= DayOfWeek.FRIDAY && it !in closures }
            assertEquals(earliest, window.firstDay)
            assertEquals(workingDays.take(15).last(), window.timelyThrough)
        }
    }
}
