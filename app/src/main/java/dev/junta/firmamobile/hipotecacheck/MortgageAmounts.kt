package dev.junta.firmamobile.hipotecacheck

import java.math.BigDecimal
import java.math.RoundingMode

internal const val MAX_MORTGAGE_MONTHS = 600
internal const val CENTS = 2
private const val MAX_SCALE = 12
private const val MAX_PRECISION = 24
private val MAX_EUROS = BigDecimal("1000000000000")
internal val ZERO_EUROS: BigDecimal = BigDecimal("0.00")

internal fun BigDecimal.euros(): BigDecimal = setScale(CENTS, RoundingMode.HALF_UP)

/** Limit exponent and precision before expanding untrusted amounts or raising a rate to a power. */
internal fun BigDecimal.checkedDecimal(): BigDecimal {
    require(scale() in -MAX_SCALE..MAX_SCALE && precision() <= MAX_PRECISION)
    require(signum() >= 0)
    return this
}

/** Monetary inputs denote actual euro cents; never round an invalid sub-cent charge into compliance. */
internal fun BigDecimal.checkedEuros(): BigDecimal {
    require(checkedDecimal() <= MAX_EUROS)
    val cents = euros()
    require(compareTo(cents) == 0)
    return cents
}
