package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NominaPropertiesTest {
    @Test
    fun seededFullMonthChecksBoundsAndIndependentlyReconstructsEachNet() {
        val random = Random(260312)
        repeat(1200) {
            val group = random.nextInt(1, 12)
            val daily = group > 7 && random.nextBoolean()
            val temporary = random.nextBoolean()
            val month = YearMonth.of(2026, random.nextInt(1, 13))
            val schedule = EmploymentMonth(
                period = month,
                group = group,
                mode = if (daily) PayMode.DAILY else PayMode.MONTHLY,
                contract = if (temporary) Contract.TEMPORARY else Contract.INDEFINITE,
            )
            val pay = Earnings(
                ordinary = random.euros(90000, 1500000),
                irpf = random.euros(0, 50000),
                annualExtras = random.euros(30000, 850000),
                extraPaid = random.euros(0, 30000),
                overtime = if (group == 11) BigDecimal.ZERO else random.euros(0, 60000),
                forceMajeure = if (group == 11) BigDecimal.ZERO else random.euros(0, 10000),
            )
            val report = NominaCheck.audit(schedule, pay).value()
            checkBounds(report, schedule, pay)
            checkNet(report, pay, temporary)
        }
    }

    private fun checkBounds(result: Payroll, schedule: EmploymentMonth, pay: Earnings) {
        val days = schedule.period.lengthOfMonth().toBigDecimal()
        val daily = schedule.mode == PayMode.DAILY
        val cap = if (daily) BigDecimal("170.04") * days else BigDecimal("5101.20")
        val combined = if (daily) {
            pay.annualExtras.multiply(days).divide(BigDecimal("365"), 2, RoundingMode.HALF_UP)
        } else {
            pay.annualExtras.divide(BigDecimal("12"), 2, RoundingMode.HALF_UP)
        }.add(pay.ordinary)
        val floor = when {
            daily -> BigDecimal("47.48") * days
            schedule.group == 1 -> BigDecimal("1989.30")
            schedule.group == 2 -> BigDecimal("1649.70")
            schedule.group == 3 -> BigDecimal("1435.20")
            else -> BigDecimal("1424.40")
        }
        val occupational = combined + pay.overtime + pay.forceMajeure
        assertEquals(combined.max(floor).min(cap), result.bases.common)
        assertEquals(occupational.max(BigDecimal("1424.40")).min(BigDecimal("5101.20")), result.bases.professional)
        val charge = result.solidarity
        val portions = listOf(charge.first.base, charge.second.base, charge.third.base)
        assertTrue(portions.all { it.signum() >= 0 })
        assertEquals((combined - cap).max(BigDecimal("0.00")), portions.reduce(BigDecimal::add))
    }

    private fun checkNet(report: Payroll, pay: Earnings, temporary: Boolean) {
        val cc = report.bases.common
        val cp = report.bases.professional
        val employee = cc.charge("0.047") + cc.charge("0.0015") +
            cp.charge(if (temporary) "0.016" else "0.0155") + cp.charge("0.001") +
            pay.overtime.charge("0.047") + pay.forceMajeure.charge("0.02")
        val solidarity = with(report.solidarity) {
            first.base.charge("0.0019") + second.base.charge("0.0021") + third.base.charge("0.0024")
        }
        val gross = pay.ordinary + pay.overtime + pay.forceMajeure + pay.extraPaid
        assertEquals(employee, report.worker.total)
        assertEquals(solidarity, report.solidarity.employee)
        assertEquals(gross - employee - pay.irpf - solidarity, report.net)
        assertEquals(2, report.net.scale())
    }

    private fun Random.euros(low: Int, high: Int): BigDecimal = BigDecimal.valueOf(nextInt(low, high).toLong(), 2)

    private fun BigDecimal.charge(factor: String): BigDecimal = multiply(BigDecimal(factor))
        .setScale(2, RoundingMode.HALF_UP)
}
