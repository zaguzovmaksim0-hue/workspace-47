package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import java.math.RoundingMode

internal sealed interface Audit<out T> {
    data class Checked<T>(val value: T) : Audit<T>
    data class Unknown(val reason: Problem) : Audit<Nothing>
}

internal enum class Problem {
    YEAR, AMOUNT, WORK_FRACTION, WAGE_WINDOW, GROUP, HOURS, SCOPE, EXTRAS, DEDUCTIONS_EXCEED_GROSS,
}

/** Difference is the observed amount minus the reference. A deduction can also be too high. */
internal data class Comparison(val expected: BigDecimal, val observed: BigDecimal) {
    val difference = observed - expected
    val shortfall = (-difference).max(ZERO_EUR)
}

internal const val POLICY_YEAR = 2026
internal const val CENTS = 2
internal val ZERO_EUR = BigDecimal("0.00")

// Validate representation before scaling or multiplying even for inputs such as 1E+2147483647.
private const val MAX_INPUT_BITS = 60
private const val QUANTITY_SCALE = 6
private val maximumAmount = BigDecimal("999999999999.99")

internal fun BigDecimal.isAmount(): Boolean =
    scale() in 0..CENTS && unscaledValue().bitLength() <= MAX_INPUT_BITS && signum() >= 0 && this <= maximumAmount

internal fun BigDecimal.isQuantityUpTo(maximum: BigDecimal): Boolean =
    scale() in 0..QUANTITY_SCALE && unscaledValue().bitLength() <= MAX_INPUT_BITS && signum() > 0 && this <= maximum

internal fun BigDecimal.euros(): BigDecimal = setScale(CENTS, RoundingMode.HALF_UP)

internal fun BigDecimal.atPercent(points: BigDecimal): BigDecimal = (this * points).movePointLeft(CENTS).euros()
