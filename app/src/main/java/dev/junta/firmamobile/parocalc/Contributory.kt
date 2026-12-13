package dev.junta.firmamobile.parocalc

import java.math.BigDecimal

/**
 * A non-overlapping slice of the last 180 insured days. cpTotal is the entire slice's
 * unemployment contribution base; subtract only overtime actually included in that base.
 * ctp is the fraction of full time (0.50 = half time); split a period when the hours change.
 */
internal data class ContributionPeriod(
    val days: Int,
    val cpTotal: BigDecimal,
    val ctp: BigDecimal,
    val overtimeIncluded: BigDecimal = BigDecimal.ZERO,
) {
    internal fun valid() = days in 1..BAND_DAYS && cpTotal.isAmount() &&
        overtimeIncluded.isAmount() && cpTotal > overtimeIncluded &&
        ctp.scale() in 0..FRACTION_DIGITS && ctp.precision() <= FRACTION_DIGITS + 1 &&
        ctp.signum() > 0 && ctp <= BigDecimal.ONE
}

/**
 * dependentChildren are SEPE-qualifying children, not necessarily everyone in the household.
 * Supply the applicable monthly common-contingencies floor for the occupational group
 * and schedule (not the benefit minimum). Last paid leave also belongs in the 180 days.
 */
internal data class ContributoryClaim(
    val application: SepeApplication,
    val employmentEnd: EmploymentEnd,
    val dependentChildren: Int?,
    val periods: List<ContributionPeriod>,
    val monthlySsFloor: BigDecimal?,
)

internal data class WorkerShare(
    val ssBasis: BigDecimal,
    val commonContingencies: BigDecimal,
    val mei: BigDecimal,
) {
    val total: BigDecimal get() = commonContingencies + mei
}

internal data class BenefitMonth(val gross: BigDecimal, val afterSsBeforeIrpf: BigDecimal)

internal data class ContributoryAward(
    val window: FilingWindow,
    val originalDays: Int,
    val daysLost: Int,
    val dailyBasis: BigDecimal,
    val monthlyBasis: BigDecimal,
    val floor: BigDecimal,
    val ceiling: BigDecimal,
    val worker: WorkerShare,
    private val first: BenefitMonth,
    private val later: BenefitMonth,
) {
    val payableDays: Int get() = originalDays - daysLost

    /** 1-based day within the original award. Filing late does not restart the 70% period. */
    fun monthAt(day: Int): BenefitMonth? = when {
        day <= daysLost || day > originalDays -> null
        day <= BAND_DAYS -> first
        else -> later
    }
}

internal fun ContributoryClaim.estimate(): ParoResult<ContributoryAward> {
    val window = application.calendar.afterWork(employmentEnd)
    return application.problem(window) ?: price(requireNotNull(window))
}

private fun ContributoryClaim.price(window: FilingWindow): ParoResult<ContributoryAward> {
    val duration = Paro2026.durationDays(employmentEnd.unusedInsuredDays)
    val lost = window.daysLostIfContributory(application.filedOn)
    return when {
        duration == 0 -> ParoResult.NotMet(ParoIssue.SHORT_CONTRIBUTIONS)
        lost >= duration -> ParoResult.Review(ParoIssue.LATE_CLAIM)
        dependentChildren == null || dependentChildren < 0 -> ParoResult.Review(ParoIssue.CHILDREN)
        !validFloor(monthlySsFloor) -> ParoResult.Review(ParoIssue.SS_FLOOR)
        periods.size !in 1..BAND_DAYS -> ParoResult.Review(ParoIssue.BASES)
        else -> calculate(window, duration, lost, dependentChildren, requireNotNull(monthlySsFloor))
    }
}

private fun validFloor(amount: BigDecimal?) =
    amount != null && amount.isAmount() && amount.signum() > 0 && amount <= SS_MAXIMUM

/**
 * LGSS arts. 270 and 273. Preserve numerators until the final division by 180: rounded
 * daily BR is for display only. CTP adjusts the limits, not the already prorated wages.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724#a270
 */
private fun ContributoryClaim.calculate(
    window: FilingWindow,
    duration: Int,
    lost: Int,
    children: Int,
    ssFloor: BigDecimal,
): ParoResult<ContributoryAward> {
    val input = periods.toList()
    if (input.any { !it.valid() } || input.sumOf { it.days } != BAND_DAYS) {
        return ParoResult.Review(ParoIssue.BASES)
    }
    val bases = input.sumOf { it.cpTotal - it.overtimeIncluded }
    val monthly = bases * DAYS_PER_MONTH.toBigDecimal()
    val weighted = input.sumOf { it.ctp * it.days.toBigDecimal() } * Paro2026.ipremForLimits
    val minimum = (weighted * if (children == 0) NO_CHILD_MIN else CHILD_MIN).perWindow()
    val maximum = (weighted * maximumRate(children)).perWindow()
    val worker = contributions(monthly, ssFloor)
    fun month(rate: BigDecimal): BenefitMonth {
        val gross = (monthly * rate).perWindow().coerceIn(minimum, maximum)
        return BenefitMonth(gross, gross - worker.total)
    }
    val first = month(FIRST_RATE)
    val later = month(LATER_RATE)
    return if (monthly > SS_MAXIMUM * BAND_DAYS.toBigDecimal() || later.afterSsBeforeIrpf.signum() < 0) {
        ParoResult.Review(ParoIssue.BASES)
    } else {
        ParoResult.Estimated(
            ContributoryAward(
                window, duration, lost, bases.perWindow(), monthly.perWindow(), minimum, maximum, worker, first, later,
            ),
        )
    }
}

private fun maximumRate(children: Int): BigDecimal = when (children) {
    0 -> BigDecimal("1.75")
    1 -> BigDecimal("2.00")
    else -> BigDecimal("2.25")
}

/**
 * Orden PJC/297/2026 arts. 3, 4 and 8: BR before benefit limits, subject to the
 * applicable minimum CC base. Estimate each payroll line in cents; no assumed IRPF.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2026-7296#a8
 */
private fun contributions(monthlyNumerator: BigDecimal, minimum: BigDecimal): WorkerShare {
    val basis = maxOf(monthlyNumerator, minimum * BAND_DAYS.toBigDecimal())
    return WorkerShare(basis.perWindow(), (basis * COMMON_RATE).perWindow(), (basis * MEI_RATE).perWindow())
}

private const val FRACTION_DIGITS = 6
private val SS_MAXIMUM = BigDecimal("5101.20")
private val COMMON_RATE = BigDecimal("0.0470")
private val MEI_RATE = BigDecimal("0.0015")
private val FIRST_RATE = BigDecimal("0.70")
private val LATER_RATE = BigDecimal("0.60")
private val NO_CHILD_MIN = BigDecimal("0.80")
private val CHILD_MIN = BigDecimal("1.07")
