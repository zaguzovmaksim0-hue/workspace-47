package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MortgageRightsTest {
    private val start = LocalDate.of(2020, 1, 31)
    private val loan = MonthlyMortgage(BigDecimal("100000"), start, 240)
    private val referenceDate = start.plusMonths(180)
    private val demand = PaymentDemand(start.plusMonths(150), start.plusMonths(151), warnsFullBalance = true)

    @Test
    fun costsOfTheLoanDeedAreDistinctFromThePurchaseAndExtraCopies() {
        val costs = listOf(
            MortgageCharge(Cost.APPRAISAL, BigDecimal("400"), Payer.BORROWER),
            MortgageCharge(Cost.AJD, BigDecimal("1000"), Payer.BORROWER),
            MortgageCharge(Cost.MORTGAGE_DEED, BigDecimal("720"), Payer.BORROWER),
            MortgageCharge(Cost.REGISTRATION, BigDecimal("400"), Payer.LENDER),
            MortgageCharge(Cost.ADMINISTRATION, BigDecimal("80"), Payer.LENDER),
            MortgageCharge(Cost.BORROWER_COPY, BigDecimal("15"), Payer.BORROWER),
            MortgageCharge(Cost.LENDER_COPY, BigDecimal("15"), Payer.LENDER)
        )
        val report = auditMortgageCosts(costs)
        assertEquals(BigDecimal("415.00"), report.borrowerShare)
        assertEquals(BigDecimal("2215.00"), report.lenderShare)
        assertEquals(BigDecimal("1720.00"), report.chargedToBorrowerInError)
        assertEquals(setOf(Cost.AJD, Cost.MORTGAGE_DEED), report.review)
    }

    @Test
    fun anAppraisalPaidByTheBankIsNotAChargeAgainstTheBorrower() {
        val waived = MortgageCharge(Cost.APPRAISAL, BigDecimal("350"), Payer.LENDER)
        assertTrue(auditMortgageCosts(listOf(waived)).review.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { auditMortgageCosts(List(100_000) { waived }) }
        assertThrows(IllegalArgumentException::class.java) {
            auditMortgageCosts(listOf(waived.copy(amount = BigDecimal("-100"))))
        }
    }

    @Test
    fun feinCalendarDaysIncludeWeekendsAndLeapDayAndDoNotRenewAnExpiredOffer() {
        val delivered = LocalDate.of(2028, 2, 22)
        val valid = LocalDate.of(2028, 3, 15)
        val general = FeinRegime.GENERAL
        val catalan = FeinRegime.CATALAN_CONSUMER
        assertEquals(FeinTiming.TOO_EARLY, general.review(delivered, delivered.plusDays(9), valid))
        assertEquals(FeinTiming.WINDOW_MET, general.review(delivered, LocalDate.of(2028, 3, 3), valid))
        assertEquals(FeinTiming.TOO_EARLY, catalan.review(delivered, delivered.plusDays(13), valid))
        assertEquals(FeinTiming.WINDOW_MET, catalan.review(delivered, LocalDate.of(2028, 3, 7), valid))
        assertEquals(FeinTiming.OFFER_EXPIRED, catalan.review(delivered, valid.plusDays(1), valid))
        assertEquals(FeinTiming.OFFER_TOO_SHORT, general.review(delivered, delivered, delivered.plusDays(9)))
    }

    @Test
    fun firstHalfUsesThreePercentOfGrantedPrincipalOrTwelveUnpaidMonths() {
        val below = review(120, "2999.99", 11)
        assertFalse(below.thresholdMet)
        assertEquals(12, below.monthThreshold)
        assertEquals(BigDecimal("3000.00"), below.amountThreshold)
        assertTrue(review(120, "3000", 1).conditionsIndicated)
        assertTrue(review(120, "2500", 12).conditionsIndicated)
        assertFalse(review(120, "0", 0).conditionsIndicated)
    }

    @Test
    fun secondHalfUsesSevenPercentOrFifteenMonthsNotBoth() {
        assertFalse(review(121, "6999.99", 14).thresholdMet)
        assertTrue(review(121, "7000", 1).conditionsIndicated)
        assertTrue(review(121, "6000", 15).conditionsIndicated)
        assertEquals(15, review(121, "6000", 15).monthThreshold)
        assertEquals(BigDecimal("7000.00"), review(121, "6000", 15).amountThreshold)
    }

    @Test
    fun qualifyingShortfallAloneIsNotAnEnforcementDecision() {
        val arrears = MissedPayments(120, BigDecimal("4000"), 3)
        val tooShort = demand.copy(payThrough = demand.payThrough.minusDays(1))
        assertFalse(loan.review(arrears, referenceDate, null).conditionsIndicated)
        assertFalse(loan.review(arrears, referenceDate, tooShort).conditionsIndicated)
        assertFalse(loan.review(arrears, referenceDate, demand.copy(warnsFullBalance = false)).conditionsIndicated)
        assertFalse(loan.review(arrears, demand.payThrough, demand).conditionsIndicated)
        assertTrue(loan.review(arrears, demand.payThrough.plusDays(1), demand).conditionsIndicated)
        val beforeDefault = PaymentDemand(start.plusMonths(118), start.plusMonths(119), true)
        assertFalse(loan.review(arrears, referenceDate, beforeDefault).conditionsIndicated)
    }

    @Test
    fun theCurePeriodIsACalendarMonthNotThirtyDays() {
        val jan31 = LocalDate.of(2028, 1, 31)
        val feb29 = LocalDate.of(2028, 2, 29)
        val arrears = MissedPayments(90, BigDecimal("5000"), 2)
        val sufficient = PaymentDemand(jan31, feb29, true)
        assertTrue(loan.review(arrears, feb29.plusDays(1), sufficient).conditionsIndicated)
        val short = sufficient.copy(payThrough = feb29.minusDays(1))
        assertFalse(loan.review(arrears, feb29.plusDays(1), short).conditionsIndicated)
    }

    @Test
    fun exactThresholdComparisonDoesNotRoundDownRequiredArrears() {
        val odd = MonthlyMortgage(BigDecimal("100000.01"), start, 241)
        val payments = MissedPayments(120, BigDecimal("3000"), 1)
        assertFalse(odd.review(payments, referenceDate, demand).thresholdMet)
        assertTrue(odd.review(payments.copy(overdue = BigDecimal("3000.01")), referenceDate, demand).thresholdMet)
        assertFalse(odd.review(payments.copy(firstUnpaid = 121), referenceDate, demand).thresholdMet)
    }

    @Test
    fun malformedUnpaidPeriodsAndClaimsFromTheFutureAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { review(0, "500", 1) }
        assertThrows(IllegalArgumentException::class.java) { review(181, "500", 1) }
        assertThrows(IllegalArgumentException::class.java) { review(180, "500", 2) }
        assertThrows(IllegalArgumentException::class.java) { review(121, "0", 15) }
        assertThrows(IllegalArgumentException::class.java) { review(120, "-1", 0) }
    }

    @Test
    fun seededThresholdsUseTheFirstUnpaidPeriodNotTheReviewDay() {
        val random = Random(2458)
        repeat(250) {
            val period = random.nextInt(1, 150)
            val unpaid = random.nextInt(0, 24)
            val amount = random.nextInt(1, 10000)
            val result = review(period, amount.toString(), unpaid)
            val expected = if (period <= 120) amount >= 3000 || unpaid >= 12 else amount >= 7000 || unpaid >= 15
            assertEquals(expected, result.thresholdMet)
            assertEquals(expected, result.conditionsIndicated)
        }
    }

    @Test
    fun centsAndNoticeBoundariesDoNotTriggerEarly() {
        val odd = MonthlyMortgage(BigDecimal("100000.01"), start, 240)
        val overdue = MissedPayments(120, BigDecimal("3000"), 0)
        assertEquals(BigDecimal("3000.01"), odd.review(overdue, referenceDate, demand).amountThreshold)
        val future = demand.copy(receivedOn = referenceDate.plusDays(1), payThrough = referenceDate.plusMonths(2))
        assertFalse(loan.review(overdue, referenceDate, future).conditionsIndicated)
    }

    @Test
    fun aDebtAlreadyDueCannotBeAccelerated() {
        val missed = MissedPayments(100, BigDecimal("8000"), 10)
        val maturity = start.plusMonths(240)
        val before = loan.review(missed, maturity.minusDays(1), demand)
        assertTrue(before.conditionsIndicated)
        val expired = loan.review(missed, maturity, demand)
        assertTrue(expired.alreadyMatured)
        assertFalse(expired.conditionsIndicated)
    }

    private fun review(period: Int, amount: String, unpaidMonths: Int) =
        loan.review(MissedPayments(period, BigDecimal(amount), unpaidMonths), referenceDate, demand)
}
