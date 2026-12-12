package dev.junta.firmamobile.aeatmodelos

import java.math.BigDecimal

/**
 * One continuously active section I activity from Q1, original quarterly return, standard 20%.
 * No section II, modelo 131, mixed activities, YTD income or withholding reversals, special reductions
 * (including LIRPF 32.1), nonstandard rates or current home-loan deduction. Prior [16] from filed returns.
 */
internal enum class IncomeScope { SINGLE_SECTION_I_STANDARD, HOUSING_DEDUCTION, CORRECTION, OTHER_OR_UNKNOWN }

internal sealed interface IncomeMethod {
    data object Normal : IncomeMethod
    data object OtherOrUnknown : IncomeMethod

    /**
     * RIRPF arts. 28–30. Enter prior net turnover across all activities, annualised if started
     * last year, zero for no prior activity. This is NOT previous year's net earnings for [13].
     */
    data class Simplified(val priorAnnualisedTurnover: BigDecimal, val status: Status) : IncomeMethod

    enum class Status { CONFIRMED_ELIGIBLE, RENOUNCED_OR_EXCLUDED, ART_26_REDUCTION, UNKNOWN }
}

internal sealed interface Activity {
    data object Business : Activity
    data object Unknown : Activity

    /** Reference is the previous calendar year, or the current quarter for a new professional. */
    data class Professional(
        val reference: Reference,
        val grossReceipts: BigDecimal,
        val receiptsSubjectToWithholding: BigDecimal,
    ) : Activity

    enum class Reference { PREVIOUS_YEAR, START_YEAR_CURRENT_QUARTER, UNKNOWN }
}

/**
 * From 1 January through the end of the selected quarter. Costs include deductible depreciation;
 * simplified costs must exclude both provisions and the allowance. Withholdings are tax, not receipts.
 */
internal data class YearToDate(
    val income: BigDecimal,
    val costs: BigDecimal,
    val withholdings: BigDecimal,
)

/** One definitive original return per earlier quarter, in chronological order, in this tax year. */
internal data class Filed130(
    val period: Quarter,
    val payment07: BigDecimal,
    val applied15: BigDecimal,
    val housing16: BigDecimal,
    val result19: BigDecimal,
)

/** Prior calendar year's net income across all economic activities before reductions; explicit zero if none. */
internal data class PreviousIncome(val netBeforeReductions: BigDecimal, val returns: List<Filed130>)

internal data class IncomeRequest(
    val period: Quarter,
    val jurisdiction: Jurisdiction,
    val scope: IncomeScope,
    val method: IncomeMethod,
    val activity: Activity,
    val ytd: YearToDate,
    val previous: PreviousIncome,
)

/**
 * AEAT Modelo 130 instructions, I and III (boxes 01–07 and 12–19):
 * https://sede.agenciatributaria.gob.es/Sede/procedimientoini/G601.shtml
 * RIRPF arts. 28–30, 109–110: https://www.boe.es/buscar/act.php?id=BOE-A-2007-6820&p=20261007&tn=1
 * RDL 43/2026 art. 2.Dos (LIRPF DA 67, paras 1 and 3): https://www.boe.es/buscar/doc.php?id=BOE-A-2026-24701
 * The exceptional allowance is applied to the YTD net in Q4, not retroactively to prior returns.
 */
internal object Modelo130 {
    private val standardRate = BigDecimal("0.20")
    private val threshold = BigDecimal("0.70")
    private val supportedPriorHousing = BigDecimal("660.14")
    private val simplifiedCeiling = BigDecimal("600000.00")

    fun estimate(input: IncomeRequest): Calculation = checked(input.period, input.jurisdiction) {
        accept(input.scope == IncomeScope.SINGLE_SECTION_I_STANDARD, Problem.UNSUPPORTED_SCOPE)
        val gross = input.ytd.income.money()
        val costs = input.ytd.costs.money()
        val withheld = input.ytd.withholdings.money()
        accept(withheld <= gross, Problem.INVALID_AMOUNT)
        verifyActivity(input, gross)
        val allowance = allowance(input, (gross - costs).max(ZERO_EUR))
        val net = gross - costs - allowance
        val payment = net.max(ZERO_EUR).fraction(standardRate)
        val reduction = reduction(input.previous.netBeforeReductions.money(signed = true))
        val previous = history(input, reduction)
        val boxes = linkedMapOf(
            "01" to gross, "02" to costs + allowance, "03" to net, "04" to payment,
            "05" to previous.payments, "06" to withheld, "07" to payment - previous.payments - withheld,
        )
        val pending = settle(input.period, boxes, reduction, previous.credit)
        Calculation.Estimate(Model.IRPF_130, input.period, boxes, pending, allowance)
    }

    private fun verifyActivity(input: IncomeRequest, gross: BigDecimal) {
        val professional = when (val activity = input.activity) {
            Activity.Unknown -> reject(Problem.UNSUPPORTED_SCOPE)
            Activity.Business -> return
            is Activity.Professional -> activity
        }
        val total = professional.grossReceipts.money()
        val subject = professional.receiptsSubjectToWithholding.money()
        accept(total.signum() > 0 && subject <= total, Problem.UNVERIFIED_RETENTION)
        when (professional.reference) {
            Activity.Reference.UNKNOWN -> reject(Problem.UNVERIFIED_RETENTION)
            Activity.Reference.PREVIOUS_YEAR -> Unit
            Activity.Reference.START_YEAR_CURRENT_QUARTER -> {
                accept(total <= gross, Problem.UNVERIFIED_RETENTION)
                accept(input.period.number != 1 || total == gross, Problem.UNVERIFIED_RETENTION)
                accept(input.previous.netBeforeReductions.signum() == 0, Problem.UNVERIFIED_RETENTION)
            }
        }
        // Compare exact amounts, not a percentage rounded to two decimals or actual tax withheld.
        accept(subject < total.multiply(threshold), Problem.PROFESSIONAL_70_PERCENT)
    }

    private fun allowance(input: IncomeRequest, positive: BigDecimal): BigDecimal {
        val simplified = when (val method = input.method) {
            IncomeMethod.Normal -> return ZERO_EUR
            IncomeMethod.OtherOrUnknown -> reject(Problem.UNSUPPORTED_METHOD)
            is IncomeMethod.Simplified -> method
        }
        accept(simplified.status == IncomeMethod.Status.CONFIRMED_ELIGIBLE, Problem.UNSUPPORTED_METHOD)
        val turnover = simplified.priorAnnualisedTurnover.money()
        accept(turnover <= simplifiedCeiling, Problem.UNSUPPORTED_METHOD)
        val professional = input.activity as? Activity.Professional
        if (professional?.reference == Activity.Reference.START_YEAR_CURRENT_QUARTER) {
            accept(turnover == ZERO_EUR, Problem.UNSUPPORTED_METHOD)
        }
        return if (input.period.number == LAST_QUARTER) {
            positive.fraction(BigDecimal("0.10")).min(BigDecimal("3000.00"))
        } else {
            positive.fraction(BigDecimal("0.05")).min(BigDecimal("2000.00"))
        }
    }

    private fun reduction(priorNet: BigDecimal): BigDecimal = when {
        priorNet <= BigDecimal("9000") -> BigDecimal("100.00")
        priorNet <= BigDecimal("10000") -> BigDecimal("75.00")
        priorNet <= BigDecimal("11000") -> BigDecimal("50.00")
        priorNet <= BigDecimal("12000") -> BigDecimal("25.00")
        else -> ZERO_EUR
    }

    private class PriorBalance(val payments: BigDecimal, val credit: BigDecimal)

    private fun history(input: IncomeRequest, reduction: BigDecimal): PriorBalance {
        val returns = input.previous.returns
        accept(returns.size == input.period.number - 1, Problem.INCONSISTENT_HISTORY)
        val highestTax = input.ytd.income.money().fraction(standardRate)
        val lowestTax = input.ytd.withholdings.money().negate()
        var priorTax = ZERO_EUR
        var housing = ZERO_EUR
        var credit = ZERO_EUR
        for ((index, filed) in returns.withIndex()) {
            accept(filed.period == Quarter(input.period.year, index + 1), Problem.INCONSISTENT_HISTORY)
            val reported = filed.payment07.money(signed = true)
            // Prior [04] minus [06] must be feasible under the stated cumulative totals.
            accept(reported + priorTax - housing in lowestTax..highestTax, Problem.INCONSISTENT_HISTORY)
            val installment = reported.max(ZERO_EUR)
            val used = filed.applied15.money()
            val home = filed.housing16.money()
            accept(home <= supportedPriorHousing, Problem.INCONSISTENT_HISTORY)
            val result = filed.result19.money(signed = true)
            val difference = installment - reduction
            accept(used <= credit && used + home <= difference.max(ZERO_EUR), Problem.INCONSISTENT_HISTORY)
            accept(result == difference - used - home, Problem.INCONSISTENT_HISTORY)
            credit = credit - used + result.negate().max(ZERO_EUR)
            priorTax += installment
            housing += home
        }
        // Conservative support bound: do not determine eligibility or reconcile conflicting
        // annual/quarterly descriptions in the AEAT [16] help and art. 110.3.d.1 RIRPF.
        accept(housing <= supportedPriorHousing, Problem.UNSUPPORTED_SCOPE)
        return PriorBalance(priorTax - housing, credit)
    }

    private fun settle(
        period: Quarter,
        boxes: MutableMap<String, BigDecimal>,
        reduction: BigDecimal,
        credit: BigDecimal,
    ): BigDecimal {
        val total = boxes.getValue("07").max(ZERO_EUR)
        val difference = total - reduction
        val applied = credit.min(difference.max(ZERO_EUR))
        val result = difference - applied
        boxes["12"] = total
        boxes["13"] = reduction
        boxes["14"] = difference
        boxes["15"] = applied
        boxes["16"] = ZERO_EUR
        boxes["17"] = result
        boxes["18"] = ZERO_EUR
        boxes["19"] = result
        return if (period.number == LAST_QUARTER) ZERO_EUR else credit - applied + result.negate().max(ZERO_EUR)
    }
}
