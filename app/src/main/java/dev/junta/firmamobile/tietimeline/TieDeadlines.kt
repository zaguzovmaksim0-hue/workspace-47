package dev.junta.firmamobile.tietimeline

import java.time.LocalDate

/** Confirm the applicable event; booking a cita, receiving an email or signing a contract is not this event. */
internal enum class TieTrigger {
    NON_LUCRATIVE_ENTRY,
    INITIAL_EMPLOYMENT_SOCIAL_SECURITY_REGISTRATION,
    INITIAL_SELF_EMPLOYMENT_SOCIAL_SECURITY_REGISTRATION,
    NON_LUCRATIVE_RENEWAL_NOTIFIED,
    EMPLOYEE_RENEWAL_NOTIFIED,
    SELF_EMPLOYED_RENEWAL_NOTIFIED,
    NATIONAL_LONG_TERM_GRANT_NOTIFIED,
    EU_LONG_TERM_GRANT_NOTIFIED,
    POST_STUDY_JOB_SEARCH_GRANT_NOTIFIED,
    OTHER_OR_UNCONFIRMED,
}

internal enum class ProcessingClock { UNINTERRUPTED, SUSPENDED_OR_EXTENDED, UNCONFIRMED }

internal data class TieRequest(
    val planBy: LocalDate,
    val monthAnniversary: LocalDate,
    val requestDue: LocalDate,
)

internal object TieDeadlines {
    /**
     * Personal TIE application (huellas), not guaranteed appointment availability or collection.
     * For holders required to apply: RD 1155/2024 arts 63.5, 64.9, 77.9, 81.2, 85.8, 177.7,
     * 184.7, 209.1 and Migraciones hojas 15, 20. Use notification of a favourable decision,
     * entry or Social Security registration as indicated. Thirty days is only a planning cap.
     */
    fun requestBy(
        trigger: TieTrigger,
        eventDate: LocalDate?,
        calendar: WorkingCalendar?,
    ): TimelineResult<TieRequest> = when {
        trigger == TieTrigger.OTHER_OR_UNCONFIRMED -> Unknown.UNSUPPORTED_PROCEDURE
        eventDate == null -> Unknown.MISSING_DATE
        !inRuleset(eventDate) -> Unknown.OUTSIDE_RULESET
        calendar == null || calendar.electronic -> Unknown.CALENDAR_NEEDED
        else -> calculateVisit(eventDate, calendar)
    }

    /**
     * LO 4/2000 DA 1.2; RD 1155/2024 arts 64.8, 80.9, 87.2, 177.6, 184.6; Ley 14/2013
     * art 72.9 and DA 17.4. Use only the effective start confirmed by the competent registry.
     * Ley 39/2015 arts 21–23, 30–31: day one is the following day, months end date-to-date.
     * This is never proof of approval or of administrative silence.
     */
    fun responseBy(
        procedure: Procedure,
        registeredOn: LocalDate?,
        clock: ProcessingClock,
        calendar: WorkingCalendar?,
    ): TimelineResult<LocalDate> = when {
        registeredOn == null -> Unknown.MISSING_DATE
        !inRuleset(registeredOn) -> Unknown.OUTSIDE_RULESET
        clock != ProcessingClock.UNINTERRUPTED -> Unknown.CLOCK_NEEDS_REVIEW
        calendar == null -> Unknown.CALENDAR_NEEDED
        else -> calculateResponse(procedure, registeredOn, calendar)
    }

    private fun calculateVisit(start: LocalDate, office: WorkingCalendar): TimelineResult<TieRequest> {
        val anniversary = start.plusMonths(1)
        val aimBy = office.onOrBefore(minOf(start.plusDays(PLANNING_CAP), anniversary))
        val due = office.onOrAfter(anniversary)
        return if (aimBy == null || aimBy <= start || due == null) {
            Unknown.CALENDAR_NEEDED
        } else {
            Estimate(TieRequest(aimBy, anniversary, due))
        }
    }

    private fun calculateResponse(
        procedure: Procedure,
        start: LocalDate,
        calendar: WorkingCalendar,
    ): TimelineResult<LocalDate> {
        val date = when (procedure) {
            Procedure.EMPLOYEE_RENEWAL,
            Procedure.NON_LUCRATIVE_RENEWAL,
            Procedure.SELF_EMPLOYED_RENEWAL,
            Procedure.NATIONAL_LONG_TERM_APPLICATION,
            Procedure.EU_LONG_TERM_APPLICATION -> calendar.onOrAfter(start.plusMonths(RESPONSE_MONTHS))
            Procedure.POST_STUDY_JOB_SEARCH,
            Procedure.POST_RESEARCH_JOB_SEARCH ->
                calendar.takeIf { it.electronic }?.workingDaysAfter(start, SEARCH_RESPONSE_DAYS)
            Procedure.NATIONAL_LONG_TERM_CARD_RENEWAL,
            Procedure.EU_LONG_TERM_CARD_RENEWAL,
            Procedure.OTHER_OR_UNCONFIRMED -> return Unknown.UNSUPPORTED_PROCEDURE
        }
        return date?.let { Estimate(it) } ?: Unknown.CALENDAR_NEEDED
    }

    private const val PLANNING_CAP = 30L
    private const val RESPONSE_MONTHS = 3L
    private const val SEARCH_RESPONSE_DAYS = 20
}
