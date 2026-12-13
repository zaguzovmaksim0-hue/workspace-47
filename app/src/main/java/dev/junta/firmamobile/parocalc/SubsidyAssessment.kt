package dev.junta.firmamobile.parocalc

import java.time.LocalDate

/**
 * First claims under RDL 2/2024, not a resumption or a special benefit. Assess the
 * preferential 52+ route first; family income cannot replace its personal means test.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2024-10235#a2
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724#a274
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724#a280
 */
internal fun SubsidyClaim.estimate(): ParoResult<SubsidyAward> {
    val event = when (ground) {
        is SubsidyGround.Insufficient -> ground.employment.coveredThrough()
        is SubsidyGround.Exhausted -> ground.lastEntitledDay
    }
    val problem = ground.problem()
    val personal = income.personalTest(application.filedOn)
    return when {
        application.filedOn.year != SEPE_YEAR -> ParoResult.Review(ParoIssue.YEAR)
        problem != null -> problem
        event == null || event >= application.filedOn -> ParoResult.Review(ParoIssue.DATES_OR_CALENDAR)
        event < REFORM -> ParoResult.Review(ParoIssue.YEAR)
        birthDate.year !in BIRTH_YEARS || birthDate.plusYears(MIN_AGE) > event -> ParoResult.Review(ParoIssue.AGE)
        personal == null -> ParoResult.Review(ParoIssue.INCOME)
        else -> chooseRoute(event, personal)
    }
}

private fun SubsidyGround.problem(): ParoResult.Unpriced? = when (this) {
    is SubsidyGround.Insufficient -> when {
        employment.unusedInsuredDays < 0 -> ParoResult.Review(ParoIssue.BASES)
        employment.unusedInsuredDays < QUARTER_DAYS -> ParoResult.NotMet(ParoIssue.SHORT_CONTRIBUTIONS)
        employment.unusedInsuredDays >= MIN_INSURED -> ParoResult.NotMet(ParoIssue.CONTRIBUTORY_FIRST)
        else -> null
    }
    is SubsidyGround.Exhausted -> if (awardDays in REGULAR_AWARDS) null else ParoResult.Review(ParoIssue.SCOPE)
}

private fun SubsidyClaim.chooseRoute(event: LocalDate, personal: Boolean): ParoResult<SubsidyAward> {
    val birthday = birthDate.plusYears(SENIOR_AGE)
    val seniorRoute = when {
        !personal || birthday > application.filedOn -> false
        else -> senior?.qualified(birthday > event)
    }
    if (seniorRoute == null) return ParoResult.Review(ParoIssue.SENIOR_HISTORY)
    val trigger = if (seniorRoute) maxOf(event, birthday) else event
    val window = application.calendar.after(trigger)
    val problem = application.problem(window, birthdayClaim = trigger == birthday && birthday == application.filedOn)
    return when {
        problem != null -> problem
        window == null -> ParoResult.Review(ParoIssue.DATES_OR_CALENDAR)
        seniorRoute -> award(SubsidyKind.AGE_52, window, null)
        else -> ordinary(event, window, personal)
    }
}

private fun SeniorRecord.qualified(turned52Later: Boolean): Boolean? = when {
    spanishUnemploymentYears == null || spanishUnemploymentYears < 0 -> null
    spanishUnemploymentYears < SENIOR_YEARS || pensionConditionsExceptAge == false -> false
    pensionConditionsExceptAge == null -> null
    turned52Later -> continuousRegistration
    else -> true
}

private fun SubsidyClaim.ordinary(
    event: LocalDate,
    window: FilingWindow,
    personal: Boolean,
): ParoResult<SubsidyAward> {
    val family = income.familyTest()
    val filed = application.filedOn
    val timing = application.calendar.ordinaryFilingProblem(event, filed)
    return when {
        family == null -> ParoResult.Review(ParoIssue.HOUSEHOLD)
        !personal && !family -> ParoResult.NotMet(ParoIssue.INCOME)
        timing != null -> ParoResult.Review(timing)
        else -> when (ground) {
            is SubsidyGround.Insufficient -> insufficient(window, ground.employment.unusedInsuredDays, family)
            is SubsidyGround.Exhausted -> exhausted(window, event, family, ground.awardDays)
        }
    }
}

private fun SubsidyClaim.insufficient(
    window: FilingWindow,
    days: Int,
    family: Boolean,
): ParoResult<SubsidyAward> {
    val months = when {
        days < BAND_DAYS -> days / DAYS_PER_MONTH
        family -> FAMILY_MONTHS
        else -> SHORT_MONTHS
    }
    return award(SubsidyKind.INSUFFICIENT, window, months)
}

private fun SubsidyClaim.exhausted(
    window: FilingWindow,
    event: LocalDate,
    family: Boolean,
    days: Int,
): ParoResult<SubsidyAward> {
    val months = when {
        family && days >= BAND_DAYS -> LONG_MONTHS
        family -> BASIC_FAMILY_MONTHS
        birthDate.plusYears(AGE_THRESHOLD) <= event || days >= MIN_INSURED -> SHORT_MONTHS
        else -> null
    }
    return if (months == null) {
        ParoResult.NotMet(ParoIssue.FAMILY_REQUIRED)
    } else {
        award(SubsidyKind.EXHAUSTION, window, months)
    }
}

private fun SubsidyClaim.award(kind: SubsidyKind, window: FilingWindow, months: Int?): ParoResult<SubsidyAward> {
    val starts = window.startsFor(application.filedOn)
    return ParoResult.Estimated(SubsidyAward(kind, window, starts, months))
}

private val REFORM = LocalDate.parse("2024-11-01")
private const val EARLIEST_BIRTH_YEAR = 1900
private const val MIN_AWARD = 120
private const val MAX_AWARD = 720
private val BIRTH_YEARS = EARLIEST_BIRTH_YEAR..SEPE_YEAR
private val REGULAR_AWARDS = MIN_AWARD..MAX_AWARD step AWARD_STEP
private const val MIN_AGE = 16L
private const val AGE_THRESHOLD = 45L
private const val SENIOR_AGE = 52L
private const val SENIOR_YEARS = 6
private const val QUARTER_DAYS = 90
private const val FAMILY_MONTHS = 21
private const val SHORT_MONTHS = 6
private const val BASIC_FAMILY_MONTHS = 24
private const val LONG_MONTHS = 30
