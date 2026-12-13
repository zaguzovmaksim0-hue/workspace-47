package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FrenchMortgageTest {
    @Test
    fun monthlyCentsAndLastInstalmentMatchAnIndependentAnnuity() {
        val plan = mortgage("200000", "5", 360).baseline
        assertEquals(BigDecimal("1073.64"), plan.regularPayment)
        assertEquals(BigDecimal("833.33"), plan.instalments.first().interest)
        assertEquals(BigDecimal("240.31"), plan.instalments.first().principal)
        assertEquals(BigDecimal("199759.69"), plan.instalments.first().balanceAfter)
        assertEquals(BigDecimal("1076.48"), plan.instalments.last().payment)
        assertEquals(BigDecimal("186513.24"), plan.totalInterest)
        assertEquals(BigDecimal("386513.24"), plan.totalPayments)
    }

    @Test
    fun comparisonSeparatesGrossInterestSavingsFromCapitalRepaidUpFront() {
        val options = mortgage("200000", "5", 360).compare(BigDecimal("20000"))
        val shorter = options.getValue(Reduction.REDUCE_TERM)
        val cheaper = options.getValue(Reduction.REDUCE_QUOTA)
        assertEquals(BigDecimal("1073.64"), shorter.plan.regularPayment)
        assertEquals(71, shorter.monthsSaved)
        assertEquals(BigDecimal("432.12"), shorter.plan.instalments.last().payment)
        assertEquals(BigDecimal("56872.80"), shorter.interestSaved)
        assertEquals(BigDecimal("966.28"), cheaper.plan.regularPayment)
        assertEquals(0, cheaper.monthsSaved)
        assertEquals(BigDecimal("18653.40"), cheaper.interestSaved)
        assertEquals(BigDecimal("965.32"), cheaper.plan.instalments.last().payment)
    }

    @Test
    fun noInterestNoDivisionByZeroAndLastCentReallyClearsTheBalance() {
        val loan = mortgage("100", "0", 3)
        val instalments = loan.baseline.instalments
        assertEquals(listOf("33.33", "33.33", "33.34"), instalments.map { it.payment.toPlainString() })
        assertEquals(BigDecimal("0.00"), loan.baseline.totalInterest)
        val options = loan.compare(BigDecimal("50.00"))
        assertEquals(2, options.getValue(Reduction.REDUCE_TERM).plan.instalments.size)
        assertEquals(3, options.getValue(Reduction.REDUCE_QUOTA).plan.instalments.size)
        assertEquals(BigDecimal("0.01"), mortgage("1", "6", 2).baseline.instalments.first().interest)
    }

    @Test
    fun totalPayoffLeavesNoPhantomPaymentOrInterest() {
        val loan = mortgage("10000.01", "3.4", 180)
        loan.compare(BigDecimal("10000.01")).values.forEach {
            assertEquals(180, it.monthsSaved)
            assertEquals(loan.baseline.totalInterest, it.interestSaved)
            assertTrue(it.plan.instalments.isEmpty())
            assertEquals(BigDecimal("0.00"), it.plan.regularPayment)
            assertEquals(BigDecimal("0.00"), it.plan.totalPayments)
        }
    }

    @Test
    fun verySmallResidualHasOnePaymentNotHundredsOfZeroPayments() {
        val options = mortgage("10000", "2.5", 360).compare(BigDecimal("9999.99"))
        options.values.forEach {
            assertEquals(BigDecimal("0.01"), it.plan.instalments.single().payment)
            assertEquals(BigDecimal("0.00"), it.plan.instalments.single().balanceAfter)
        }
    }

    @Test
    fun badUnitsSubcentsAndUnboundedInputsAreNotSilentlyRounded() {
        for (months in listOf(0, -1, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { mortgage("100", "3", months) }
        }
        for (balance in listOf("0", "-1", "1.001", "1e10000000", "1e-10000000")) {
            assertThrows(IllegalArgumentException::class.java) { mortgage(balance, "3", 12) }
        }
        for (rate in listOf("-1", "1e10000000", "1e-10000000")) {
            assertThrows(IllegalArgumentException::class.java) { mortgage("100", rate, 12) }
        }
        val loan = mortgage("100", "3", 12)
        for (extra in listOf("-1", "0", "100.01", "0.001")) {
            assertThrows(IllegalArgumentException::class.java) { loan.compare(BigDecimal(extra)) }
        }
    }

    @Test
    fun seededProjectionsConservePrincipalAndRecomputeInterestOnDecliningBalance() {
        val random = Random(58)
        repeat(150) {
            val balance = BigDecimal.valueOf(random.nextLong(100_000_00L, 900_000_00L), 2)
            val rate = BigDecimal.valueOf(random.nextLong(0, 12501), 3)
            val loan = FrenchMortgage(balance, rate, random.nextInt(1, 481))
            checkSchedule(loan.baseline, balance, rate)
            val extra = BigDecimal.valueOf(random.nextLong(1, balance.movePointRight(2).longValueExact()), 2)
            val alternatives = loan.compare(extra)
            alternatives.values.forEach { option ->
                checkSchedule(option.plan, balance - extra, rate)
                assertEquals(loan.baseline.totalPayments, extra + option.plan.totalPayments + option.interestSaved)
                assertTrue(option.monthsSaved >= 0)
            }
            val term = alternatives.getValue(Reduction.REDUCE_TERM)
            val quota = alternatives.getValue(Reduction.REDUCE_QUOTA)
            assertTrue(term.monthsSaved >= quota.monthsSaved)
            assertTrue(quota.plan.regularPayment <= loan.baseline.regularPayment)
            assertTrue(term.interestSaved >= quota.interestSaved)
        }
    }

    @Test
    fun aSmallPrepaymentCannotExtendTheActualPayoffMonthByRounding() {
        val loan = mortgage("0.10", "0", 6)
        val quota = loan.compare(BigDecimal("0.02")).getValue(Reduction.REDUCE_QUOTA)
        assertEquals(5, loan.baseline.instalments.size)
        assertTrue(quota.monthsSaved >= 0)
        assertTrue(quota.plan.instalments.size <= loan.baseline.instalments.size)
        assertEquals(BigDecimal("0.08"), quota.plan.totalPayments)
    }

    @Test
    fun aSingleInstalmentAndMaximumTermAreBothBounded() {
        val single = mortgage("1000000.01", "0.000000000001", 1)
        assertEquals(BigDecimal("1000000.01"), single.baseline.instalments.single().payment)
        val longLoan = mortgage("250000", "2.95", 600)
        assertEquals(600, longLoan.baseline.instalments.size)
        assertThrows(IllegalArgumentException::class.java) { mortgage("125000", "3", 601) }
    }

    private fun checkSchedule(plan: MortgageSchedule, balance: BigDecimal, rate: BigDecimal) {
        var previous = balance
        plan.instalments.forEachIndexed { index, instalment ->
            assertEquals(index + 1, instalment.month)
            assertEquals((previous * rate).divide(BigDecimal("1200"), 2, RoundingMode.HALF_UP), instalment.interest)
            assertTrue(instalment.principal.signum() > 0)
            assertEquals(previous - instalment.principal, instalment.balanceAfter)
            previous = instalment.balanceAfter
        }
        assertEquals(BigDecimal("0.00"), previous)
        assertEquals(balance, plan.instalments.sumOf { it.principal })
        assertEquals(balance + plan.totalInterest, plan.totalPayments)
    }

    private fun mortgage(amount: String, rate: String, months: Int) =
        FrenchMortgage(BigDecimal(amount), BigDecimal(rate), months)
}
