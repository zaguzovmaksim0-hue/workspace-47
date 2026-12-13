package dev.junta.firmamobile.vidalaboral

import java.time.LocalDate

/** Tests ONLY required prior contributions, not current affiliation, income, a diagnosis or entitlement. */
sealed interface Carencia {
    val satisfied: Boolean?
}

data object NoMinimum : Carencia {
    override val satisfied: Boolean = true
}

/** Pre-reform part-time cases need the earlier rules. Unknown is not a rejection. */
data object PriorPartTimeRules : Carencia {
    override val satisfied: Boolean? = null
}

/** A null lookback is the career through the day BEFORE the relevant event. */
data class DayRequirement(val days: Int, val minimum: Int, val lookbackYears: Int? = null) : Carencia {
    override val satisfied: Boolean get() = days >= minimum
}

data class EitherPeriod(val recent: DayRequirement, val career: DayRequirement) : Carencia {
    override val satisfied: Boolean get() = recent.satisfied || career.satisfied
}

/**
 * LGSS 178: ordinarily both dates coincide. If leave starts before delivery, take age on the
 * leave start and verify contributions at delivery. Use the corresponding anchors for adoption.
 */
data class BirthDates(val ageAt: LocalDate, val contributionsBefore: LocalDate)

data class BenefitMatrix(
    val paro: DayRequirement,
    val itCommon: Carencia,
    val itWeek39: Carencia,
    val birthCare: Carencia,
) {
    val itAccidentOrOccupational: Carencia get() = NoMinimum

    /** Only if classified under LGSS art. 169.1.a exceptions covered by art. 172.a, never week 39. */
    val itExemptSpecialCases: Carencia get() = NoMinimum
}

/**
 * Ordinary employee matrix. Illness and birth are scoped to [regime]; paro uses only periods
 * explicitly marked as unused and insured. Windows are [anchor minus N calendar years, anchor).
 * [paroAnchor] is legal unemployment or end of the duty to contribute, not the date of filing.
 * LGSS arts. 172, 178, 247, 266 and 269: https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724
 * Paro follows its own rule, RD 625/1985 art. 3.4: https://www.boe.es/buscar/act.php?id=BOE-A-1985-8124#a3
 */
fun VidaLaboral.benefits(
    referenceDate: LocalDate,
    birthDate: LocalDate,
    regime: Int,
    birthDates: BirthDates = BirthDates(referenceDate, referenceDate),
    paroAnchor: LocalDate = referenceDate,
): BenefitMatrix {
    require(referenceDate in BENEFIT_START..LAST_DAY && regime > 0)
    require(birthDate.year in SUPPORTED_YEARS && birthDate <= referenceDate && rows.all { it.alta >= birthDate })
    require(paroAnchor in BENEFIT_START..referenceDate)
    val validDates = maxOf(BENEFIT_START, birthDate)..referenceDate
    require(birthDates.ageAt in validDates && birthDates.contributionsBefore in validDates)
    val selected = rows.filter { it.regime == regime }
    val illness = selected.filter { it.credit.illness }
    val birth = selected.filter { it.credit.birth }
    return BenefitMatrix(
        paro = rows.filter { it.credit.unusedParo }.minimumBefore(paroAnchor, PARO_DAYS, PARO_YEARS),
        itCommon = if (illness.needsReview(referenceDate)) {
            PriorPartTimeRules
        } else {
            illness.minimumBefore(referenceDate, ILLNESS_DAYS, ILLNESS_YEARS)
        },
        itWeek39 = illness.ageRule(birthDate, BirthDates(referenceDate, referenceDate)),
        birthCare = birth.ageRule(birthDate, birthDates),
    )
}

private fun List<WorkEntry>.ageRule(birthDate: LocalDate, dates: BirthDates): Carencia {
    val before = dates.contributionsBefore
    val recent = if (dates.ageAt < birthDate.plusYears(UPPER_AGE)) YOUNG_DAYS else ADULT_DAYS
    return when {
        dates.ageAt < birthDate.plusYears(LOWER_AGE) -> NoMinimum
        needsReview(before) -> PriorPartTimeRules
        else -> EitherPeriod(
            minimumBefore(before, recent, BIRTH_YEARS),
            minimumBefore(before, recent * CAREER_MULTIPLIER),
        )
    }
}

// The change applies to the event, not each shift. Prior partial periods count in full for NEW claims.
// https://revista.seg-social.es/-/guia-equiparacion-tiempo-parcial
private fun List<WorkEntry>.needsReview(event: LocalDate): Boolean =
    event < PART_TIME_PARITY && any { it.alta < event && it.schedule == Schedule.PART_TIME }

private fun List<WorkEntry>.minimumBefore(event: LocalDate, minDays: Int, years: Int? = null): DayRequirement {
    val start = years?.let { event.minusYears(it.toLong()) } ?: FIRST_DAY
    val last = event.minusDays(1)
    val covered = mapNotNull { it.clipped(start, last) }.union()
    return DayRequirement(covered.sumOf { it.days }, minDays, years)
}

// 39th week and the original special situations entered the ordinary matrix on this date.
private val BENEFIT_START = LocalDate.parse("2023-06-01")
private val PART_TIME_PARITY = LocalDate.parse("2023-10-01")
private const val PARO_DAYS = 360
private const val PARO_YEARS = 6
private const val ILLNESS_DAYS = 180
private const val ILLNESS_YEARS = 5
private const val LOWER_AGE = 21L
private const val UPPER_AGE = 26L
private const val BIRTH_YEARS = 7
private const val YOUNG_DAYS = 90
private const val ADULT_DAYS = 180
private const val CAREER_MULTIPLIER = 2
