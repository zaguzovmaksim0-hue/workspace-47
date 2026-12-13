package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class MinimumWageTest {
    private val day = LocalDate.of(2026, 1, 1)

    @Test
    fun fullTimeReferencesReconcileOverAYear() {
        val yearly = check(WagePeriod.Annual)
        val monthly = check(WagePeriod.MonthlyWithProratedExtras)
        val separate = check(WagePeriod.MonthlyWithSeparateExtras)
        assertEquals(BigDecimal("17094.00"), yearly.expected)
        assertEquals(BigDecimal("1424.50"), monthly.expected)
        assertEquals(BigDecimal("1221.00"), separate.expected)
        assertEquals(yearly.expected, monthly.expected * BigDecimal("12"))
        assertEquals(yearly.expected, separate.expected * BigDecimal("14"))
        assertEquals(BigDecimal("40.70"), check(WagePeriod.Days(1)).expected)
    }

    @Test
    fun comparesOnlyCashUsingTheShareOfAFullWorkingDay() {
        val result = check(WagePeriod.MonthlyWithProratedExtras, "0.50", "712.24")
        assertEquals(BigDecimal("712.25"), result.expected)
        assertEquals(BigDecimal("-0.01"), result.difference)
        assertEquals(BigDecimal("0.01"), result.shortfall)
        assertEquals(BigDecimal("0.00"), check(WagePeriod.Days(2), "0.50", "45").shortfall)
        assertEquals(BigDecimal("0.41"), check(WagePeriod.Days(1), "0.01").expected)
        assertEquals(BigDecimal("5688.88"), check(WagePeriod.Annual, "0.3328").expected)
    }

    @Test
    fun shortContractChecksTotalServiceForTheSameEmployerNotJustThisPayslip() {
        val affected = WagePeriod.ShortFixedTerm(2, 120)
        assertEquals(BigDecimal("115.64"), check(affected).expected)
        assertEquals(BigDecimal("57.82"), check(affected, "0.50").expected)
        listOf(affected.copy(totalServiceDays = 121), WagePeriod.ShortFixedTerm(2, 1)).forEach {
            assertEquals(Audit.Unknown(Problem.WAGE_WINDOW), MinimumWage.audit(day, it, BigDecimal.ZERO))
        }
    }

    @Test
    fun externalHouseholdRateUsesActualHoursAndNoSecondPartTimeReduction() {
        val hours = WagePeriod.ExternalHouseholdHours(BigDecimal("2.5"))
        assertEquals(BigDecimal("23.88"), check(hours).expected)
        val adjusted = MinimumWage.audit(day, hours, BigDecimal.TEN, BigDecimal("0.5"))
        assertEquals(Audit.Unknown(Problem.WORK_FRACTION), adjusted)
    }

    @Test
    fun rejectsNonPositiveOrExtremeUnitsAndUnexpectedYears() {
        val invalid = listOf(
            WagePeriod.Days(0),
            WagePeriod.Days(366),
            WagePeriod.ShortFixedTerm(0, 30),
            WagePeriod.ExternalHouseholdHours(BigDecimal.ZERO),
            WagePeriod.ExternalHouseholdHours(BigDecimal("1E+999999")),
        )
        invalid.forEach { assertEquals(Audit.Unknown(Problem.WAGE_WINDOW), MinimumWage.audit(day, it, BigDecimal.ONE)) }
        listOf("0", "-1", "1.001", "1E-999999").forEach {
            val estimate = MinimumWage.audit(day, WagePeriod.Annual, BigDecimal.TEN, BigDecimal(it))
            assertEquals(Audit.Unknown(Problem.WORK_FRACTION), estimate)
        }
        listOf(day.minusDays(1), day.plusYears(1)).forEach {
            assertEquals(Audit.Unknown(Problem.YEAR), MinimumWage.audit(it, WagePeriod.Annual, BigDecimal.TEN))
        }
        val end = day.plusYears(1).minusDays(1)
        assertEquals(check(WagePeriod.Annual), MinimumWage.audit(end, WagePeriod.Annual, BigDecimal.ZERO).value())
    }

    private fun check(period: WagePeriod, ctp: String = "1", actual: String = "0"): Comparison =
        MinimumWage.audit(day, period, BigDecimal(actual), BigDecimal(ctp)).value()
}
