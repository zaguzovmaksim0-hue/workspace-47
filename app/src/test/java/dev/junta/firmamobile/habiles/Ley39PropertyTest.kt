package dev.junta.firmamobile.habiles

import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Ley39PropertyTest {
    private val first = date("2026-01-01")
    private val days = List(730) { first.plusDays(it.toLong()) }
    private val fixtures = AgeArea.entries.associateWith { expectedHolidays(it) }

    @Test
    fun everyUnitMatchesAnIndependentOrderedSetOfOpenDatesAndDualLocalitiesAreSymmetric() {
        val random = Random(39_2015)
        repeat(4096) { trial ->
            val event = days.random(random).minusDays(1)
            val home = place(random)
            val office = place(random)
            val unit = DeadlineUnit.entries.random(random)
            val amount = when (unit) {
                DeadlineUnit.YEARS -> 1
                DeadlineUnit.MONTHS -> random.nextInt(1, 18)
                else -> random.nextInt(1, 180)
            }
            val available = days.filter {
                it > event && it.dayOfWeek.value <= 5 && it !in home.holidays && it !in office.holidays
            }
            val expected = oracle(event, unit, amount, available)
            val calendar = DeadlineCalendar.Ordinary(home.place, office.place)
            val inverse = DeadlineCalendar.Ordinary(office.place, home.place)
            assertEquals("trial=$trial", expected, calculateDeadline(event, amount, calendar, unit))
            assertEquals("reversed=$trial", expected, calculateDeadline(event, amount, inverse, unit))
            if (expected is Deadline.Calculated) {
                val incomplete = DeadlineCalendar.Ordinary(AgePlace(home.place.area), AgePlace(office.place.area))
                val estimate = calculateDeadline(event, amount, incomplete, unit) as Deadline.Projection
                assertTrue(estimate.earliestByKnownCalendar.lastDay <= expected.dates.lastDay)
            }
        }
    }

    @Test
    fun rollForwardStopsAtTheLastPublishedYearRatherThanProjectingAnotherCalendar() {
        val closed = AgePlace(AgeArea.MADRID, mapOf(2027 to setOf(days.last())))
        val calendar = DeadlineCalendar.Ordinary(closed, closed)
        for (unit in DeadlineUnit.entries) {
            val event = when (unit) {
                DeadlineUnit.YEARS -> date("2026-12-31")
                DeadlineUnit.MONTHS -> date("2027-10-31")
                else -> date("2027-12-30")
            }
            val amount = if (unit == DeadlineUnit.MONTHS) 2 else 1
            val result = calculateDeadline(event, amount, calendar, unit)
            assertEquals(Deadline.Unknown(DeadlineProblem.OUTSIDE_EDITION), result)
        }
    }

    private class TestPlace(val place: AgePlace, val holidays: Set<LocalDate>)

    private fun place(random: Random): TestPlace {
        val area = AgeArea.entries.random(random)
        val extra = List(4) { days.random(random) }.toSet()
        val local = listOf(2026, 2027).associateWith { year -> extra.filter { it.year == year }.toSet() }
        return TestPlace(AgePlace(area, local), fixtures.getValue(area) + extra)
    }

    // Index precomputed open dates instead of the production countdown and LocalDate.plusMonths.
    private fun oracle(
        event: LocalDate,
        unit: DeadlineUnit,
        amount: Int,
        open: List<LocalDate>,
    ): Deadline {
        val outside = Deadline.Unknown(DeadlineProblem.OUTSIDE_EDITION)
        val nominal = when (unit) {
            DeadlineUnit.WORKING_DAYS -> open.getOrNull(amount - 1) ?: return outside
            DeadlineUnit.CALENDAR_DAYS -> LocalDate.ofEpochDay(event.toEpochDay() + amount)
            DeadlineUnit.MONTHS, DeadlineUnit.YEARS -> {
                val months = if (unit == DeadlineUnit.YEARS) amount * 12 else amount
                val target = YearMonth.from(event).plusMonths(months.toLong())
                target.atDay(minOf(event.dayOfMonth, target.lengthOfMonth()))
            }
        }
        val final = open.firstOrNull { it >= nominal } ?: return outside
        return Deadline.Calculated(DeadlineDates(event.plusDays(1), nominal, final))
    }
}
