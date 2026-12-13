package dev.junta.firmamobile.finiquito

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FiniquitoTest {
    private val nothingDue = AccruedPay(BigDecimal.ZERO)
    private val service = Employment(LocalDate.parse("2025-01-01"), LocalDate.parse("2025-12-31"), BigDecimal("36500"))

    @Test
    fun resignationKeepsUnpaidSalaryVacationAndTwoProportionalExtrasOnly() {
        val extras = mutableListOf(
            ExtraPay(BigDecimal("1200"), accruedUnits = 3, totalUnits = 6),
            ExtraPay(BigDecimal("1500"), accruedUnits = 1, totalUnits = 12),
        )
        val pay = AccruedPay(BigDecimal("574.95"), BigDecimal("2.5"), BigDecimal("80.502"), extras)
        extras.clear()
        val result = Finiquito.estimate(service, Exit.Resignation, pay)
        assertEquals(BigDecimal("201.26"), result.accrued.vacation)
        assertEquals(BigDecimal("725.00"), result.accrued.extras)
        assertEquals(BigDecimal("1501.21"), result.grossSettlement)
        assertEquals(result.grossSettlement, result.grossTotal)
        assertEquals(Compensation.None, result.compensation)
        assertEquals(Notice.CheckResignationTerms, result.notice)
        assertEquals(Challenge.NotApplicable, result.challenge)
    }

    @Test
    fun objectiveNoticePaysOnlyShortfallAndNeverCountsAsExemptSeverance() {
        val unpaid = AccruedPay(BigDecimal("370"))
        for (days in listOf(0, 4, 14, 15, 20)) {
            val result = Finiquito.estimate(service, Exit.Objective(days), unpaid, objectiveProof)
            val missing = maxOf(15 - days, 0)
            assertEquals(missing, (result.notice as Notice.Objective).missingDays)
            val expected = BigDecimal("370.00") + BigDecimal("100.00") * missing.toBigDecimal()
            assertEquals(expected, result.grossSettlement)
            assertEquals(BigDecimal("2000.00"), result.compensation.gross)
            assertEquals(BigDecimal("2000.00"), (result.exemption as Exemption.Estimate).amount)
            assertEquals(result.grossSettlement + result.compensation.gross, result.grossTotal)
        }
    }

    @Test
    fun noHolidayPayWithoutAnExplicitHolidayRateAndNoExtraPayBeyondAccruedShare() {
        invalid { AccruedPay(BigDecimal.ZERO, BigDecimal.ONE) }
        invalid { AccruedPay(BigDecimal("-0.01")) }
        invalid { AccruedPay(BigDecimal.ZERO, BigDecimal("-0.5"), BigDecimal.TEN) }
        invalid { ExtraPay(BigDecimal.TEN, 181, 180) }
        invalid { ExtraPay(BigDecimal.TEN, 0, 0) }
        invalid { ExtraPay(BigDecimal.TEN, -1, 3) }
        invalid { ExtraPay(BigDecimal.TEN, Int.MAX_VALUE, Int.MAX_VALUE) }
        invalid { AccruedPay(BigDecimal.ZERO, extrasDue = List(100) { ExtraPay(BigDecimal.TEN, 1, 2) }) }
        assertEquals(BigDecimal("0.01"), ExtraPay(BigDecimal("0.01"), 1, 2).due)
    }

    @Test
    fun noLifetimeOrMoneyOverflowAndNoNegativeNotice() {
        invalid { Employment(service.lastDay, service.firstDay, BigDecimal.TEN) }
        invalid { Employment(LocalDate.MIN, LocalDate.MAX, BigDecimal.ONE) }
        invalid { Employment(LocalDate.MAX, LocalDate.MAX, BigDecimal.ONE) }
        invalid { Employment(service.firstDay, service.lastDay, BigDecimal.ZERO) }
        invalid { Employment(service.firstDay, service.lastDay, BigDecimal("1E+2147483647")) }
        invalid { AccruedPay(BigDecimal("1E-2147483647")) }
        invalid { Exit.Objective(-1) }
        invalid { service.salaryFor(BigDecimal.ONE, BigDecimal.ZERO) }
    }

    @Test
    fun noAutomaticIrpfExemptionForPrivateDealsMissingProofOrFixedTermExpiry() {
        val noEvidence = Finiquito.estimate(service, Exit.Unfair, nothingDue)
        assertEquals(Exemption.CheckEffectiveSeparation, noEvidence.exemption)
        val wrongBasis = Finiquito.estimate(service, Exit.Unfair, nothingDue, objectiveProof)
        assertEquals(Exemption.CheckRecognition, wrongBasis.exemption)
        val fixed = Finiquito.estimate(service, Exit.FixedTerm(Term.ORDINARY), nothingDue, objectiveProof)
        assertEquals(Exemption.Excluded, fixed.exemption)
        val privateDeal = TaxEvidence(true, Recognition.PRIVATE_DEAL_ONLY)
        assertEquals(Exemption.Excluded, Finiquito.estimate(service, Exit.Unfair, nothingDue, privateDeal).exemption)
    }

    @Test
    fun irpfCapAppliesToDocumentedSeveranceOnlyNotGrossSettlement() {
        val longJob = Employment(LocalDate.parse("1996-02-12"), service.lastDay, BigDecimal("365000"))
        val pay = AccruedPay(BigDecimal("2200"))
        val evidence = TaxEvidence(true, Recognition.CONCILIATION_OR_JUDGMENT)
        val result = Finiquito.estimate(longJob, Exit.Unfair, pay, evidence)
        assertEquals(BigDecimal("722200.00"), result.grossTotal)
        assertEquals(BigDecimal("180000.00"), (result.exemption as Exemption.Estimate).amount)
        val earlier = Employment(longJob.firstDay, LocalDate.parse("2014-07-31"), BigDecimal("365000"))
        val old = Finiquito.estimate(earlier, Exit.Unfair, pay, evidence)
        assertEquals(Exemption.HistoricalReview, old.exemption)
    }

    @Test
    fun proofOfRecognitionDoesNotReplaceAnEffectiveSeparation() {
        val uncertain = TaxEvidence(false, Recognition.CONCILIATION_OR_JUDGMENT)
        val result = Finiquito.estimate(service, Exit.Unfair, nothingDue, uncertain)
        assertEquals(Exemption.CheckEffectiveSeparation, result.exemption)
        assertEquals(BigDecimal("3300.00"), result.grossTotal)
        val noRuling = TaxEvidence(true, Recognition.UNVERIFIED)
        val unchecked = Finiquito.estimate(service, Exit.Unfair, nothingDue, noRuling)
        assertEquals(Exemption.CheckRecognition, unchecked.exemption)
    }

    private fun invalid(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }

    private val objectiveProof = TaxEvidence(true, Recognition.MANDATORY_OBJECTIVE)
}
