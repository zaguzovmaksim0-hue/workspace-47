package dev.junta.firmamobile.dgt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

enum class DgtRate(val percent: Int) {
    EXECUTIVE(EXECUTIVE_PERCENT), REDUCED(REDUCED_PERCENT), ORDINARY(ORDINARY_PERCENT),
}

sealed interface DgtCollection {
    /** No definitive rate yet. Null deadline = no order served by the assessment date. */
    data class Pending(val orderDeadline: DgtDeadline?) : DgtCollection

    /** Breakdown against the original outstanding principal, NOT a new invoice or remaining balance. */
    data class Charge(
        val rate: DgtRate,
        val surcharge: BigDecimal,
        val subtotalBeforeInterestAndCosts: BigDecimal,
    ) : DgtCollection {
        val interestMayApply: Boolean get() = rate == DgtRate.ORDINARY
    }
}

/**
 * Ordinary Spanish LGT collection only (RDL 6/2015 art. 110.2). Require verified executive entry;
 * do NOT infer it from a complaint, a discount deadline, a reminder or mere elapsed time.
 *
 * With VERIFIED_UNINTERRUPTED, null service means confirmed not served, and null settlement means
 * confirmed not settled IN FULL through asOf. Partial credits are not settlement. If any record or
 * applicable rule is unclear, including a suspension, use INCOMPLETE or INTERRUPTED_OR_SPECIAL.
 *
 * https://www.boe.es/buscar/act.php?id=BOE-A-2003-23186#a28 (arts. 28, 62.5, 161)
 * https://sede.agenciatributaria.gob.es/Sede/deudas-apremios-embargos-subastas/apremios/tipos-recargos.html
 */
data class DgtEnforcement(
    val outstandingAtStart: BigDecimal,
    val executiveFrom: LocalDate?,
    val orderServedOn: LocalDate?,
    val principalSettledOn: LocalDate?,
    val reducedSurchargeSettledOn: LocalDate?,
    val history: DgtHistory,
) {
    private val principal = outstandingAtStart.validPrincipal()

    fun assess(asOf: LocalDate, calendar: DgtCalendar): DgtEstimate<DgtCollection> {
        val issue = checkRecord(asOf)
        return when {
            issue != null -> DgtEstimate.Unknown(issue)
            principalSettledOn != null && (orderServedOn == null || principalSettledOn < orderServedOn) ->
                charge(DgtRate.EXECUTIVE)
            orderServedOn == null -> DgtEstimate.Calculated(DgtCollection.Pending(null))
            else -> DgtPeriod.APREMIO.deadline(orderServedOn, asOf, calendar).withDates { afterService(it, asOf) }
        }
    }

    private fun checkRecord(asOf: LocalDate): DgtIssue? {
        val dates = listOfNotNull(orderServedOn, principalSettledOn, reducedSurchargeSettledOn)
        return when {
            history != DgtHistory.VERIFIED_UNINTERRUPTED -> DgtIssue.CHECK_HISTORY
            executiveFrom == null -> DgtIssue.EVENT_REQUIRED
            !executiveFrom.supportedThrough(asOf) -> DgtIssue.CHECK_DATES
            dates.any { it < executiveFrom || it > asOf } -> DgtIssue.CHECK_DATES
            orderServedOn != null && principalSettledOn == orderServedOn -> DgtIssue.SAME_DAY_ORDER_UNKNOWN
            invalidReducedPayment() -> DgtIssue.CONFLICTING_RECORD
            else -> null
        }
    }

    private fun invalidReducedPayment(): Boolean = reducedSurchargeSettledOn != null && (
        orderServedOn == null || reducedSurchargeSettledOn < orderServedOn ||
            (principalSettledOn != null && principalSettledOn < orderServedOn)
        )

    private fun afterService(period: DgtDeadline, asOf: LocalDate): DgtEstimate<DgtCollection> {
        val fullDebt = principalSettledOn != null && principalSettledOn <= period.lastDay
        val fullExtra = reducedSurchargeSettledOn != null && reducedSurchargeSettledOn <= period.lastDay
        return when {
            fullDebt && fullExtra -> charge(DgtRate.REDUCED)
            asOf > period.lastDay -> charge(DgtRate.ORDINARY)
            else -> DgtEstimate.Calculated(DgtCollection.Pending(period))
        }
    }

    private fun charge(rate: DgtRate): DgtEstimate.Calculated<DgtCollection.Charge> {
        val fraction = BigDecimal.valueOf(rate.percent.toLong(), PERCENT_SCALE)
        val extra = principal.multiply(fraction).setScale(CENTS, RoundingMode.HALF_UP)
        return DgtEstimate.Calculated(DgtCollection.Charge(rate, extra, principal.add(extra)))
    }
}

private const val PERCENT_SCALE = 2
private const val EXECUTIVE_PERCENT = 5
private const val REDUCED_PERCENT = 10
private const val ORDINARY_PERCENT = 20
