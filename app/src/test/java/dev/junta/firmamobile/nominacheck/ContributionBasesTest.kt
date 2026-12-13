package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class ContributionBasesTest {
    @Test
    fun floorsAreGroupSpecificOnlyForCommonContingencies() {
        val minimums = listOf("1989.30", "1649.70", "1435.20", "1424.40", "1424.40", "1424.40", "1424.40")
        minimums.forEachIndexed { index, minimum ->
            val job = fullMonth.copy(group = index + 1)
            val low = NominaCheck.audit(job, BigDecimal("1000").asPay()).value()
            assertEquals(BigDecimal(minimum), low.bases.common)
            assertEquals(BigDecimal("1424.40"), low.bases.professional)
            val high = NominaCheck.audit(job, BigDecimal("7000").asPay()).value()
            assertEquals(BigDecimal("5101.20"), high.bases.common)
            assertEquals(high.bases.common, high.bases.professional)
        }
    }

    @Test
    fun dailyBoundsUseCalendarDaysAndMonthlyIndicatorKeepsTheGeneralCeiling() {
        for (group in 8..11) {
            val daily = fullMonth.copy(group = group, mode = PayMode.DAILY)
            val pay = Earnings(BigDecimal("8400"), BigDecimal("2500"))
            val february = NominaCheck.audit(daily, pay).value()
            assertEquals(BigDecimal("4761.12"), february.bases.common)
            assertEquals(BigDecimal("5101.20"), february.bases.professional)
            assertEquals(BigDecimal("5577.00"), february.net)
            val march = daily.copy(period = daily.period.plusMonths(1))
            val low = NominaCheck.audit(march, BigDecimal("1200").asPay()).value()
            assertEquals(BigDecimal("1471.88"), low.bases.common)
            assertEquals(BigDecimal("1424.40"), low.bases.professional)
            val monthly = daily.copy(mode = PayMode.MONTHLY)
            val ordinaryMonth = NominaCheck.audit(monthly, BigDecimal("8000").asPay()).value()
            assertEquals(BigDecimal("5101.20"), ordinaryMonth.bases.common)
        }
    }

    @Test
    fun dailyExtraAccrualRoundsOnceAfterApplyingCalendarDays() {
        val daily = fullMonth.copy(group = 9, mode = PayMode.DAILY)
        val pay = BigDecimal("2000").asPay().copy(annualExtras = BigDecimal("2025"))
        val breakdown = NominaCheck.audit(daily, pay).value()
        assertEquals(BigDecimal("155.34"), breakdown.bases.accruedExtras)
        assertEquals(BigDecimal("2155.34"), breakdown.bases.common)
    }

    @Test
    fun partTimeUsesActualHoursNotTheSmiRatio() {
        val job = fullMonth.copy(group = 1, partTime = PartTime(BigDecimal("80")))
        val result = NominaCheck.audit(job, BigDecimal("750").asPay()).value()
        assertEquals(BigDecimal("958.40"), result.bases.common)
        assertEquals(BigDecimal("750.00"), result.bases.professional)
        val minimums = listOf("11.98", "9.94", "8.65") + List(8) { "8.58" }
        minimums.forEachIndexed { index, expected ->
            val details = NominaCheck.audit(job.copy(group = index + 1), BigDecimal("500").asPay()).value()
            assertEquals(BigDecimal(expected) * BigDecimal("80"), details.bases.common)
            assertEquals(BigDecimal("686.40"), details.bases.professional)
        }
        val paidWell = NominaCheck.audit(job, BigDecimal("4950").asPay()).value()
        assertEquals(BigDecimal("4950.00"), paidWell.bases.common)
        assertEquals(BigDecimal("0.00"), paidWell.solidarity.employee)
    }

    @Test
    fun partTimeRequiresConsistentHoursAndCanOnlyIncludeForceMajeureOvertime() {
        val hours = PartTime(BigDecimal("80"))
        val job = fullMonth.copy(partTime = hours)
        val pay = BigDecimal("500").asPay()
        for (invalid in listOf("0", "-2", "800", "1E+999999")) {
            val bad = job.copy(partTime = PartTime(BigDecimal(invalid)))
            assertEquals(Audit.Unknown(Problem.HOURS), NominaCheck.audit(bad, pay))
        }
        assertEquals(Audit.Unknown(Problem.SCOPE), NominaCheck.audit(job, pay.copy(overtime = BigDecimal("10"))))
        val emergency = pay.copy(forceMajeure = BigDecimal("20"))
        assertEquals(Audit.Unknown(Problem.HOURS), NominaCheck.audit(job, emergency))
        val extraHour = job.copy(partTime = hours.copy(forceMajeureHours = BigDecimal.ONE))
        val result = NominaCheck.audit(extraHour, emergency).value()
        assertEquals(BigDecimal("686.40"), result.bases.common)
        assertEquals(BigDecimal("694.98"), result.bases.professional)
        assertEquals(BigDecimal("0.40"), result.worker.forceMajeure)
    }
}
