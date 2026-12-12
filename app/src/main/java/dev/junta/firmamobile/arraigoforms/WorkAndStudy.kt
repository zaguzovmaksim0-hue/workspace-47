package dev.junta.firmamobile.arraigoforms

import java.time.LocalDate

private const val MIN_WEEKLY_MINUTES = 20 * 60
private const val WEEK_MINUTES = 7 * 24 * 60
private const val FIXED_TERM_EXCLUSIVE_MIN = 90
private const val MAX_CONTRACTS = 64

/** Art. 127.b and SEM 1/2025 §3: part-time in parallel is not the same as a seasonal chain. */
internal fun Checklist.employment(plan: WorkPlan?) {
    val jobs = plan?.jobs
    when {
        jobs == null || jobs.size > MAX_CONTRACTS -> check(Check.CONTRACTS, null)
        jobs.isEmpty() -> check(Check.CONTRACTS, false)
        jobs.any { it.invalid() } -> check(Check.CONTRACTS, null)
        else -> {
            check(Check.SALARY, jobs.allConfirmed { it.payMeetsFloor })
            check(Check.EMPLOYERS, jobs.allConfirmed { it.employerCompliant })
            when {
                (jobs.size == 1) != (plan.arrangement == Arrangement.ONE) -> check(Check.CONTRACTS, null)
                jobs.distinctBy { it.employer }.size != jobs.size -> check(Check.CONTRACTS, false)
                plan.arrangement == Arrangement.SEASONAL_CHAIN -> sequential(jobs)
                else -> simultaneous(jobs)
            }
        }
    }
}

private fun Contract.invalid() =
    weeklyMinutes !in 1..WEEK_MINUTES || (days != null && days <= 0)

private fun List<Contract>.allConfirmed(select: (Contract) -> Boolean?) = when {
    any { select(it) == false } -> false
    any { select(it) == null } -> null
    else -> true
}

private fun Checklist.sequential(jobs: List<Contract>) {
    // Indefinite or discontinuous schedules without verifiable active durations need review.
    if (jobs.any { it.days == null }) {
        check(Check.DURATION, null)
        return
    }
    val days = jobs.sumOf { requireNotNull(it.days).toLong() }
    val weighted = jobs.sumOf { requireNotNull(it.days).toLong() * it.weeklyMinutes }
    check(Check.DURATION, days > FIXED_TERM_EXCLUSIVE_MIN)
    check(Check.HOURS, weighted >= days * MIN_WEEKLY_MINUTES)
}

private fun Checklist.simultaneous(jobs: List<Contract>) {
    // Only identical periods can be evaluated without start/end dates; don't sum overlapping days.
    val duration = jobs.first().days
    when {
        jobs.any { it.days != duration } -> check(Check.DURATION, null)
        jobs.size > 1 && duration != null && duration <= FIXED_TERM_EXCLUSIVE_MIN -> check(Check.DURATION, null)
        else -> {
            check(Check.DURATION, duration == null || duration > FIXED_TERM_EXCLUSIVE_MIN)
            val minutes = jobs.sumOf { it.weeklyMinutes }
            check(Check.HOURS, (minutes >= MIN_WEEKLY_MINUTES).takeIf { minutes <= WEEK_MINUTES })
        }
    }
}

private const val INDIVIDUAL_IPREM = 100
private const val WITH_SPONSOR_IPREM = 200

/** Art. 127.c; SEM 1/2025 §4 and Annex I. Do not assume a fixed euro amount. */
internal fun Checklist.support(social: SocialEvidence?, report: Report?) {
    val tie = social?.tie
    val funds = social?.ipremPercent?.takeIf { it >= 0 }
    val minimum = if (tie == Tie.NONE_PROVEN) INDIVIDUAL_IPREM else WITH_SPONSOR_IPREM
    if (tie == null) check(Check.TIE, null)
    if (tie == Tie.NONE_PROVEN) check(Check.INTEGRATION, report.favourable())
    check(Check.FUNDS, funds?.takeIf { tie != null }?.let { it >= minimum })
    check(Check.SOURCE, social?.validSourceInSpain)
}

private fun Report?.favourable(): Boolean? = when (this) {
    Report.FAVOURABLE -> true
    Report.UNFAVOURABLE -> false
    // Late report with alternative evidence under art. 127.c requires individual assessment.
    Report.OVERDUE_OTHER_PROOF, null -> null
}

private const val CLASSROOM_MINIMUM = 50
private const val FULLY_IN_PERSON = 100
private const val REGISTRATION_MONTHS = 2L

/** Art. 127.d and SEM §5. A future enrolment must still be evidenced after a grant. */
internal fun Checklist.training(study: Study, report: Report?, date: LocalDate) {
    check(Check.INTEGRATION, report.favourable())
    check(Check.REPEAT, study.noRepeatInThreeYears)
    when (study.programme) {
        null -> check(Check.PROGRAMME, null)
        Programme.OTHER -> check(Check.PROGRAMME, false)
        Programme.PUBLIC_EMPLOYMENT -> {
            check(Check.PROGRAMME, study.verifiedShortageCourse)
            check(Check.ENROLMENT, study.enrolment?.let { it == Enrolment.COMMITMENT })
        }
        else -> {
            val minimum = if (study.programme == Programme.ADULT_COMPULSORY) FULLY_IN_PERSON else CLASSROOM_MINIMUM
            val attendance = study.inPersonPercent?.takeIf { it in 0..FULLY_IN_PERSON }
            check(Check.ATTENDANCE, attendance?.let { it >= minimum })
            check(Check.ENROLMENT, study.enrolled(date))
        }
    }
}

private fun Study.enrolled(date: LocalDate): Boolean? = when (enrolment) {
    Enrolment.ENROLLED, Enrolment.ATTENDING -> true
    Enrolment.ADMISSION_REQUESTED -> registrationOpens?.let { opens ->
        date < opens && date >= opens.minusMonths(REGISTRATION_MONTHS)
    }
    Enrolment.COMMITMENT, Enrolment.NONE -> false
    null -> null
}
