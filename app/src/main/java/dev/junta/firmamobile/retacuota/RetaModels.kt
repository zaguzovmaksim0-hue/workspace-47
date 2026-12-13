package dev.junta.firmamobile.retacuota

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.Collections

/**
 * National RETA only, common tax territory, complete standard cover, declared income,
 * no arrears, special bases, preserved pre-2023 base, benefits or excluded periods.
 * Not a model of regional reimbursements. Unknowns must not silently select this scope.
 */
internal enum class RetaScope {
    SPAIN_COMMON_FULL_COVERAGE,
    OTHER_TERRITORY_OR_REGIME,
    SPECIAL_RULE_OR_EXCLUDED_DAYS,
    UNKNOWN,
}

internal enum class RetaBenefit { NONE, FIRST_PERIOD_CONFIRMED, EXTENSION_CONFIRMED, OTHER, UNKNOWN }

/** Months affected within this assessment period, not months since opening the business. */
internal data class RetaRelief(val benefit: RetaBenefit, val months: Int)

/** One continuous period of effective alta, inclusive, covering ALL activity in the calendar year.
 * One full nominal provisional base per calendar month, oldest first, including short months.
 * These are observed bases, not a recommendation or permission to select them retrospectively.
 */
internal data class RetaRequest(
    val scope: RetaScope,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val income: RetaIncome,
    val observedMonthlyBases: List<BigDecimal>,
    val relief: RetaRelief,
) {
    override fun toString() = "RetaRequest(redacted)"
}

/** Confirmed LGSS classifications for the entire period, not inferred from share ownership. */
internal enum class RetaCompany { CAPITAL_305_2_B, LABOUR_305_2_E }

internal sealed interface RetaIncome {
    /** Individual estimación directa. IRPF amounts before the generic RETA deduction; add each item once.
     * Importass: net + owner's deductible contributions + prior RETA settlement paid − refund.
     * https://portal.seg-social.gob.es/wps/portal/importass/importass/Colectivos/trabajo%20autonomo/guia
     */
    data class Direct(
        val irpfNet: BigDecimal,
        val ownContributions: BigDecimal,
        val priorSettlementPaid: BigDecimal,
        val priorSettlementRefunded: BigDecimal,
    ) : RetaIncome {
        override fun toString() = "Direct(redacted)"
    }

    /** Aggregate already computed under LGSS 308.1.c.1ª, including applicable work and capital
     * income and add-backs, before generic costs. Not turnover, dividends alone or company profit.
     * [continuedBase2025] only for an explicitly confirmed art. 18.4 carry-over below the current
     * group 7 floor, unchanged since 2025 and at least 90 calendar days in this category in 2026.
     * It affects the provisional bill, never the reviewed floor (Importass, autónomo societario).
     */
    data class Company(
        val category: RetaCompany,
        val computable: BigDecimal,
        val continuedBase2025: BigDecimal? = null,
    ) : RetaIncome {
        override fun toString() = "Company(redacted)"
    }

    data object OtherOrUndeclared : RetaIncome
}

internal enum class RetaProblem {
    YEAR,
    DATES,
    SCOPE,
    BENEFIT_MONTHS,
    UNCONFIRMED_BENEFIT,
    UNVERIFIED_REDUCED_RATE,
    OTHER_RELIEF,
    INCOME_CATEGORY,
    AMOUNTS,
    LOSS,
    BASE_COUNT,
    BASE_OUT_OF_RANGE,
}

internal data class RetaBaseRange(val minimum: BigDecimal, val maximum: BigDecimal) {
    override fun toString() = "RetaBaseRange(redacted)"
}

internal data class RetaIncomeSummary(
    val computable: BigDecimal,
    val deductionRate: BigDecimal,
    val afterDeduction: BigDecimal,
    val monthlyAverage: BigDecimal,
) {
    override fun toString() = "RetaIncomeSummary(redacted)"
}

internal data class RetaMonth(
    val month: YearMonth,
    val daysOfAlta: Int,
    val provisionalBase: BigDecimal,
    val reviewedBase: BigDecimal,
    val provisionalQuota: BigDecimal,
    val reviewedQuota: BigDecimal,
) {
    override fun toString() = "RetaMonth(redacted)"
}

internal sealed interface RetaResult {
    data class Unsupported(val reason: RetaProblem) : RetaResult

    /** Estimación no vinculante. No acredita el derecho a reducciones ni sustituye la liquidación
     * de la TGSS. Monthly averages are for display; amounts due may differ by rounding or other data.
     */
    class Estimate(
        val income: RetaIncomeSummary,
        val band: RetaBand2026,
        val applicableBases: RetaBaseRange,
        /** Calendar-day average under RD 2064/1995 art. 46.2.3ª, for information. */
        val averageProvisionalBase: BigDecimal,
        /** Nominal base weighted by billed days, the basis for the projected quota comparison. */
        val averageBilledBase: BigDecimal,
        rows: List<RetaMonth>,
    ) : RetaResult {
        val months: List<RetaMonth> = Collections.unmodifiableList(rows.toList())
        val daysOfAlta = months.sumOf { it.daysOfAlta }
        val rate = Reta2026.standardRate
        val observedBases = RetaBaseRange(months.minOf { it.provisionalBase }, months.maxOf { it.provisionalBase })
        val provisionalTotal = months.sumOf { it.provisionalQuota }
        val reviewedTotal = months.sumOf { it.reviewedQuota }

        /** Positive: additional payment estimated. Negative: possible refund. */
        val balance: BigDecimal = reviewedTotal - provisionalTotal
        override fun toString() = "RetaEstimate(redacted)"
    }
}
