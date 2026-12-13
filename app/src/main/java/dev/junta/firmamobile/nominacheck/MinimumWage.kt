package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import java.time.LocalDate

internal sealed interface WagePeriod {
    data object Annual : WagePeriod
    data object MonthlyWithProratedExtras : WagePeriod
    data object MonthlyWithSeparateExtras : WagePeriod
    data class Days(val count: Int) : WagePeriod
    data class ShortFixedTerm(val shifts: Int, val totalServiceDays: Int) : WagePeriod
    data class ExternalHouseholdHours(val hours: BigDecimal) : WagePeriod
}

/**
 * RD 126/2026 arts. 1–4: https://www.boe.es/buscar/act.php?id=BOE-A-2026-3815
 * Compare ordinary compensable cash only (no benefits in kind or overtime). Monthly figures assume
 * 12 or 14 equal payments; annual compensation and any higher convenio floor must be checked separately.
 * Ordinary daily rate excludes Sunday/holiday supplements. Short fixed-term shifts include these and
 * two extra payments, but not separate holiday pay. Use total service with the same employer.
 * CTP is the working-time share 0 < ctp <= 1 for the units compared, not a percentage or double
 * reduction for shifts already counted. External household work is paid by actual hours, all-in.
 */
internal object MinimumWage {
    private const val SHORT_TERM_LIMIT = 120
    private const val YEAR_DAYS = 365
    private val annualHours = BigDecimal("8760")

    fun audit(
        referenceDate: LocalDate,
        period: WagePeriod,
        cashPay: BigDecimal,
        ctp: BigDecimal = BigDecimal.ONE,
    ): Audit<Comparison> {
        val hourly = period is WagePeriod.ExternalHouseholdHours
        return when {
            referenceDate.year != POLICY_YEAR -> Audit.Unknown(Problem.YEAR)
            !cashPay.isAmount() -> Audit.Unknown(Problem.AMOUNT)
            !ctp.isQuantityUpTo(BigDecimal.ONE) -> Audit.Unknown(Problem.WORK_FRACTION)
            hourly && ctp.compareTo(BigDecimal.ONE) != 0 -> Audit.Unknown(Problem.WORK_FRACTION)
            else -> reference(period)?.let { Audit.Checked(Comparison((it * ctp).euros(), cashPay.euros())) }
                ?: Audit.Unknown(Problem.WAGE_WINDOW)
        }
    }

    private fun reference(period: WagePeriod): BigDecimal? = when (period) {
        WagePeriod.Annual -> BigDecimal("17094.00")
        WagePeriod.MonthlyWithProratedExtras -> BigDecimal("1424.50")
        WagePeriod.MonthlyWithSeparateExtras -> BigDecimal("1221.00")
        is WagePeriod.Days -> period.count.takeIf { it in 1..YEAR_DAYS }
            ?.let { BigDecimal("40.70") * it.toBigDecimal() }
        is WagePeriod.ShortFixedTerm -> period.shifts.takeIf {
            period.totalServiceDays in 1..SHORT_TERM_LIMIT && it in 1..period.totalServiceDays
        }?.let { BigDecimal("57.82") * it.toBigDecimal() }
        is WagePeriod.ExternalHouseholdHours -> period.hours.takeIf { it.isQuantityUpTo(annualHours) }
            ?.let { BigDecimal("9.55") * it }
    }
}
