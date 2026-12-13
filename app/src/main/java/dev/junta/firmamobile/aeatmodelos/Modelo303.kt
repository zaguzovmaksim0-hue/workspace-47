package dev.junta.firmamobile.aeatmodelos

import java.math.BigDecimal
import java.time.LocalDate

/**
 * ORDINARY means an original quarterly general-regime return, 100% state, only ordinary domestic
 * sales and fully deductible current purchases. No special regime, cash accounting, exemption,
 * investment goods, cross-border/reverse charge, pro rata, adjustments, [112] or requested refund.
 * Select OTHER_OR_UNKNOWN if any condition or eligibility for deduction is unconfirmed.
 */
internal enum class VatScope { ORDINARY_DOMESTIC_NO_REFUND, REFUND, CORRECTION, OTHER_OR_UNKNOWN }

/** One invoice's taxable subtotal per rate with the corresponding actual quota, not quarter totals. */
internal data class VatEntry(val base: BigDecimal, val percent: Int, val quota: BigDecimal)

internal enum class CreditState { AVAILABLE, REFUND_REQUESTED, UNVERIFIED }

/**
 * One verified, still unused balance per original return (source years 2022 onward).
 * Filing date, not invoice date, controls expiry. Older or disputed balances need manual review.
 */
internal data class VatCredit(
    val origin: Quarter,
    val filedOn: LocalDate,
    val available: BigDecimal,
    val state: CreditState,
)

internal enum class UseCredit { APPLY_MAXIMUM, DEFER, UNKNOWN }

internal data class Compensation(val asOfFiling: LocalDate, val use: UseCredit, val prior: List<VatCredit>)

internal data class VatRequest(
    val period: Quarter,
    val jurisdiction: Jurisdiction,
    val scope: VatScope,
    val sales: List<VatEntry>,
    val purchases: List<VatEntry>,
    val compensation: Compensation,
)

private const val SUPER_REDUCED = 4
private const val REDUCED = 10
private const val STANDARD = 21

private enum class Rate(val percent: Int, val baseBox: String, val rateBox: String, val quotaBox: String) {
    LOW(SUPER_REDUCED, "01", "02", "03"),
    MEDIUM(REDUCED, "04", "05", "06"),
    HIGH(STANDARD, "07", "08", "09");

    val decimal: BigDecimal = BigDecimal.valueOf(percent.toLong()).movePointLeft(2)
}

private class Totals(private val quotaTolerance: BigDecimal) {
    var base: BigDecimal = ZERO_EUR
        private set
    var tax: BigDecimal = ZERO_EUR
        private set

    fun add(entry: VatEntry, rate: Rate) {
        val amount = entry.base.money()
        val recorded = entry.quota.money()
        accept(amount.signum() > 0, Problem.INVALID_AMOUNT)
        val difference = (amount.fraction(rate.decimal) - recorded).abs()
        accept(difference <= quotaTolerance, Problem.INVOICE_QUOTA_MISMATCH)
        base += amount
        tax += recorded
    }
}

/**
 * AEAT 303, 2026 (01/1T and 02–12/2T–4T), general-regime boxes and section (6), Compensación:
 * https://sede.agenciatributaria.gob.es/Sede/procedimientoini/G414.shtml (Instrucciones 2026)
 * Ley 37/1992, art. 99.Cinco: https://www.boe.es/buscar/act.php?id=BOE-A-1992-28740#a99
 */
internal object Modelo303 {
    private const val CREDIT_YEARS = 4L

    // Local check per supplier subtotal: rounding each line can differ by a cent. Keep the billed quota.
    private val supplierRounding = BigDecimal("0.01")

    fun estimate(input: VatRequest): Calculation = checked(input.period, input.jurisdiction) {
        accept(input.scope == VatScope.ORDINARY_DOMESTIC_NO_REFUND, Problem.UNSUPPORTED_SCOPE)
        // Sin actividad: empty books still require credit checks; [110] carries to [87] with [78] zero.
        val credit = verifiedBalance(input.period, input.compensation)
        val sales = totals(input.sales, ZERO_EUR)
        val purchases = totals(input.purchases, supplierRounding).values
        val accrued = sales.values.sumOf { it.tax }
        val deductible = purchases.sumOf { it.tax }
        val boxes = mutableMapOf<String, BigDecimal>()
        for ((rate, values) in sales) {
            boxes[rate.baseBox] = values.base
            boxes[rate.rateBox] = BigDecimal.valueOf(rate.percent.toLong()).money()
            boxes[rate.quotaBox] = values.tax
        }
        boxes["27"] = accrued
        boxes["28"] = purchases.sumOf { it.base }
        boxes["29"] = deductible
        boxes["45"] = deductible
        settle(input, credit, accrued - deductible, boxes)
    }

    private fun totals(entries: List<VatEntry>, quotaTolerance: BigDecimal): Map<Rate, Totals> {
        val byRate = Rate.entries.associateWith { Totals(quotaTolerance) }
        for (entry in entries) {
            val rate = Rate.entries.firstOrNull { it.percent == entry.percent }
                ?: reject(Problem.UNSUPPORTED_RATE)
            byRate.getValue(rate).add(entry, rate)
        }
        return byRate
    }

    private fun verifiedBalance(period: Quarter, choice: Compensation): BigDecimal {
        accept(choice.use != UseCredit.UNKNOWN, Problem.UNVERIFIED_CREDIT)
        accept(choice.asOfFiling > period.end(), Problem.PERIOD)
        accept(choice.asOfFiling.year <= period.year + 1, Problem.PERIOD)
        val origins = mutableSetOf<Quarter>()
        var balance = ZERO_EUR
        for (credit in choice.prior) {
            accept(origins.add(credit.origin), Problem.UNVERIFIED_CREDIT)
            accept(credit.state == CreditState.AVAILABLE, Problem.UNVERIFIED_CREDIT)
            accept(credit.origin.year in (period.year - CREDIT_YEARS.toInt())..period.year, Problem.UNVERIFIED_CREDIT)
            val origin = credit.origin.end()
            accept(origin < period.end() && credit.filedOn > origin, Problem.UNVERIFIED_CREDIT)
            accept(credit.filedOn < choice.asOfFiling, Problem.UNVERIFIED_CREDIT)
            accept(choice.asOfFiling < credit.filedOn.plusYears(CREDIT_YEARS), Problem.UNVERIFIED_CREDIT)
            val amount = credit.available.money()
            accept(amount.signum() > 0, Problem.UNVERIFIED_CREDIT)
            balance += amount
        }
        return balance
    }

    private fun settle(
        input: VatRequest,
        credit: BigDecimal,
        stateTax: BigDecimal,
        boxes: MutableMap<String, BigDecimal>,
    ): Calculation.Estimate {
        val apply = input.compensation.use == UseCredit.APPLY_MAXIMUM
        val used = if (apply) credit.min(stateTax.max(ZERO_EUR)) else ZERO_EUR
        val result = stateTax - used
        val newCredit = result.negate().max(ZERO_EUR)
        val unused = credit - used
        boxes["46"] = stateTax
        boxes["64"] = stateTax
        boxes["65"] = BigDecimal("100.00")
        boxes["66"] = stateTax
        boxes["110"] = credit
        boxes["78"] = used
        boxes["87"] = unused
        boxes["69"] = result
        boxes["71"] = result
        boxes["72"] = newCredit
        return Calculation.Estimate(Model.IVA_303, input.period, boxes, unused + newCredit)
    }
}
