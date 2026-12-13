package dev.junta.firmamobile.puntosdgt

import java.time.LocalDate

/**
 * Current-rule, offline scenario for one driver, across all permit classes. Provide the
 * complete administrative history after the opening, each distinct offence exactly once.
 * No court bans, fines, CCSE bonus courses or lookups. RDL 6/2015 arts. 63–65 and 71
 * (Ley 18/2021); DGT guidance: https://www.dgt.es/comunicacion/noticias/20260817-Asi-funciona-pxp/
 */
object PuntosDgt {
    private const val MAX_EVENTS = 10_000

    /** Evaluate through the end of [referenceDate]. Inconsistent histories are rejected. */
    fun simulate(
        opening: PointOpening,
        referenceDate: LocalDate,
        events: List<PointEvent> = emptyList()
    ): PointEstimate {
        opening.checkReferenceDate(referenceDate)
        require(events.size <= MAX_EVENTS)
        val calendar = PointCalendar(opening.on, referenceDate)
        events.forEach(calendar::add)
        val account = Account(opening, calendar.observations)
        for ((date, day) in calendar.days) account.applyDay(date, day)
        return account.estimate(referenceDate)
    }
}

private class Account(opening: PointOpening, private val notes: MutableSet<Observation>) {
    private val professional = opening.professional
    private val caps = DayCaps()
    private val changes = mutableListOf<PointChange>()
    private var initial = if (opening.credit == InitialCredit.TWELVE) ORDINARY_POINTS else BEGINNER_POINTS
    private var points = initial
    // A course can restore twelve while an already final sanction awaits posting.
    // Only the bonus clock moves then; the two-year clock still runs from firmeza.
    private var cleanFrom = opening.on
    private var bonusFrom = opening.on
    private var lastCourse = opening.priorPartialCourseOn
    private var lastReissue = opening.on.takeIf { opening.credit == InitialCredit.REISSUED }
    private var exhausted: LocalDate? = null
    private var recovery: RecoveryWindow? = null

    // Date-only convention: anniversary, firmeza, postings, partial course, notice, new issue.
    fun applyDay(date: LocalDate, day: PointDay) {
        advance(date)
        if (day.newFinalSanction) {
            cleanFrom = date
            bonusFrom = date
        }
        val loss = caps.additional(day.postings, notes)
        if (loss > 0 && points > 0) {
            change(date, maxOf(0, points - loss), Movement.REGISTERED_DEBIT)
            if (points == 0) exhausted = date
        }
        day.courses.forEach { partialCourse(it.completedOn) }
        day.notices.forEach(::notifyLoss)
        day.reissues.forEach(::reissue)
    }

    fun estimate(date: LocalDate): PointEstimate {
        advance(date)
        return PointEstimate(date, points, changes.toList(), upcoming(), partial(date), recovery, notes.toSet())
    }

    private fun change(on: LocalDate, to: Int, reason: Movement) {
        changes.add(PointChange(on, points, to, reason))
        points = to
    }

    // At most three milestones, regardless of the length of the simulated interval.
    private fun advance(to: LocalDate) {
        var step = upcoming()
        while (step != null && step.on <= to) {
            change(step.on, step.after, step.reason)
            initial = ORDINARY_POINTS
            bonusFrom = step.on
            step = upcoming()
        }
    }

    private fun upcoming(): PointChange? = when {
        points == 0 || points == MAX_POINTS -> null
        points < ORDINARY_POINTS ->
            PointChange(cleanFrom.plusYears(CLEAN_YEARS), points, ORDINARY_POINTS, Movement.CLEAN_PERIOD)
        else -> {
            val gain = if (points >= FIRST_BONUS_BALANCE) 1 else 2
            PointChange(bonusFrom.plusYears(BONUS_YEARS), points, minOf(MAX_POINTS, points + gain), Movement.BONUS)
        }
    }

    private fun nextCourseDate(from: LocalDate): LocalDate {
        val cooldown = if (professional) 1L else CLEAN_YEARS
        return maxOf(from, fourPointRegime, lastCourse?.plusYears(cooldown) ?: from)
    }

    private fun partial(date: LocalDate): PartialOption? {
        val possible = nextCourseDate(date)
        // No partial course available when the automatic restoration would beat it.
        val eligible = points in 1 until initial && possible < cleanFrom.plusYears(CLEAN_YEARS)
        return if (eligible) PartialOption(possible, minOf(initial - points, PARTIAL_GAIN)) else null
    }

    private fun partialCourse(on: LocalDate) {
        when {
            points == 0 -> notes.add(Observation.ZERO_BALANCE)
            points >= initial -> notes.add(Observation.NOTHING_TO_RECOVER)
            on < nextCourseDate(on) -> notes.add(Observation.COURSE_COOLDOWN)
            else -> {
                change(on, minOf(points + PARTIAL_GAIN, initial), Movement.PARTIAL_COURSE)
                lastCourse = on
                if (points == ORDINARY_POINTS) bonusFrom = on
            }
        }
    }

    // Article 71: classify repeat loss by decision date, but wait from notification.
    private fun notifyLoss(notice: FinalLossNotice) {
        val zeroOn = requireNotNull(exhausted) { "No total loss of points" }
        require(recovery == null && notice.decidedOn >= zeroOn)
        val repeated = lastReissue?.let { notice.decidedOn <= it.plusYears(REPEAT_YEARS) } == true
        val normal = if (repeated) REPEAT_MONTHS else FIRST_MONTHS
        recovery = RecoveryWindow(notice.notifiedOn, repeated, if (professional) normal / 2 else normal)
    }

    private fun reissue(event: LicenceReissued) {
        val window = requireNotNull(recovery) { "Final loss notification required" }
        require(event.coursePassedOn >= window.notifiedOn)
        require(event.examPassedOn >= window.earliestExamOn)
        // Orden INT/914/2024 art. 10: the test must be passed within two years of the full course.
        require(event.examPassedOn <= event.coursePassedOn.plusYears(EXAM_YEARS))
        initial = BEGINNER_POINTS
        change(event.issuedOn, initial, Movement.NEW_PERMIT)
        cleanFrom = event.issuedOn
        bonusFrom = event.issuedOn
        lastReissue = event.issuedOn
        exhausted = null
        recovery = null
    }

    private companion object {
        const val CLEAN_YEARS = 2L
        const val BONUS_YEARS = 3L
        const val REPEAT_YEARS = 3L
        const val EXAM_YEARS = 2L
        const val FIRST_MONTHS = 6L
        const val REPEAT_MONTHS = 12L
    }
}
