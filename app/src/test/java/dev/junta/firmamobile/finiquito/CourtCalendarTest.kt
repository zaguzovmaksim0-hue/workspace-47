package dev.junta.firmamobile.finiquito

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CourtCalendarTest {
    @Test
    fun fridayStartsNextMondayAndAugustIsNotSkipped() {
        val friday = date("2026-07-31")
        val days = mutableSetOf(date("2026-08-10"), date("2026-08-15"))
        val calendar = CourtCalendar(friday.plusDays(1), date("2026-08-31"), days)
        days.clear()
        assertEquals(Challenge.InitialDeadline(date("2026-08-31")), deadline(friday, calendar))
    }

    @Test
    fun christmasRecessIsNotAWholeBlockOfHolidaysForDismissal() {
        val holidays = setOf(date("2026-12-25"), date("2027-01-01"), date("2027-01-06"))
        val calendar = CourtCalendar(date("2026-12-01"), date("2027-02-01"), holidays)
        assertEquals(Challenge.InitialDeadline(date("2027-01-20")), deadline(date("2026-12-18"), calendar))
    }

    @Test
    fun noDateFromMissingOrPartialCalendars() {
        val first = date("2026-05-01")
        val short = CourtCalendar(first, date("2026-05-28"), emptySet())
        val late = CourtCalendar(first.plusDays(4), date("2026-07-01"), emptySet())
        assertEquals(Challenge.CalendarNeeded, deadline(first, null))
        assertEquals(Challenge.CalendarNeeded, deadline(first, short))
        assertEquals(Challenge.CalendarNeeded, deadline(first, late))
        assertThrows(IllegalArgumentException::class.java) { CourtCalendar(first, first.minusDays(1), emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { CourtCalendar(first, first, setOf(first.plusDays(1))) }
    }

    @Test
    fun seededTwentiethEligibleDateAcrossYearsAndWeekdays() {
        val random = Random(520103)
        repeat(150) {
            val end = date("2023-01-01").plusDays(random.nextLong(2000))
            val days = (1L..90L).map { end.plusDays(it) }
            val holidays = days.shuffled(random).take(12).toSet()
            val eligible = days.filter { it.dayOfWeek.value <= 5 && it !in holidays }
            val calendar = CourtCalendar(days.first(), days.last(), holidays)
            assertEquals(Challenge.InitialDeadline(eligible[19]), deadline(end, calendar))
        }
    }

    private fun date(value: String) = LocalDate.parse(value)

    private fun deadline(last: LocalDate, calendar: CourtCalendar?): Challenge {
        val job = Employment(last.minusYears(1), last, BigDecimal("22000"))
        return Finiquito.estimate(job, Exit.Unfair, AccruedPay(BigDecimal.ZERO), courtCalendar = calendar).challenge
    }
}
