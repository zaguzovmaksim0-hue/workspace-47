package dev.junta.firmamobile.bajamedica

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * Supply the applicable daily base reguladora, not monthly earnings, and actual full daily salary.
 * They are not interchangeable. Art. 171 changed the default reference month in December 2026;
 * supplying the approved daily base also covers recent hires and changes of insurer on relapse.
 */
class DailyPay(val base: BigDecimal, val salary: BigDecimal) {
    init {
        require(base.validAmount() && salary.validAmount())
    }
}

/**
 * An explicitly verified, applicable convenio clause: bring gross receipts up to [percent] of
 * daily salary on the listed inclusive process days. No implied supplement for any other day.
 */
class Convenio(val percent: BigDecimal, val processDays: IntRange) {
    init {
        require(percent.validAmount() && percent <= HUNDRED)
        require(processDays.first in 1..LAST_IT_DAY && processDays.last in processDays.first..LAST_IT_DAY)
    }

    internal fun supplement(day: Int, pay: DailyPay, amount: BigDecimal): BigDecimal {
        if (day !in processDays) return ZERO_EUR
        val target = (pay.salary * percent).movePointLeft(2).euros()
        return (target - amount).max(ZERO_EUR)
    }
}

enum class Payer(val isInsurer: Boolean) {
    NONE(false),
    EMPLOYER(false),
    INSS(true),
    MUTUA(true),
    INSS_OR_MUTUA(true)
}

/** Daily gross amounts rounded once per daily line, before summing. Top-up is always separate. */
class Payment internal constructor(
    val date: LocalDate,
    val processDay: Int,
    val rule: Rule,
    val payer: Payer,
    val amount: BigDecimal,
    val topUp: BigDecimal
)

enum class Rule {
    WAITING, FULL_SALARY, BASE_60, BASE_75;

    internal fun dailyEuros(pay: DailyPay): BigDecimal = when (this) {
        WAITING -> ZERO_EUR
        FULL_SALARY -> pay.salary.euros()
        BASE_60 -> (pay.base * SIXTY_PERCENT).euros()
        BASE_75 -> (pay.base * SEVENTY_FIVE_PERCENT).euros()
    }

    internal fun payerFor(cause: Cause, day: Int, insurer: Payer): Payer = when {
        this == WAITING -> Payer.NONE
        this == FULL_SALARY -> Payer.EMPLOYER
        cause.ordinary && day <= LAST_EMPLOYER_DAY -> Payer.EMPLOYER
        else -> insurer
    }
}

/**
 * LGSS art. 173.1; RDL 31/2026 art. 1, DT 1 and DF 4 switch the first menstrual day to full salary.
 * https://www.boe.es/buscar/doc.php?id=BOE-A-2026-21872
 * INSS: Prestaciones / Incapacidad temporal / Cuantía / Porcentaje (December 2026).
 */
internal fun Baja.paymentRule(day: Int): Rule = when {
    cause.ordinary && day < FIRST_SUBSIDY_DAY -> Rule.WAITING
    cause == Cause.SECONDARY_MENSTRUATION && from < SPECIAL_CHANGE && day == 1 -> Rule.BASE_60
    day == 1 -> Rule.FULL_SALARY
    cause == Cause.WORK_ACCIDENT || cause == Cause.OCCUPATIONAL_DISEASE -> Rule.BASE_75
    day <= LAST_REDUCED_DAY -> Rule.BASE_60
    else -> Rule.BASE_75
}

private val Cause.ordinary: Boolean
    get() = this == Cause.COMMON_ILLNESS || this == Cause.NON_WORK_ACCIDENT

private fun BigDecimal.validAmount(): Boolean =
    scale() in MIN_SCALE..MAX_SCALE && precision() <= MAX_DIGITS && signum() > 0

private fun BigDecimal.euros(): BigDecimal = setScale(2, RoundingMode.HALF_UP)
internal val ZERO_EUR: BigDecimal = BigDecimal("0.00")
private val HUNDRED = BigDecimal("100")
private val SIXTY_PERCENT = BigDecimal("0.60")
private val SEVENTY_FIVE_PERCENT = BigDecimal("0.75")
private val SPECIAL_CHANGE = LocalDate.parse("2026-12-01")
private const val MIN_SCALE = -8
private const val MAX_SCALE = 12
private const val MAX_DIGITS = 20
private const val FIRST_SUBSIDY_DAY = 4
private const val LAST_EMPLOYER_DAY = 15
private const val LAST_REDUCED_DAY = 20
