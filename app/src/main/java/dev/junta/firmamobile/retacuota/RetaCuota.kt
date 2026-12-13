package dev.junta.firmamobile.retacuota

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/**
 * Offline preview only. RD 2064/1995 arts. 44, 46.2 and 47.1, art. 46 effective 1 August 2024:
 * https://www.boe.es/buscar/act.php?id=BOE-A-1996-1579#a46
 * Retain the calendar-day averages under art. 46.2.2ª–3ª. Separately, estimate the cash
 * difference on the billing basis of art. 47.1: each full month counts once, partial
 * months count effective days / 30. Round each combined monthly quota once (ties up).
 * This normalized projection is not a reproduction of the TGSS settlement.
 */
internal object RetaCuota {
    fun estimate(request: RetaRequest): RetaResult {
        val problem = unsupportedPeriod(request)
        return if (problem == null) review(request) else RetaResult.Unsupported(problem)
    }

    private fun review(request: RetaRequest): RetaResult {
        val days = request.lastDay.dayOfYear - request.firstDay.dayOfYear + 1
        val companyFloor = request.income is RetaIncome.Company && days >= Reta2026.COMPANY_DAYS
        val bases = request.observedMonthlyBases.toList()
        val computable = request.income.computableAmount()
        return when {
            request.income is RetaIncome.OtherOrUndeclared -> RetaResult.Unsupported(RetaProblem.INCOME_CATEGORY)
            !request.validBases(bases, companyFloor) -> RetaResult.Unsupported(RetaProblem.BASE_OUT_OF_RANGE)
            computable == null -> RetaResult.Unsupported(RetaProblem.AMOUNTS)
            computable.signum() < 0 -> RetaResult.Unsupported(RetaProblem.LOSS)
            else -> calculate(request, days, companyFloor, bases, computable)
        }
    }

    private fun calculate(
        request: RetaRequest,
        days: Int,
        companyFloor: Boolean,
        bases: List<BigDecimal>,
        computable: BigDecimal,
    ): RetaResult.Estimate {
        val deduction = if (companyFloor) Reta2026.companyDeduction else Reta2026.ordinaryDeduction
        val net = computable * (BigDecimal.ONE - deduction)
        val incomeNumerator = net * MONTH_DAYS
        val band = RetaBand2026.forAverage(incomeNumerator, days)
        val range = Reta2026.applicableBases(band, companyFloor)
        val periods = bases.mapIndexed { index, base -> month(request, index, base) }
        val calendarDays = days.toBigDecimal()
        val chargeDays = periods.sumOf { it.chargeDays }
        val baseNumerator = periods.sumOf { it.base * it.chargeDays }
        // Compare without rounding, weighting both the observed and the replacement bills identically.
        val replacement = when {
            baseNumerator < range.minimum * chargeDays -> range.minimum
            baseNumerator > range.maximum * chargeDays -> range.maximum
            else -> null
        }
        return RetaResult.Estimate(
            RetaIncomeSummary(computable, deduction, net.cents(), incomeNumerator.average(calendarDays)),
            band,
            range,
            averageProvisionalBase = baseNumerator.average(calendarDays),
            averageBilledBase = baseNumerator.average(chargeDays),
            rows = periods.map { it.review(replacement ?: it.base) },
        )
    }

    private fun month(request: RetaRequest, index: Int, base: BigDecimal): Period {
        val month = YearMonth.from(request.firstDay).plusMonths(index.toLong())
        val first = maxOf(request.firstDay, month.atDay(1))
        val last = minOf(request.lastDay, month.atEndOfMonth())
        return Period(month, last.dayOfMonth - first.dayOfMonth + 1, base.cents())
    }

    private class Period(val month: YearMonth, val days: Int, val base: BigDecimal) {
        val chargeDays = if (days == month.lengthOfMonth()) MONTH_DAYS else days.toBigDecimal()

        fun review(reviewedBase: BigDecimal) =
            RetaMonth(month, days, base, reviewedBase, quota(base), quota(reviewedBase))

        private fun quota(monthlyBase: BigDecimal) =
            (monthlyBase * Reta2026.standardRate * chargeDays).divide(MONTH_DAYS, CENTS, RoundingMode.HALF_UP)
    }
}

private fun unsupportedPeriod(request: RetaRequest): RetaProblem? {
    val months = request.lastDay.monthValue - request.firstDay.monthValue + 1
    return when {
        request.firstDay.year != Reta2026.YEAR || request.lastDay.year != Reta2026.YEAR -> RetaProblem.YEAR
        request.firstDay > request.lastDay -> RetaProblem.DATES
        request.scope != RetaScope.SPAIN_COMMON_FULL_COVERAGE -> RetaProblem.SCOPE
        request.relief.months !in 0..months -> RetaProblem.BENEFIT_MONTHS
        request.relief.benefit != RetaBenefit.NONE || request.relief.months != 0 -> request.relief.problem()
        request.observedMonthlyBases.size != months -> RetaProblem.BASE_COUNT
        else -> null
    }
}

/**
 * No 2026 price inferred from the 2023–25 transitional amount (RDL 13/2022 DT 5ª).
 * Importass quotes €88.64, inconsistent with €80 plus 0.90% of €950.98. Art. 38 ter.1
 * months are not regularizable. An extension has separate annual conditions (38 ter.2,6).
 * https://www.boe.es/buscar/act.php?id=BOE-A-2022-12482#dt-5
 * https://www.boe.es/buscar/act.php?id=BOE-A-2007-13409#a3-5
 */
private fun RetaRelief.problem(): RetaProblem = when (benefit) {
    RetaBenefit.UNKNOWN -> RetaProblem.UNCONFIRMED_BENEFIT
    RetaBenefit.FIRST_PERIOD_CONFIRMED, RetaBenefit.EXTENSION_CONFIRMED ->
        if (months == 0) RetaProblem.BENEFIT_MONTHS else RetaProblem.UNVERIFIED_REDUCED_RATE
    RetaBenefit.OTHER -> RetaProblem.OTHER_RELIEF
    RetaBenefit.NONE -> RetaProblem.BENEFIT_MONTHS
}

private fun RetaRequest.validBases(bases: List<BigDecimal>, companyFloor: Boolean): Boolean {
    val continued = (income as? RetaIncome.Company)?.continuedBase2025
    if (continued != null) {
        val validCarry = companyFloor && continued.isMoney() && continued >= Reta2026.priorCompanyFloor &&
            continued < Reta2026.groupSevenFloor
        return validCarry && firstDay.dayOfYear == 1 && bases.all { it.isMoney() && it.compareTo(continued) == 0 }
    }
    val minimum = if (companyFloor) Reta2026.groupSevenFloor else RetaBand2026.REDUCED_1.publishedBases.minimum
    val maximum = RetaBand2026.GENERAL_12.publishedBases.maximum
    return bases.all { it.isMoney() && it in minimum..maximum }
}

private fun RetaIncome.computableAmount(): BigDecimal? = when (this) {
    is RetaIncome.Direct -> {
        val adjustments = listOf(ownContributions, priorSettlementPaid, priorSettlementRefunded)
        if (irpfNet.isMoney() && adjustments.all { it.isMoney() && it.signum() >= 0 }) {
            (irpfNet + ownContributions + priorSettlementPaid - priorSettlementRefunded).cents()
        } else {
            null
        }
    }
    is RetaIncome.Company -> computable.takeIf { it.isMoney() }?.cents()
    RetaIncome.OtherOrUndeclared -> null
}

// Bound input representation before any rescale or arithmetic, including untrusted large exponents.
private fun BigDecimal.isMoney() = scale() in 0..CENTS && precision() <= MAX_DIGITS
private fun BigDecimal.cents() = setScale(CENTS, RoundingMode.HALF_UP)
private fun BigDecimal.average(days: BigDecimal) = divide(days, AVERAGE_PLACES, RoundingMode.HALF_UP)

private const val MAX_DIGITS = 18
private const val CENTS = 2
private const val AVERAGE_PLACES = 6
private val MONTH_DAYS = BigDecimal("30")
