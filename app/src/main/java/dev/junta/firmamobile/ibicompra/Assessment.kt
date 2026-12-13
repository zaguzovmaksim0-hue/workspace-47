package dev.junta.firmamobile.ibicompra

import java.math.BigDecimal
import java.math.RoundingMode

internal sealed interface Assessment<out T>
internal data class Calculated<T>(val value: T) : Assessment<T>

internal enum class Review : Assessment<Nothing> {
    YEAR_NOT_COVERED,
    CHECK_SALE,
    CHECK_RELIEF,
    FORAL_VALUE_REQUIRED,
    COMMON_VALUE_REQUIRED,
    FORAL_IBI,
    CHECK_ORDINANCE,
    CHECK_COMBINED_RELIEF,
}

internal const val TARIFF_YEAR = 2026
private const val MAX_DIGITS = 16
private const val RATE_SCALE = 8

/** Boundary checks happen before rescaling, even for pathological decimal exponents. */
internal fun BigDecimal.checkMoney() {
    require(scale() in 0..2 && precision() <= MAX_DIGITS && signum() >= 0)
}

internal fun BigDecimal.checkPercent() {
    require(scale() in 0..RATE_SCALE && precision() <= MAX_DIGITS && this in BigDecimal.ZERO..BigDecimal("100"))
}

internal fun BigDecimal.euros(): BigDecimal = setScale(2, RoundingMode.HALF_UP)

internal fun BigDecimal.atPercent(percent: BigDecimal): BigDecimal = multiply(percent).movePointLeft(2)

internal enum class Tax { IBI, ITP, IVA, IGIC, IPSI, AJD }

internal enum class Method { FLAT, MARGINAL, MEAN, WHOLE_VALUE, EXEMPT }

/** Percent is nominal, not net of relief; a marginal schedule has no single nominal percentage. */
internal class TaxLine(
    val tax: Tax,
    base: BigDecimal,
    val method: Method,
    val ratePercent: BigDecimal?,
    scheduled: BigDecimal,
    adjusted: BigDecimal = scheduled,
) {
    val base = base.euros()
    val gross = scheduled.euros()
    val net = adjusted.euros()
    val relief: BigDecimal = gross - net

    init {
        require(adjusted.signum() >= 0 && adjusted <= scheduled)
    }
}

internal fun flatDuty(
    tax: Tax,
    base: BigDecimal,
    percent: BigDecimal,
    discount: BigDecimal = BigDecimal.ZERO,
): TaxLine {
    val raw = base.atPercent(percent)
    return TaxLine(tax, base, Method.FLAT, percent, raw, raw - raw.atPercent(discount))
}
