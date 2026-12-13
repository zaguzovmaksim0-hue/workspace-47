package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Collections

private val MONTHLY_PERCENT_DIVISOR = BigDecimal("1200")
private val ONE_CENT = BigDecimal("0.01")
private val MAX_ANNUAL_PERCENT = BigDecimal("100")

internal enum class Reduction { REDUCE_TERM, REDUCE_QUOTA }

internal data class Instalment(
    val month: Int,
    val principal: BigDecimal,
    val interest: BigDecimal,
    val balanceAfter: BigDecimal
) {
    val payment: BigDecimal get() = principal + interest
}

internal class MortgageSchedule(
    financed: BigDecimal,
    val regularPayment: BigDecimal,
    rows: List<Instalment>
) {
    val instalments: List<Instalment> = Collections.unmodifiableList(rows.toList())
    val totalInterest: BigDecimal = instalments.fold(ZERO_EUROS) { sum, row -> sum + row.interest }
    val totalPayments: BigDecimal = financed + totalInterest

    init {
        check(instalments.fold(ZERO_EUROS) { sum, row -> sum + row.principal } == financed)
    }
}

internal data class PrepaymentOption(
    val plan: MortgageSchedule,
    val monthsSaved: Int,
    val interestSaved: BigDecimal
)

/**
 * French annuity from the current balance. Nominal yearly percent (e.g. 3.25, not APR),
 * equal monthly periods, no rate changes. A variable rate here is a scenario, not a forecast.
 * As in the Banco de España early repayment simulator, the extra payment is made one month
 * before the next instalment. Interest savings exclude commissions, insurance and other costs.
 */
internal class FrenchMortgage(
    outstanding: BigDecimal,
    annualNominalPercent: BigDecimal,
    monthsRemaining: Int
) {
    private val balance = outstanding.checkedEuros()
    private val percent = annualNominalPercent.checkedDecimal()

    init {
        require(balance.signum() > 0 && monthsRemaining in 1..MAX_MORTGAGE_MONTHS)
        require(percent <= MAX_ANNUAL_PERCENT)
    }

    val baseline: MortgageSchedule = schedule(balance, quota(balance, monthsRemaining), monthsRemaining)

    fun compare(extraPrincipal: BigDecimal): Map<Reduction, PrepaymentOption> {
        val extra = extraPrincipal.checkedEuros()
        require(extra.signum() > 0 && extra <= balance)
        val reduced = balance - extra
        // Small loans can round to a payoff before the nominal term. Never extend the actual maturity.
        val maturity = baseline.instalments.size
        return Reduction.entries.associateWith { strategy ->
            val target = when (strategy) {
                Reduction.REDUCE_TERM -> baseline.regularPayment
                Reduction.REDUCE_QUOTA -> quota(reduced, maturity).min(baseline.regularPayment)
            }
            val plan = schedule(reduced, target, maturity)
            PrepaymentOption(
                plan,
                maturity - plan.instalments.size,
                baseline.totalInterest - plan.totalInterest
            )
        }
    }

    private fun quota(amount: BigDecimal, months: Int): BigDecimal {
        val context = MathContext.DECIMAL128
        val rate = percent.divide(MONTHLY_PERCENT_DIVISOR, context)
        val annuity = if (rate.signum() == 0) {
            amount.divide(BigDecimal.valueOf(months.toLong()), context)
        } else {
            val growth = BigDecimal.ONE.add(rate, context).pow(months, context)
            amount.multiply(rate, context).multiply(growth, context)
                .divide(growth.subtract(BigDecimal.ONE, context), context)
        }
        // A tiny residual can round to zero or interest only. Amortize at least a cent per payment.
        return annuity.euros().max(interest(amount) + ONE_CENT)
    }

    private fun interest(amount: BigDecimal): BigDecimal =
        (amount * percent).divide(MONTHLY_PERCENT_DIVISOR, CENTS, RoundingMode.HALF_UP)

    private fun schedule(amount: BigDecimal, target: BigDecimal, maturity: Int): MortgageSchedule {
        val rows = ArrayList<Instalment>(maturity)
        var remaining = amount
        while (remaining.signum() > 0) {
            val month = rows.size + 1
            val charge = interest(remaining)
            // Settle any rounding residue on the final due date, never add a phantom extra month.
            val capital = if (month == maturity) remaining else (target - charge).min(remaining)
            check(capital.signum() > 0)
            remaining -= capital
            rows.add(Instalment(month, capital, charge, remaining))
        }
        return MortgageSchedule(amount, if (rows.isEmpty()) ZERO_EUROS else target, rows)
    }
}
