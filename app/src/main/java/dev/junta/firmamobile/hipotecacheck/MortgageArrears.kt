package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.time.LocalDate

private const val FIRST_HALF_MONTHS = 12
private const val SECOND_HALF_MONTHS = 15

/** firstUnpaid is one-based. Count equivalent missed monthly payments, not calendar time in default. */
internal data class MissedPayments(val firstUnpaid: Int, val overdue: BigDecimal, val monthlyEquivalents: Int)

internal data class PaymentDemand(val receivedOn: LocalDate, val payThrough: LocalDate, val warnsFullBalance: Boolean)

internal data class ArrearsAudit(
    val amountThreshold: BigDecimal,
    val monthThreshold: Int,
    val thresholdMet: Boolean,
    val noticeAndCurePeriodMet: Boolean,
    val alreadyMatured: Boolean
) {
    val conditionsIndicated: Boolean get() = thresholdMet && noticeAndCurePeriodMet && !alreadyMatured
}

/**
 * LCCI art. 24 preliminary screen for a qualifying residential loan, not a legal determination.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2019-3814#ar-24
 * Assumes monthly periods from drawdown, no deferrals. Caller checks transitional scope and provides
 * overdue principal/interest still due as of the review, excluding fees. No enforcement is initiated.
 */
internal class MonthlyMortgage(granted: BigDecimal, private val started: LocalDate, private val months: Int) {
    private val capital = granted.checkedEuros()

    init {
        require(capital.signum() > 0 && months in 1..MAX_MORTGAGE_MONTHS)
    }

    fun review(missed: MissedPayments, asOf: LocalDate, notice: PaymentDemand?): ArrearsAudit {
        require(missed.firstUnpaid in 1..months)
        val firstDue = started.plusMonths(missed.firstUnpaid.toLong())
        require(firstDue <= asOf)
        val overdue = missed.overdue.checkedEuros()
        val available = months - missed.firstUnpaid + 1
        require(missed.monthlyEquivalents in 0..available)
        require(overdue.signum() > 0 || missed.monthlyEquivalents == 0)
        val lastDue = started.plusMonths(missed.firstUnpaid.toLong() + missed.monthlyEquivalents - 1)
        require(lastDue <= asOf)

        val inFirstHalf = missed.firstUnpaid <= months / 2
        val monthsRequired = if (inFirstHalf) FIRST_HALF_MONTHS else SECOND_HALF_MONTHS
        val amountRequired = capital * if (inFirstHalf) BigDecimal("0.03") else BigDecimal("0.07")
        val thresholdMet = overdue >= amountRequired || missed.monthlyEquivalents >= monthsRequired
        return ArrearsAudit(
            firstCentReaching(amountRequired),
            monthsRequired,
            thresholdMet,
            sufficientNotice(notice, firstDue, asOf),
            asOf >= started.plusMonths(months.toLong())
        )
    }

    private fun sufficientNotice(notice: PaymentDemand?, due: LocalDate, asOf: LocalDate): Boolean =
        notice != null && notice.warnsFullBalance && notice.receivedOn >= due &&
            notice.payThrough >= notice.receivedOn.plusMonths(1) && asOf > notice.payThrough

    private fun firstCentReaching(limit: BigDecimal): BigDecimal {
        val rounded = limit.euros()
        return if (rounded < limit) rounded + BigDecimal("0.01") else rounded
    }
}
