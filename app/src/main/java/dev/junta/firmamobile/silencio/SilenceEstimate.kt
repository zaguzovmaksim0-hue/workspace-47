package dev.junta.firmamobile.silencio

import java.time.LocalDate

private const val NO_RULE_MONTHS = 3
private const val GENERAL_LIMIT = 6
private const val SUPPORTED_MONTHS = 120
private val FIRST_DATE = LocalDate.parse("2016-10-02")
private val LAST_DATE = LocalDate.parse("9999-12-31")

/** Offline estimate as at the supplied date, not a determination of enforceable rights. */
internal fun assessSilence(file: SilenceFile, asOf: LocalDate, calendar: SilenceCalendar?): SilenceEstimate {
    val issue = file.invalidInput(asOf)
    if (issue != null) return SilenceEstimate.Review(issue)
    val clock = ResolutionClock(checkNotNull(file.start).on, file.months(), asOf)
    val elapsed = clock.applyChanges(checkNotNull(file.timeline))
    return when (elapsed) {
        is ClockOutcome.Uncertain -> SilenceEstimate.Review(elapsed.issue)
        is ClockOutcome.Open -> file.openPause(elapsed.since)
        is ClockOutcome.Measured -> file.compareWithRecord(asOf, elapsed, calendar)
    }
}

private fun SilenceFile.openPause(since: LocalDate): SilenceEstimate =
    if (notice is NoticeCheck.Evidence || certificateEntry != null) {
        SilenceEstimate.Review(ReviewIssue.CONFLICTING_RECORDS)
    } else {
        SilenceEstimate.Suspended(since)
    }

private fun SilenceFile.compareWithRecord(
    asOf: LocalDate,
    elapsed: ClockOutcome.Measured,
    calendar: SilenceCalendar?,
): SilenceEstimate {
    val due = calendar?.rollForward(elapsed.nominal)
    return when {
        due == null -> SilenceEstimate.Review(ReviewIssue.MISSING_CALENDAR)
        elapsed.correctionMissed -> SilenceEstimate.Review(ReviewIssue.UNRESOLVED_CORRECTION, due)
        notice is NoticeCheck.Evidence && notice.on < elapsed.lastEvent ->
            SilenceEstimate.Review(ReviewIssue.CONFLICTING_RECORDS, due)
        else -> assessDeadline(asOf, due, calendar)
    }
}

private fun SilenceFile.months(): Int = when (val limit = term) {
    ResolutionTerm.Unchecked -> 0
    ResolutionTerm.NoSpecificTerm -> if (rule.fixedMonths == null) NO_RULE_MONTHS else 0
    ResolutionTerm.NamedProcedure -> rule.fixedMonths ?: 0
    is ResolutionTerm.Months -> {
        val max = if (limit.statuteOrEu) SUPPORTED_MONTHS else GENERAL_LIMIT
        val consistent = rule.fixedMonths == null || rule.fixedMonths == limit.count
        if (consistent && limit.count in 1..max) limit.count else 0
    }
}

private fun SilenceFile.invalidInput(asOf: LocalDate): ReviewIssue? = when {
    rule.effect == null -> ReviewIssue.UNSUPPORTED
    start == null || (start is StartEvidence.InitiationOrder) != rule.exOfficio -> ReviewIssue.MISSING_START
    asOf !in FIRST_DATE..LAST_DATE || start.on !in FIRST_DATE..asOf -> ReviewIssue.INVALID_DATES
    term == ResolutionTerm.Unchecked -> ReviewIssue.MISSING_TERM
    months() == 0 -> ReviewIssue.INVALID_TERM
    timeline == null -> ReviewIssue.MISSING_TIMELINE
    else -> null
}

private fun SilenceFile.assessDeadline(
    asOf: LocalDate,
    due: LocalDate,
    calendar: SilenceCalendar,
): SilenceEstimate = when {
    certificateEntry != null && (certificateEntry <= due || certificateEntry > asOf || rule.exOfficio) ->
        SilenceEstimate.Review(ReviewIssue.CERTIFICATE_CHRONOLOGY, due)
    notice is NoticeCheck.Evidence -> when {
        certificateEntry != null -> SilenceEstimate.Review(ReviewIssue.CONFLICTING_RECORDS, due)
        notice.on !in checkNotNull(start).on..asOf -> SilenceEstimate.Review(ReviewIssue.INVALID_DATES, due)
        notice.on > due -> SilenceEstimate.Review(ReviewIssue.LATE_NOTICE, due)
        else -> SilenceEstimate.TimelyStep(due, notice)
    }
    asOf <= due -> SilenceEstimate.Pending(due)
    notice == NoticeCheck.Unchecked -> SilenceEstimate.Review(ReviewIssue.UNVERIFIED_NOTICE, due)
    else -> SilenceEstimate.Possible(due, checkNotNull(rule.effect), certificateDates(calendar, due))
}

private fun SilenceFile.certificateDates(calendar: SilenceCalendar, due: LocalDate): CertificateDates? =
    if (rule.exOfficio) {
        null
    } else {
        CertificateDates(
            calendar.certificateDue(due),
            certificateEntry,
            certificateEntry?.let(calendar::certificateDue),
        )
    }
