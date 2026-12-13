package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.time.LocalDate

private const val MAX_CHARGES = 128
private const val LCCI_DAYS = 10L
private const val CATALAN_CONSUMER_DAYS = 14L

internal enum class Payer { BORROWER, LENDER }

/**
 * Mortgage origination only, not a property purchase or cancellation.
 * LCCI art. 14.1.e; mortgage deed AJD where payable: RDL 1/1993 art. 29.
 * https://www.boe.es/buscar/act.php?id=BOE-A-1993-25359#a29
 */
internal enum class Cost(val assignedTo: Payer) {
    APPRAISAL(Payer.BORROWER),
    ADMINISTRATION(Payer.LENDER),
    MORTGAGE_DEED(Payer.LENDER),
    REGISTRATION(Payer.LENDER),
    AJD(Payer.LENDER),
    BORROWER_COPY(Payer.BORROWER),
    LENDER_COPY(Payer.LENDER)
}

internal data class MortgageCharge(val cost: Cost, val amount: BigDecimal, val paidBy: Payer)

internal data class CostAudit(
    val borrowerShare: BigDecimal,
    val lenderShare: BigDecimal,
    val chargedToBorrowerInError: BigDecimal,
    val review: Set<Cost>
)

internal fun auditMortgageCosts(charges: List<MortgageCharge>): CostAudit {
    require(charges.size <= MAX_CHARGES)
    var borrower = ZERO_EUROS
    var lender = ZERO_EUROS
    var disputed = ZERO_EUROS
    val review = mutableSetOf<Cost>()
    for (charge in charges) {
        val amount = charge.amount.checkedEuros()
        if (charge.cost.assignedTo == Payer.BORROWER) {
            borrower += amount
        } else {
            lender += amount
            if (amount.signum() > 0 && charge.paidBy == Payer.BORROWER) {
                disputed += amount
                review.add(charge.cost)
            }
        }
    }
    return CostAudit(borrower, lender, disputed, review.toSet())
}

internal enum class FeinTiming { OFFER_TOO_SHORT, OFFER_EXPIRED, TOO_EARLY, WINDOW_MET }

/**
 * Calendar-day screen, not notarial clearance. Count from receipt of the complete current package.
 * LCCI art. 14.1; Catalan consumer information only where art. 262-4.1 applies:
 * https://www.boe.es/buscar/act.php?id=BOE-A-2010-13115#a2624
 */
internal enum class FeinRegime(val minimumDays: Long) {
    GENERAL(LCCI_DAYS),
    CATALAN_CONSUMER(CATALAN_CONSUMER_DAYS);

    fun review(deliveredOn: LocalDate, signingOn: LocalDate, validThrough: LocalDate): FeinTiming {
        val earliest = deliveredOn.plusDays(minimumDays)
        return when {
            validThrough < earliest -> FeinTiming.OFFER_TOO_SHORT
            signingOn > validThrough -> FeinTiming.OFFER_EXPIRED
            signingOn < earliest -> FeinTiming.TOO_EARLY
            else -> FeinTiming.WINDOW_MET
        }
    }
}
