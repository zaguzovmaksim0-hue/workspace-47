package dev.junta.firmamobile.vidalaboral

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.Period
import java.time.Year
import java.time.temporal.ChronoUnit

/**
 * Ordinary contributory pension at the supplied event, not a future retirement date or a pension award.
 * [servicePercent] is the service scale ONLY (null below 15 years), not proof of age or recent credit.
 * No early/late modifiers, special occupations, foreign aggregation or assumed future contributions.
 */
@ConsistentCopyVisibility
data class RetirementProjection internal constructor(
    val totalDays: BigDecimal,
    val recentDays: BigDecimal,
    val completeMonths: Int,
    val requiredAge: Period,
    val ageMet: Boolean,
    val servicePercent: BigDecimal?,
) {
    val generalMet: Boolean get() = totalDays >= GENERAL_MINIMUM
    val specificMet: Boolean get() = recentDays >= RECENT_MINIMUM
    val thresholdsMet: Boolean get() = generalMet && specificMet && ageMet
}

/**
 * [referenceDate] is the pension event (including the final alta day if worked).
 * [specificThrough] is the last day of the 15-year window; set it to the last contribution day
 * for alta/asimilada sin obligación de cotizar. The ordinary scales apply from 2026 onwards.
 * LGSS arts. 205, 210, 247–248, DT 7 and 9: https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724
 * RD 453/2022 art. 3: https://www.boe.es/buscar/act.php?id=BOE-A-2022-9850#a3
 */
fun VidaLaboral.retirement(
    referenceDate: LocalDate,
    birthDate: LocalDate,
    specificThrough: LocalDate = referenceDate,
): RetirementProjection {
    require(referenceDate.year in TRANSITION_YEAR..SUPPORTED_YEARS.last)
    require(birthDate.year in SUPPORTED_YEARS && birthDate <= referenceDate && rows.all { it.alta >= birthDate })
    require(specificThrough in birthDate..referenceDate)
    val covered = rows.filter { it.credit.retirement }
    val total = covered.pensionDays(FIRST_DAY, referenceDate)
    val recentStart = specificThrough.plusDays(1).minusYears(RECENT_YEARS)
    val recent = covered.pensionDays(recentStart, specificThrough)
    val months = completeMonths(total)
    val rule = if (referenceDate.year == TRANSITION_YEAR) TRANSITION else ORDINARY
    val age = if (months >= rule.thresholdMonths) STANDARD_AGE else rule.laterAge
    return RetirementProjection(
        totalDays = total,
        recentDays = recent,
        completeMonths = months,
        requiredAge = age,
        ageMet = birthDate.plusMonths(age.toTotalMonths()) <= referenceDate,
        servicePercent = rule.servicePercent(months),
    )
}

// RD 1716/2012 arts. 1 and 3: one year = 365 days, one month = 30.41666; ignore incomplete units.
// https://www.boe.es/buscar/act.php?id=BOE-A-2012-15765#a1
private fun completeMonths(days: BigDecimal): Int {
    val wholeYears = days.divideToIntegralValue(YEAR_DAYS).toInt()
    val additionalMonths = days.remainder(YEAR_DAYS).divideToIntegralValue(MONTH_DAYS).toInt()
    return wholeYears * MONTHS_PER_YEAR + additionalMonths
}

private class PensionRule(
    val thresholdMonths: Int,
    val laterAge: Period,
    val firstBandMonths: Int,
    val firstRate: BigDecimal,
    val nextRate: BigDecimal,
) {
    fun servicePercent(months: Int): BigDecimal? {
        if (months < MINIMUM_MONTHS) return null
        val extra = months - MINIMUM_MONTHS
        val first = extra.coerceAtMost(firstBandMonths)
        val amount = BASE_PERCENT + firstRate * first.toBigDecimal() + nextRate * (extra - first).toBigDecimal()
        return amount.min(MAX_PERCENT).setScale(2, RoundingMode.HALF_UP)
    }
}

// Art. 247.2 (effective 2025-04-01) applies to fixed-discontinuous alta, NOT ordinary part-time.
// Compute extra half-days from the seasonal union once, then cap all credits within each calendar year.
private fun List<WorkEntry>.pensionDays(first: LocalDate, last: LocalDate): BigDecimal {
    val annual = mapNotNull { it.clipped(first, last) }.union().byYear()
    val seasonal = filter { it.schedule == Schedule.FIXED_DISCONTINUOUS }
        .mapNotNull { it.clipped(first, last) }.union().byYear()
    return annual.entries.fold(BigDecimal.ZERO) { sum, (year, days) ->
        val extra = seasonal.getOrDefault(year, 0).toBigDecimal() * EXTRA_PER_SEASONAL_DAY
        sum + (days.toBigDecimal() + extra).min(Year.of(year).length().toBigDecimal())
    }
}

private fun List<WorkSpan>.byYear(): Map<Int, Int> {
    val counts = mutableMapOf<Int, Int>()
    for (span in this) {
        var day = span.first
        while (day <= span.last) {
            val year = day.year
            val after = minOf(LocalDate.of(year + 1, 1, 1), span.last.plusDays(1))
            counts[year] = counts.getOrDefault(year, 0) + ChronoUnit.DAYS.between(day, after).toInt()
            day = after
        }
    }
    return counts
}

private const val TRANSITION_YEAR = 2026
private const val RECENT_YEARS = 15L
private const val MONTHS_PER_YEAR = 12
private const val MINIMUM_MONTHS = 180
private val YEAR_DAYS = BigDecimal("365")
private val MONTH_DAYS = BigDecimal("30.41666")
private val GENERAL_MINIMUM = BigDecimal("5475")
private val RECENT_MINIMUM = BigDecimal("730")
private val BASE_PERCENT = BigDecimal("50")
private val MAX_PERCENT = BigDecimal("100")
private val EXTRA_PER_SEASONAL_DAY = BigDecimal("0.5")
private val STANDARD_AGE = Period.parse("P65Y")
private const val TRANSITION_FIRST_BAND = 49
private const val ORDINARY_FIRST_BAND = 248
private val TRANSITION = PensionRule(
    Period.parse("P38Y3M").toTotalMonths().toInt(),
    Period.parse("P66Y10M"),
    TRANSITION_FIRST_BAND,
    BigDecimal("0.21"),
    BigDecimal("0.19"),
)
private val ORDINARY = PensionRule(
    Period.parse("P38Y6M").toTotalMonths().toInt(),
    Period.parse("P67Y"),
    ORDINARY_FIRST_BAND,
    BigDecimal("0.19"),
    BigDecimal("0.18"),
)
