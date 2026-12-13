package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import java.time.YearMonth

/** Group 8–11 may also have an explicit monthly indicator. Do not infer the mode from the group. */
internal enum class PayMode { MONTHLY, DAILY, OTHER_OR_UNKNOWN }

/**
 * Orden PJC/297/2026 art. 33. Use TEMPORARY_REDUCED_RATE only for a confirmed 1.55% category
 * (e.g. a substitution contract). Training with fixed fees or exemptions is outside this model.
 */
internal enum class Contract { INDEFINITE, TEMPORARY, TEMPORARY_REDUCED_RATE, OTHER_OR_UNKNOWN }

/** Actual ordinary + complementary hours, and separately the hours attributable to force majeure. */
internal data class PartTime(val hours: BigDecimal, val forceMajeureHours: BigDecimal = BigDecimal.ZERO)

/**
 * One complete, uninterrupted month of ordinary paid work for one employer in Régimen General.
 * Use OTHER_OR_UNKNOWN for a partial month, multiple jobs, special regimes (including hogar), leave,
 * reduced/exempt contributions or any unconfirmed assumptions. Null partTime means full-time.
 */
internal data class EmploymentMonth(
    val period: YearMonth,
    val group: Int,
    val mode: PayMode,
    val contract: Contract,
    val partTime: PartTime? = null,
)

/**
 * Input in euros, no reimbursements, benefits in kind, advances, garnishments or other adjustments.
 * Ordinary excludes overtime and separately paid bonuses. For 12 prorated pays include extras in
 * ordinary and leave both extra fields zero. For 14 pays give the yearly sum of the separate extras
 * and the amount actually paid this month. IRPF is the withholding on the slip, not a tax estimate.
 */
internal data class Earnings(
    val ordinary: BigDecimal,
    val irpf: BigDecimal,
    val annualExtras: BigDecimal = ZERO_EUR,
    val extraPaid: BigDecimal = ZERO_EUR,
    val overtime: BigDecimal = ZERO_EUR,
    val forceMajeure: BigDecimal = ZERO_EUR,
) {
    internal fun validAmounts(): Boolean =
        listOf(ordinary, irpf, annualExtras, extraPaid, overtime, forceMajeure).all { it.isAmount() }
}

private const val FIRST_DAILY_GROUP = 8
private const val MINORS = 11
private const val HOURS_PER_DAY = 24

internal fun EmploymentMonth.problem(pay: Earnings): Problem? = when {
    period.year != POLICY_YEAR -> Problem.YEAR
    mode == PayMode.OTHER_OR_UNKNOWN || contract == Contract.OTHER_OR_UNKNOWN -> Problem.SCOPE
    group !in 1..MINORS || (mode == PayMode.DAILY && group < FIRST_DAILY_GROUP) -> Problem.GROUP
    !pay.validAmounts() -> Problem.AMOUNT
    pay.extraPaid > pay.annualExtras -> Problem.EXTRAS
    pay.ordinary.signum() == 0 -> Problem.SCOPE
    !allowsOvertime(pay) -> Problem.SCOPE
    else -> partTimeProblem(pay)
}

private fun EmploymentMonth.allowsOvertime(pay: Earnings): Boolean = when {
    group == MINORS -> pay.overtime.signum() == 0 && pay.forceMajeure.signum() == 0
    partTime != null -> pay.overtime.signum() == 0
    else -> true
}

private fun EmploymentMonth.partTimeProblem(pay: Earnings): Problem? {
    val part = partTime ?: return null
    val maximum = (period.lengthOfMonth() * HOURS_PER_DAY).toBigDecimal()
    val otherHours = part.forceMajeureHours
    val validEmergency = if (pay.forceMajeure.signum() > 0) {
        otherHours.isQuantityUpTo(maximum)
    } else {
        otherHours.isAmount() && otherHours.signum() == 0
    }
    val valid = validEmergency && part.hours.isQuantityUpTo(maximum) && part.hours + otherHours <= maximum
    return if (valid) null else Problem.HOURS
}
