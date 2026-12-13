package dev.junta.firmamobile.finiquito

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeveranceTest {
    @Test
    fun cgpjOneDayOnEachSideOfTheReformEarnsTwoIndependentlyRoundedMonths() {
        val award = unfair("2012-02-11", "2012-02-12")
        assertEquals(1L, award.priorMonths)
        assertEquals(1L, award.subsequentMonths)
        assertEquals(BigDecimal("6.50"), award.creditedDays)
        assertEquals(BigDecimal("650.00"), award.gross)
        assertEquals(BigDecimal("275.00"), unfair("2012-02-12", "2012-02-12").gross)
    }

    @Test
    fun historicalAmountFreezesAbove720ButNeverExceeds42Months() {
        assertEquals(BigDecimal("72000.00"), unfair("1996-02-12", "2026-01-01").gross)
        assertEquals(BigDecimal("72375.00"), unfair("1996-02-11", "2026-01-01").gross)
        assertEquals(BigDecimal("126000.00"), unfair("1980-01-01", "2026-01-01").gross)
        assertEquals(BigDecimal("72000.00"), unfair("1997-02-12", "2026-01-01").gross)
        assertEquals(BigDecimal("72000.00"), unfair("2012-02-12", "2040-01-01").gross)
    }

    @Test
    fun inclusiveLastDayAndPartialMonthsAtCalendarEdges() {
        assertEquals(3L, unfair("2016-01-01", "2016-03-31").subsequentMonths)
        assertEquals(4L, unfair("2016-01-01", "2016-04-01").subsequentMonths)
        assertEquals(1L, unfair("2025-01-31", "2025-02-28").subsequentMonths)
        assertEquals(12L, unfair("2024-02-29", "2025-02-28").subsequentMonths)
        assertEquals(BigDecimal("3300.00"), unfair("2024-01-01", "2024-12-31").gross)
    }

    @Test
    fun dailySalaryIsNotRoundedUntilTheFinalLineEvenForLeapYears() {
        val job = job("2024-02-29", "2025-02-28", "20000")
        assertEquals(BigDecimal("54.79"), job.dailySalary)
        assertEquals(BigDecimal("1808.22"), Severance.calculate(job, Exit.Unfair).gross)
        val leap = job("2024-02-29", "2024-02-29", "18766.13")
        assertEquals(BigDecimal("85.69"), Severance.calculate(leap, Exit.Objective(15)).gross)
    }

    @Test
    fun objectiveLimitIsTwelveThirtyDayMonthsWithoutSplittingTheReformMonth() {
        val notice = Exit.Objective(15)
        val exact = Severance.calculate(job("2008-01-01", "2025-12-31"), notice) as Compensation.Objective
        assertEquals(216L, exact.months)
        assertEquals(BigDecimal("36000.00"), exact.gross)
        assertFalse(exact.capped)
        val over = Severance.calculate(job("2008-01-01", "2026-01-01"), notice) as Compensation.Objective
        assertTrue(over.capped)
        assertEquals(exact.gross, over.gross)
        val short = Severance.calculate(job("2012-02-11", "2012-02-12"), notice)
        assertEquals(BigDecimal("166.67"), short.gross)
    }

    @Test
    fun fixedTermExpiryUsesServiceDaysNotMonthsAndExcludesTrainingAndSubstitution() {
        val ordinary = Exit.FixedTerm(Term.ORDINARY)
        val short = job("2026-01-01", "2026-01-31")
        val award = Severance.calculate(short, ordinary) as Compensation.FixedTerm
        assertEquals(31L, award.serviceDays)
        assertEquals(BigDecimal("101.92"), award.gross)
        assertEquals(BigDecimal("1200.00"), Severance.calculate(job("2025-01-01", "2025-12-31"), ordinary).gross)
        for (kind in listOf(Term.SUBSTITUTION, Term.TRAINING)) {
            assertEquals(Compensation.None, Severance.calculate(short, Exit.FixedTerm(kind)))
        }
        assertEquals(Notice.NotApplicable, Severance.notice(job("2025-01-01", "2025-12-31"), ordinary))
        assertEquals(Notice.CheckLongTermNotice, Severance.notice(job("2025-01-01", "2026-01-01"), ordinary))
    }

    @Test
    fun fixedTermCountsEveryWorkedDayWithoutRoundingAwayTheFirstOrLeapDay() {
        val expiry = Exit.FixedTerm(Term.ORDINARY)
        val day = Severance.calculate(job("2024-02-29", "2024-02-29"), expiry)
        val leap = Severance.calculate(job("2024-01-01", "2024-12-31"), expiry)
        assertEquals(BigDecimal("3.29"), day.gross)
        assertEquals(BigDecimal("1203.29"), leap.gross)
    }

    @Test
    fun transitionalTemporaryRatesFollowTheContractYearNotTheFinalYear() {
        for ((index, year) in (2011..2015).withIndex()) {
            val job = job("$year-12-31", "2016-01-01")
            val award = Severance.calculate(job, Exit.FixedTerm(Term.ORDINARY)) as Compensation.FixedTerm
            assertEquals(8 + index, award.daysPerYear)
        }
    }

    @Test
    fun seededIndependentQuarterDayOracleCoversBothCeilingsAndRounding() {
        val random = Random(520212)
        val reform = LocalDate.parse("2012-02-12")
        repeat(500) {
            val last = reform.plusDays(random.nextLong(12000))
            val first = last.minusDays(random.nextLong(19000))
            val annual = BigDecimal.valueOf(random.nextLong(100000, 90000000), 2)
            val job = Employment(first, last, annual)
            val old = monthCount(first, reform.minusDays(1)) * 15
            val recent = monthCount(maxOf(first, reform), last) * 11
            val quarters = if (old > 2880) minOf(5040, old) else minOf(2880, old + recent)
            val expected = (annual * quarters.toBigDecimal()).divide(BigDecimal("1460"), 2, RoundingMode.HALF_UP)
            assertEquals("$first through $last", expected, Severance.calculate(job, Exit.Unfair).gross)
        }
    }

    private fun monthCount(first: LocalDate, last: LocalDate): Int {
        if (last < first) return 0
        val months = (last.year - first.year) * 12 + last.monthValue - first.monthValue
        return if (last.dayOfMonth >= first.dayOfMonth) months + 1 else months
    }

    private fun unfair(first: String, last: String) =
        Severance.calculate(job(first, last), Exit.Unfair) as Compensation.Unfair

    private fun job(first: String, last: String, annual: String = "36500") =
        Employment(LocalDate.parse(first), LocalDate.parse(last), BigDecimal(annual))
}
