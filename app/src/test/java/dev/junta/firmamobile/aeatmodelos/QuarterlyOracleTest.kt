package dev.junta.firmamobile.aeatmodelos

import java.math.BigDecimal
import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/** Independent integer-cent oracles. No production percentage or rounding helpers. */
class QuarterlyOracleTest {
    private fun cents(value: Long) = BigDecimal.valueOf(value, 2)

    @Test fun diverseVatBooksPreserveCreditAndTaxesIndependentlyOfInvoiceOrder() {
        val random = Random(3032026L)
        repeat(1024) { example ->
            val quarter = 1 + example % 4
            val rates = intArrayOf(4, 10, 21)
            var output = 0L
            var deductible = 0L
            val sales = mutableListOf<VatEntry>()
            val costs = mutableListOf<VatEntry>()
            repeat(1 + random.nextInt(25)) {
                val base = 1L + random.nextInt(1_000_000)
                val rate = rates[random.nextInt(rates.size)]
                val tax = (base * rate + 50L) / 100
                val entry = VatEntry(cents(base), rate, cents(tax))
                if (random.nextBoolean()) {
                    output += tax
                    sales += entry
                } else {
                    deductible += tax
                    costs += entry
                }
            }
            val before = 1L + random.nextInt(400_000)
            val apply = random.nextBoolean()
            val previous = VatCredit(
                Quarter(2025, 4), LocalDate.of(2026, 1, 9), cents(before), CreditState.AVAILABLE,
            )
            val asOf = LocalDate.of(2026, 1, 12).plusMonths(quarter * 3L)
            val use = if (apply) UseCredit.APPLY_MAXIMUM else UseCredit.DEFER
            val request = vatExample("1").copy(
                period = period(quarter), sales = sales, purchases = costs,
                compensation = Compensation(asOf, use, listOf(previous)),
            )
            val result = Modelo303.estimate(request) as Calculation.Estimate
            val net = output - deductible
            val applied = if (apply && net > 0) minOf(net, before) else 0L
            assertEquals(cents(output), result.boxes["27"])
            assertEquals(cents(deductible), result.boxes["45"])
            assertEquals(cents(applied), result.boxes["78"])
            assertEquals(cents(before - applied), result.boxes["87"])
            assertEquals(cents(net - applied), result.boxes["71"])
            assertEquals(cents(net - before), result.toPay - result.pendingCredit)
            val reversed = request.copy(sales = sales.reversed(), purchases = costs.reversed())
            assertEquals(result.boxes, (Modelo303.estimate(reversed) as Calculation.Estimate).boxes)
        }
    }

    @Test fun fourInstalmentsAreCheckedAgainstCentLedgerIncludingLossesAndThresholds() {
        val random = Random(1302026L)
        val priorYearCents = longArrayOf(-1, 900001, 1000001, 1100001, 1200001)
        val reductions = longArrayOf(10000, 7500, 5000, 2500, 0)
        repeat(1024) { run ->
            val simplified = random.nextBoolean()
            val method = if (simplified) simplifiedMethod() else IncomeMethod.Normal
            val band = run % reductions.size
            val records = mutableListOf<Filed130>()
            var gross = 0L
            var costs = 0L
            var withheld = 0L
            var payments = 0L
            var credit = 0L
            for (quarter in 1..4) {
                val fresh = random.nextInt(3_000_000)
                gross += fresh
                costs += random.nextInt(2_700_000)
                withheld += random.nextInt(fresh / 6 + 1)
                val positive = (gross - costs).coerceAtLeast(0)
                val allowance = when {
                    !simplified -> 0L
                    quarter == 4 -> minOf(300_000L, (positive + 5) / 10)
                    else -> minOf(200_000L, (positive + 10) / 20)
                }
                val tax = (positive - allowance + 2) / 5
                val installment = tax - payments - withheld
                val difference = installment.coerceAtLeast(0) - reductions[band]
                val used = minOf(credit, difference.coerceAtLeast(0))
                val net = difference - used
                val input = incomeExample(quarter, "0").copy(
                    method = method, ytd = YearToDate(cents(gross), cents(costs), cents(withheld)),
                    previous = PreviousIncome(cents(priorYearCents[band]), records.toList()),
                )
                val result = Modelo130.estimate(input) as Calculation.Estimate
                assertEquals(cents(allowance), result.allowance)
                assertEquals(cents(tax), result.boxes["04"])
                assertEquals(cents(payments), result.boxes["05"])
                assertEquals(cents(installment), result.boxes["07"])
                assertEquals(cents(used), result.boxes["15"])
                assertEquals(cents(net), result.boxes["19"])
                assertEquals(cents(net.coerceAtLeast(0)), result.toPay)
                records += Filed130(period(quarter), cents(installment), cents(used), cents(0), cents(net))
                payments += installment.coerceAtLeast(0)
                credit -= used + net.coerceAtMost(0)
                assertEquals(cents(if (quarter == 4) 0 else credit), result.pendingCredit)
            }
        }
    }
}
