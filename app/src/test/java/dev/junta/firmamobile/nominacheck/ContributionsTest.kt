package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContributionsTest {
    @Test
    fun meiHasExplicitWorkerAndEmployerSharesThrough2050() {
        val employee = listOf("0.10", "0.12", "0.13", "0.15", "0.17", "0.18") + List(22) { "0.20" }
        val employer = listOf("0.50", "0.58", "0.67", "0.75", "0.83", "0.92") + List(22) { "1.00" }
        assertNull(meiRate(2022))
        assertNull(meiRate(2051))
        employee.indices.forEach { index ->
            val rate = requireNotNull(meiRate(2023 + index))
            assertEquals(BigDecimal(employee[index]), rate.employee)
            assertEquals(BigDecimal(employer[index]), rate.employer)
        }
        assertEquals(BigDecimal("0.90"), requireNotNull(meiRate(2026)).total)
    }

    @Test
    fun solidarityIsProgressiveAndOnlyEmployeeAmountsAreWithheld() {
        val result = NominaCheck.audit(fullMonth, Earnings(BigDecimal("8000"), BigDecimal("2000"))).value()
        val charge = result.solidarity
        val bands = listOf(charge.first, charge.second, charge.third)
        assertEquals(listOf("510.12", "2040.48", "348.20"), bands.map { it.base.toPlainString() })
        assertEquals(listOf("1.15", "1.25", "1.46"), bands.map { it.rate.total.toPlainString() })
        assertEquals(listOf("0.97", "4.29", "0.84"), bands.map { it.employee.toPlainString() })
        assertEquals(listOf("4.90", "21.22", "4.25"), bands.map { it.employer.toPlainString() })
        assertEquals(BigDecimal("6.10"), charge.employee)
        assertEquals(BigDecimal("30.37"), charge.employer)
        assertEquals(BigDecimal("331.58"), result.worker.total)
        assertEquals(BigDecimal("5662.32"), result.net)
    }

    @Test
    fun eachThresholdUsesOnlyTheFractionAboveIt() {
        val vectors = listOf(
            "5101.20" to listOf("0.00", "0.00", "0.00"),
            "5101.21" to listOf("0.01", "0.00", "0.00"),
            "5611.32" to listOf("510.12", "0.00", "0.00"),
            "5611.33" to listOf("510.12", "0.01", "0.00"),
            "7651.80" to listOf("510.12", "2040.48", "0.00"),
            "7651.81" to listOf("510.12", "2040.48", "0.01"),
        )
        vectors.forEach { (pay, expected) ->
            val tiers = NominaCheck.audit(fullMonth, BigDecimal(pay).asPay()).value().solidarity
            assertEquals(pay, expected, listOf(tiers.first, tiers.second, tiers.third).map { it.base.toPlainString() })
        }
    }

    @Test
    fun uncappedAccrualNotCashReceivedNorOvertimeControlsThreshold() {
        val pay = BigDecimal("5101.20").asPay().copy(overtime = BigDecimal("2898.80"))
        val overtimeOnly = NominaCheck.audit(fullMonth, pay).value()
        assertEquals(BigDecimal("0.00"), overtimeOnly.solidarity.employee)
        assertEquals(BigDecimal("136.24"), overtimeOnly.worker.overtime)
        val monthly = BigDecimal("4800").asPay().copy(annualExtras = BigDecimal("9600"))
        val normal = NominaCheck.audit(fullMonth, monthly).value()
        val payday = NominaCheck.audit(fullMonth, monthly.copy(extraPaid = BigDecimal("4800"))).value()
        assertEquals(BigDecimal("498.80"), normal.solidarity.first.base)
        assertEquals(normal.solidarity, payday.solidarity)
    }
}
