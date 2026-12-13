package dev.junta.firmamobile.dgt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

enum class DgtSeverity { MINOR, SERIOUS, VERY_SERIOUS }

/** Face amount BEFORE reductions. Supply the exact lowercase article 77 letter for very serious cases. */
class DgtFine(amount: BigDecimal, val severity: DgtSeverity, val article77: String? = null) {
    val amount = amount.validPrincipal()

    init {
        require(article77 == null || severity == DgtSeverity.VERY_SERIOUS)
    }

    // RDL 6/2015 art. 93.2. A missing or unrecognized letter must not silently earn the discount.
    internal val allowsReduction: Boolean?
        get() = when {
            severity != DgtSeverity.VERY_SERIOUS -> true
            article77 !in VALID_CLAUSES -> null
            else -> article77 !in EXCLUDED_CLAUSES
        }
}

enum class DgtChoice { UNDECIDED, ALLEGATIONS_FILED, REDUCED_PAYMENT_ACCEPTED, UNKNOWN }
enum class NoticePath {
    REDUCTION_OR_ALLEGATIONS, ALLEGATIONS_WITHOUT_DISCOUNT, ORDINARY_PROCEDURE,
    PAID_ALLEGATIONS_WAIVED, CHECK_RESOLUTION,
}

data class NoticePlan(val deadline: DgtDeadline, val path: NoticePath, val reducedPayment: BigDecimal?)

/**
 * DGT complaints only, after driver responsibility is established. Choice is the confirmed record
 * through asOf, not a payment attempt. Payment at service also qualifies. The abbreviated route
 * waives administrative allegations, not judicial review. The end of this window is NOT finality
 * or an automatic surcharge: art. 95.4 depends on service, gravity and points.
 * https://sede.dgt.gob.es/es/multas/pago-de-multas/ (RDL 6/2015 arts. 93–95)
 */
fun assessDgtNotice(
    fine: DgtFine,
    servedOn: LocalDate?,
    asOf: LocalDate,
    choice: DgtChoice,
    calendar: DgtCalendar,
): DgtEstimate<NoticePlan> =
    DgtPeriod.RESPONSE.deadline(servedOn, asOf, calendar).withDates { fine.resolve(it, asOf, choice) }

private fun DgtFine.resolve(deadline: DgtDeadline, asOf: LocalDate, choice: DgtChoice): DgtEstimate<NoticePlan> {
    val eligible = allowsReduction ?: return DgtEstimate.Unknown(DgtIssue.CHECK_OFFENCE)
    fun plan(path: NoticePath, payment: BigDecimal? = null) =
        DgtEstimate.Calculated(NoticePlan(deadline, path, payment))

    return when {
        choice == DgtChoice.UNKNOWN -> DgtEstimate.Unknown(DgtIssue.CHECK_HISTORY)
        choice == DgtChoice.ALLEGATIONS_FILED -> plan(NoticePath.ORDINARY_PROCEDURE)
        choice == DgtChoice.REDUCED_PAYMENT_ACCEPTED && !eligible -> DgtEstimate.Unknown(DgtIssue.CONFLICTING_RECORD)
        choice == DgtChoice.REDUCED_PAYMENT_ACCEPTED -> plan(NoticePath.PAID_ALLEGATIONS_WAIVED)
        asOf > deadline.lastDay -> plan(NoticePath.CHECK_RESOLUTION)
        !eligible -> plan(NoticePath.ALLEGATIONS_WITHOUT_DISCOUNT)
        else -> plan(NoticePath.REDUCTION_OR_ALLEGATIONS, amount.divide(TWO, CENTS, RoundingMode.HALF_UP))
    }
}

enum class DriverDuty { VOLUNTARY, MANDATORY_OUTSTANDING, FULFILLED, UNKNOWN }
data class DriverWindow(val deadline: DgtDeadline, val potentialFine: DgtFine?)

/**
 * Art. 93.1, no roadside stop. MANDATORY_OUTSTANDING means a duly served mandatory requirement
 * on the owner or lessee, verified unmet through asOf. Never infer it merely from an unpaid fine.
 * Arts. 77.j and 80.2.b: potential separate sanction, not an addition to the original balance.
 * https://sede.dgt.gob.es/es/multas/identificacion-del-conductor-de-tu-vehiculo/
 */
fun assessDriverRequest(
    original: DgtFine,
    requestedOn: LocalDate?,
    asOf: LocalDate,
    duty: DriverDuty,
    calendar: DgtCalendar,
): DgtEstimate<DriverWindow> = DgtPeriod.RESPONSE.deadline(requestedOn, asOf, calendar).withDates { deadline ->
    val factor = if (original.severity == DgtSeverity.MINOR) TWO else THREE
    val exposure = original.amount.multiply(factor)
    when {
        duty == DriverDuty.UNKNOWN -> DgtEstimate.Unknown(DgtIssue.CHECK_HISTORY)
        duty != DriverDuty.MANDATORY_OUTSTANDING || asOf <= deadline.lastDay ->
            DgtEstimate.Calculated(DriverWindow(deadline, null))
        exposure.precision() > MAX_PRECISION || original.article77 == "j" || original.allowsReduction == null ->
            DgtEstimate.Unknown(DgtIssue.CHECK_OFFENCE)
        else -> DgtEstimate.Calculated(DriverWindow(deadline, DgtFine(exposure, DgtSeverity.VERY_SERIOUS, "j")))
    }
}

internal fun BigDecimal.validPrincipal(): BigDecimal {
    require(signum() > 0 && scale() in 0..CENTS && precision() <= MAX_PRECISION)
    return setScale(CENTS).also { require(it.precision() <= MAX_PRECISION) }
}

internal const val CENTS = 2
private const val MAX_PRECISION = 10
private val TWO = BigDecimal("2")
private val THREE = BigDecimal("3")
private val VALID_CLAUSES = ('a'..'x').map { it.toString() }.toSet() + setOf("ñ", "ll")
private val EXCLUDED_CLAUSES = setOf("h", "j", "n", "ñ", "o", "p", "q", "r", "s", "t")
