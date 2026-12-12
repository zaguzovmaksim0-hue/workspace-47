package dev.junta.firmamobile.tietimeline

import java.time.LocalDate

/** A projected date or warning, never a decision about admissibility or residence status. */
internal sealed interface TimelineResult<out T>
internal data class Estimate<T>(val value: T) : TimelineResult<T>
internal enum class Unknown : TimelineResult<Nothing> {
    UNSUPPORTED_PROCEDURE,
    EARLY_APPLICATION_POSSIBLE,
    OUTSIDE_RULESET,
    MISSING_DATE,
    CALENDAR_NEEDED,
    CLOCK_NEEDS_REVIEW,
    INCOMPLETE_HISTORY,
    HISTORY_TOO_LARGE,
    INCONSISTENT_DATES,
}

/** Do not route asylum, temporary protection, Union family, student extensions or special cases as renewals. */
internal enum class Procedure {
    NON_LUCRATIVE_RENEWAL,
    EMPLOYEE_RENEWAL,
    SELF_EMPLOYED_RENEWAL,
    NATIONAL_LONG_TERM_APPLICATION,
    EU_LONG_TERM_APPLICATION,
    NATIONAL_LONG_TERM_CARD_RENEWAL,
    EU_LONG_TERM_CARD_RENEWAL,
    POST_STUDY_JOB_SEARCH,
    POST_RESEARCH_JOB_SEARCH,
    OTHER_OR_UNCONFIRMED,
}

internal enum class WindowPhase {
    BEFORE_OPENING,
    BEFORE_EXPIRY,
    EXPIRY_DAY,
    LATE_REVIEW,
    PAST_NOMINAL_WINDOW,
}

/**
 * Civil dates on the document, not office opening hours. Expiry is not rolled to a working day.
 * After expiry check possible penalties and the registry calendar; do not infer refusal or loss of status.
 */
internal data class FilingWindow(val opens: LocalDate, val expiry: LocalDate, val nominalLastDay: LocalDate) {
    fun phase(on: LocalDate): WindowPhase = when {
        on < opens -> WindowPhase.BEFORE_OPENING
        on < expiry -> WindowPhase.BEFORE_EXPIRY
        on == expiry -> WindowPhase.EXPIRY_DAY
        on <= nominalLastDay -> WindowPhase.LATE_REVIEW
        else -> WindowPhase.PAST_NOMINAL_WINDOW
    }
}

/**
 * Ordinary routes only. RD 1155/2024 (BOE-A-2024-24099, consolidated 2026-09-22) arts 64, 80, 86,
 * 178 and 185 specify months. The latter two concern the physical card, NOT the right of residence.
 * Arts 177.2 and 184.2 allow exceptions for people already meeting long-term requirements.
 * Only Ley 14/2013 (BOE-A-2013-10074) art 72.9 and DA 17.2 use 60/90 calendar days here.
 * Job search means after completed research or qualifying higher studies, not extension of studies.
 */
internal object ResidenceTimeline {
    fun filingWindow(procedure: Procedure, expiry: LocalDate?): TimelineResult<FilingWindow> = when {
        expiry == null -> Unknown.MISSING_DATE
        !inRuleset(expiry) -> Unknown.OUTSIDE_RULESET
        else -> windowFor(procedure, expiry)
    }

    private fun windowFor(procedure: Procedure, expiry: LocalDate) = when (procedure) {
        Procedure.EMPLOYEE_RENEWAL,
        Procedure.NON_LUCRATIVE_RENEWAL,
        Procedure.SELF_EMPLOYED_RENEWAL,
        Procedure.NATIONAL_LONG_TERM_CARD_RENEWAL,
        Procedure.EU_LONG_TERM_CARD_RENEWAL ->
            window(expiry.minusMonths(BEFORE_MONTHS), expiry, expiry.plusMonths(AFTER_MONTHS))
        Procedure.POST_STUDY_JOB_SEARCH,
        Procedure.POST_RESEARCH_JOB_SEARCH ->
            window(expiry.minusDays(BEFORE_DAYS), expiry, expiry.plusDays(AFTER_DAYS))
        Procedure.NATIONAL_LONG_TERM_APPLICATION,
        Procedure.EU_LONG_TERM_APPLICATION -> Unknown.EARLY_APPLICATION_POSSIBLE
        Procedure.OTHER_OR_UNCONFIRMED -> Unknown.UNSUPPORTED_PROCEDURE
    }

    private fun window(start: LocalDate, expiry: LocalDate, end: LocalDate) =
        if (inRuleset(start)) Estimate(FilingWindow(start, expiry, end)) else Unknown.OUTSIDE_RULESET

    private const val BEFORE_MONTHS = 2L
    private const val AFTER_MONTHS = 3L
    private const val BEFORE_DAYS = 60L
    private const val AFTER_DAYS = 90L
}

// No transitional cases. Future calculations are projections under this snapshot, not predictions of law.
private val EFFECTIVE_FROM = LocalDate.parse("2025-05-20")
private val LAST_ANCHOR = LocalDate.parse("9998-12-31")
internal fun inRuleset(date: LocalDate) = date in EFFECTIVE_FROM..LAST_ANCHOR
