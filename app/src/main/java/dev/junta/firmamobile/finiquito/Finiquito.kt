package dev.junta.firmamobile.finiquito

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Projects ordinary statutory gross amounts, not a payslip or a determination of legal entitlement.
 * Assumes uninterrupted service, no amounts already received against the award, no enhanced convenio
 * indemnity, no reinstatement and no special regimes. Review any notice flagged separately.
 */
internal object Finiquito {
    fun estimate(
        job: Employment,
        exit: Exit,
        accrued: AccruedPay,
        evidence: TaxEvidence = TaxEvidence(),
        courtCalendar: CourtCalendar? = null,
    ): SettlementEstimate {
        val compensation = Severance.calculate(job, exit)
        val challenge = when {
            exit == Exit.Resignation -> Challenge.NotApplicable
            courtCalendar == null -> Challenge.CalendarNeeded
            else -> courtCalendar.initialDeadline(job)
        }
        return SettlementEstimate(
            accrued,
            Severance.notice(job, exit),
            compensation,
            evidence.assess(job.lastDay, compensation),
            challenge,
        )
    }
}

internal class SettlementEstimate(
    val accrued: AccruedPay,
    val notice: Notice,
    val compensation: Compensation,
    val exemption: Exemption,
    val challenge: Challenge,
) {
    val grossSettlement = accrued.gross + notice.gross
    val grossTotal = grossSettlement + compensation.gross
}

internal sealed interface Exemption {
    data class Estimate(val amount: BigDecimal) : Exemption
    data object HistoricalReview : Exemption
    data object CheckEffectiveSeparation : Exemption
    data object CheckRecognition : Exemption
    data object Excluded : Exemption
}

internal enum class Recognition {
    UNVERIFIED,
    PRIVATE_DEAL_ONLY,
    MANDATORY_OBJECTIVE,
    CONCILIATION_OR_JUDGMENT,
}

/**
 * IRPF art. 7.e (BOE-A-2006-20764), RIRPF art. 1; AEAT Manual Renta 2025, cap. 2.
 * Confirm genuine separation, including review of return to the same/linked employer within three
 * years. Only the calculated statutory dismissal award is considered. No estimate for pre-cap cases.
 */
internal class TaxEvidence(
    private val effectiveSeparationConfirmed: Boolean = false,
    private val recognition: Recognition = Recognition.UNVERIFIED,
) {
    fun assess(end: LocalDate, award: Compensation): Exemption = when {
        award is Compensation.FixedTerm || award == Compensation.None -> Exemption.Excluded
        end < capStart -> Exemption.HistoricalReview
        recognition == Recognition.PRIVATE_DEAL_ONLY -> Exemption.Excluded
        !effectiveSeparationConfirmed -> Exemption.CheckEffectiveSeparation
        recognition == Recognition.CONCILIATION_OR_JUDGMENT -> estimate(award)
        award is Compensation.Objective && recognition == Recognition.MANDATORY_OBJECTIVE -> estimate(award)
        else -> Exemption.CheckRecognition
    }

    private fun estimate(award: Compensation) = Exemption.Estimate(minOf(award.gross, cap))

    private companion object {
        val capStart: LocalDate = LocalDate.parse("2014-08-01")
        val cap = BigDecimal("180000.00")
    }
}
