package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * The new rate applies to the entire base strictly ABOVE each threshold, not just the excess.
 * Show the unreduced statutory amount and the art. 56.3 LGT minimum correction separately:
 * tax above the previous boundary may grow by at most the increase in the base.
 */
internal fun whole(
    tax: Tax,
    base: BigDecimal,
    initial: String,
    vararg thresholds: Pair<String, String>,
): TaxLine {
    var rate = BigDecimal(initial)
    var limit: BigDecimal? = null
    for ((value, nextRate) in thresholds) {
        val boundary = BigDecimal(value)
        if (base <= boundary) break
        limit = boundary.atPercent(rate) + (base - boundary)
        rate = BigDecimal(nextRate)
    }
    val raw = base.atPercent(rate)
    return TaxLine(tax, base, Method.WHOLE_VALUE, rate, raw, limit?.min(raw) ?: raw)
}

internal enum class Mean { CATALAN, BALEARIC }

/** Lower bounds; apply each rate to the portion between successive boundaries. */
internal fun marginal(
    vararg steps: Pair<String, String>,
    mean: Mean? = null,
): (BigDecimal, LocalDate) -> TaxLine {
    val bands = steps.map { BigDecimal(it.first) to BigDecimal(it.second) }
    return { base, _ ->
        val raw = bands.indices.fold(BigDecimal.ZERO) { total, index ->
            val (from, rate) = bands[index]
            val until = bands.getOrNull(index + 1)?.first ?: base
            val slice = (base.min(until) - from).max(BigDecimal.ZERO)
            total + slice.atPercent(rate)
        }
        if (mean == null) {
            TaxLine(Tax.ITP, base, Method.MARGINAL, null, raw)
        } else {
            val percent = meanRate(mean, base, raw)
            TaxLine(Tax.ITP, base, Method.MEAN, percent, base.atPercent(percent))
        }
    }
}

private const val CATALAN_DECIMALS = 3

// ATC TUB example: 71,000 / 700,000 -> 10.1430%, applied back to the taxable share.
// https://atc.gencat.cat/es/tributs/itpajd/tpo/tarifes-tipus/
private fun meanRate(method: Mean, base: BigDecimal, quota: BigDecimal): BigDecimal {
    val points = quota.movePointRight(2)
    return when (method) {
        Mean.CATALAN -> points.divide(base, CATALAN_DECIMALS, RoundingMode.HALF_UP)
        Mean.BALEARIC -> {
            // DL 1/2014 art. 10: only a third digit > 5 raises the second digit, even for ...59.
            // This is a statutory *rate* rule; the final euro amount still rounds HALF_UP.
            val (whole, remainder) = points.movePointRight(2).divideAndRemainder(base)
            val increment = if (remainder >= base * BigDecimal("0.6")) BigDecimal.ONE else BigDecimal.ZERO
            (whole + increment).movePointLeft(2).setScale(2, RoundingMode.HALF_UP)
        }
    }
}
