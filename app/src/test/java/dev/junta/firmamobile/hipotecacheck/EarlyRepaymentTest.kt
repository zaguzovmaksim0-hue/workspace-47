package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyRepaymentTest {
    private val start = LocalDate.of(2025, 1, 31)
    private val variableThree = FeeClause.VariableThreeYears
    private val variableFive = FeeClause.VariableFiveYears
    private val conversion = FeeClause.SwitchToFixed

    @Test
    fun variableOptionsAreMutuallyExclusiveAndExpireOnAnniversary() {
        val third = start.plusYears(3)
        assertEquals("25.00", cap(variableThree, third.minusDays(1)))
        assertEquals("0.00", cap(variableThree, third))
        assertEquals("15.00", cap(variableFive, third))
        assertEquals("15.00", cap(variableFive, start.plusYears(5).minusDays(1)))
        assertEquals("0.00", cap(variableFive, start.plusYears(5)))
    }

    @Test
    fun fixedRateClockCanStartAfterTheOriginalLoan() {
        val fixed = FeeClause.Fixed(start.plusYears(2))
        assertEquals("200.00", cap(fixed, start.plusYears(10)))
        assertEquals("200.00", cap(fixed, start.plusYears(12).minusDays(1)))
        assertEquals("150.00", cap(fixed, start.plusYears(12)))
        assertThrows(IllegalArgumentException::class.java) { cap(fixed, start) }
        assertThrows(IllegalArgumentException::class.java) { cap(FeeClause.Fixed(start.minusDays(1)), start) }
    }

    @Test
    fun conversionsUseOriginalDateAndRequireActualCapitalRepayment() {
        val mixed = FeeClause.SwitchToMixed(36)
        assertEquals("5.00", cap(conversion, start.plusYears(2)))
        assertEquals("5.00", cap(mixed, start.plusYears(2)))
        assertEquals("0.00", cap(mixed, start.plusYears(3)))
        assertThrows(IllegalArgumentException::class.java) { FeeClause.SwitchToMixed(35) }
        val novation = repayment().copy(prepaid = BigDecimal.ZERO)
        assertEquals(BigDecimal("0.00"), terms(conversion).audit(novation).maximumFee)
    }

    @Test
    fun suspensionCoversVariableLoansAndSwitchesButNotFixedLoans() {
        val loan = LocalDate.of(2022, 1, 1)
        val suspension = LocalDate.of(2022, 11, 24)
        val end = LocalDate.of(2024, 12, 31)
        assertEquals("15.00", cap(conversion, suspension.minusDays(1), loan))
        assertEquals("25.00", cap(variableThree, suspension.minusDays(1), loan))
        for (clause in listOf(variableThree, variableFive, conversion)) {
            assertEquals("0.00", cap(clause, suspension, loan))
            assertEquals("0.00", cap(clause, end, loan))
        }
        assertEquals("200.00", cap(FeeClause.Fixed(loan), suspension, loan))
        assertEquals("15.00", cap(variableFive, end.plusDays(1), loan))
        assertEquals("5.00", cap(conversion, end.plusDays(1), loan.plusYears(1)))
    }

    @Test
    fun previousRegimeIsNotAppliedToAnOrdinaryOldMortgage() {
        val legacy = LocalDate.of(2018, 3, 15)
        val effective = LocalDate.of(2019, 6, 16)
        assertThrows(IllegalArgumentException::class.java) { cap(variableThree, effective, legacy) }
        assertThrows(IllegalArgumentException::class.java) { cap(conversion, effective.minusDays(1), legacy) }
        assertEquals("15.00", cap(conversion, effective, legacy))
        assertEquals("0.00", cap(conversion, start, legacy))
    }

    @Test
    fun actualLossIsProportionalToTheAmountPaidOffAndNeverAnAutomaticCharge() {
        val repayment = repayment().copy(marketPresentValue = BigDecimal("100070"), chargedFee = BigDecimal("12"))
        val audit = terms(variableThree).audit(repayment)
        assertEquals(BigDecimal("7.00"), audit.proportionalLoss)
        assertEquals(BigDecimal("7.00"), audit.maximumFee)
        assertEquals(BigDecimal("5.00"), audit.excess)
        assertEquals(FeeFinding.ABOVE_LIMIT, audit.finding)
        val noLoss = terms(variableThree).audit(repayment.copy(marketPresentValue = BigDecimal("99800")))
        assertEquals(BigDecimal("0.00"), noLoss.maximumFee)
        assertEquals(BigDecimal("4.00"), terms(variableThree, "4").audit(repayment).maximumFee)
        assertEquals(BigDecimal("0.00"), terms(variableThree, "0").audit(repayment).maximumFee)
    }

    @Test
    fun unknownMarketValueDoesNotValidateAChargeButStillDetectsCertainExcess() {
        val input = repayment().copy(marketPresentValue = null, chargedFee = BigDecimal("25.00"))
        val uncertain = terms(variableThree).audit(input)
        assertNull(uncertain.maximumFee)
        assertNull(uncertain.proportionalLoss)
        assertEquals(FeeFinding.LOSS_EVIDENCE_REQUIRED, uncertain.finding)
        val above = terms(variableThree).audit(input.copy(chargedFee = BigDecimal("25.01")))
        assertEquals(FeeFinding.ABOVE_LIMIT, above.finding)
        assertEquals(BigDecimal("0.01"), above.excess)
        assertEquals(BigDecimal("0.00"), terms(conversion, "0").audit(input).maximumFee)
    }

    @Test
    fun feesCannotExceedAnyOfTheThreeLimits() {
        val random = Random(2358)
        repeat(150) {
            val prepaid = BigDecimal.valueOf(random.nextLong(1, 10_000_001), 2)
            val market = BigDecimal.valueOf(random.nextLong(9_999_000, 10_040_000), 2)
            val pact = BigDecimal.valueOf(random.nextLong(0, 40_000), 2)
            val input = repayment().copy(prepaid = prepaid, marketPresentValue = market)
            val audit = terms(variableThree, pact.toPlainString()).audit(input)
            val maximum = requireNotNull(audit.maximumFee)
            assertTrue(maximum.signum() >= 0)
            assertTrue(maximum <= pact)
            assertTrue(maximum <= requireNotNull(audit.proportionalLoss))
            assertTrue(maximum <= audit.percentageCeiling)
            assertEquals(FeeFinding.WITHIN_LIMIT, audit.finding)
        }
    }

    @Test
    fun invalidTermsAndRepaymentAreRejected() {
        val terms = terms(variableThree)
        assertThrows(IllegalArgumentException::class.java) { terms.audit(repayment().copy(prepaid = BigDecimal("-1"))) }
        assertThrows(IllegalArgumentException::class.java) {
            terms.audit(repayment().copy(prepaid = BigDecimal("100000.01")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            terms.audit(repayment().copy(paidOn = start.minusDays(1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            terms.audit(repayment().copy(outstanding = BigDecimal.ZERO))
        }
    }

    @Test
    fun noEarlyMixedConversionAndNoInventedChargeOnLeapYearBoundary() {
        val oldStart = LocalDate.of(2021, 1, 30)
        val mixed = FeeClause.SwitchToMixed(36)
        assertThrows(IllegalArgumentException::class.java) {
            cap(mixed, LocalDate.of(2023, 12, 28), oldStart)
        }
        assertEquals("0.00", cap(mixed, LocalDate.of(2023, 12, 29), oldStart))
        val leap = LocalDate.of(2024, 2, 29)
        assertEquals("25.00", cap(variableThree, LocalDate.of(2027, 2, 27), leap))
        assertEquals("0.00", cap(variableThree, LocalDate.of(2027, 2, 28), leap))
    }

    private fun terms(clause: FeeClause, fee: String = "1000") = EarlyRepaymentTerms(start, clause, BigDecimal(fee))

    private fun repayment() = Repayment(
        start.plusMonths(1),
        BigDecimal("100000"),
        BigDecimal("10000"),
        BigDecimal("110000"),
        BigDecimal.ZERO
    )

    private fun cap(clause: FeeClause, on: LocalDate, signed: LocalDate = start) =
        EarlyRepaymentTerms(signed, clause, BigDecimal("1000"))
            .audit(repayment().copy(paidOn = on)).maximumFee?.toPlainString()
}
