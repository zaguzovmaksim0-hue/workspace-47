package dev.junta.firmamobile.docintel

import dev.junta.firmamobile.docintel.DeadlineResult.Unavailable
import java.time.LocalDate

/** No guess for a special regime, competing periods, partial reading, unknown jurisdiction or trigger. */
internal object AdministrativeDeadlines {
    fun estimate(document: DocumentReading.Summary, inputs: DeadlineInputs): DeadlineResult {
        val term = document.terms.singleOrNull()
        val trigger = inputs.confirmed
        val calendar = inputs.calendar
        return when {
            document.possibleException || inputs.rule != ProcedureRule.CONFIRMED_COMMON_ARTICLE_30 ->
                Unavailable.UNCONFIRMED_RULE
            calendar == null -> Unavailable.UNKNOWN_CALENDAR
            term == null || document.omitted || document.coverage.pages != document.coverage.textPages ->
                Unavailable.AMBIGUOUS_TEXT
            term.unit == TermUnit.UNSPECIFIED_DAYS -> Unavailable.UNKNOWN_UNIT
            trigger == null || term.anchor != trigger.event -> Unavailable.UNKNOWN_TRIGGER
            !JuntaCalendarEdition.covers(trigger.effectiveDate) -> Unavailable.UNKNOWN_CALENDAR
            else -> compute(term, trigger, calendar)
        }
    }

    private fun compute(term: LiteralTerm, trigger: ConfirmedTrigger, calendar: JuntaCalendar): DeadlineResult {
        val event = trigger.effectiveDate
        // Date-to-date: e.g. 31 January + 1 month uses the last day of February,
        // not a month counted from 1 February. Adjustment for a non-working end follows.
        val candidate = when (term.unit) {
            TermUnit.WORKING_DAYS -> workingDaysFrom(event, calendar, term.amount)
            TermUnit.CALENDAR_DAYS -> event.plusDays(term.amount.toLong())
            TermUnit.MONTHS -> event.plusMonths(term.amount.toLong())
            TermUnit.UNSPECIFIED_DAYS -> null
        }
        val date = candidate?.let { onOrAfter(it, calendar) } ?: return Unavailable.UNKNOWN_CALENDAR
        return DeadlineResult.Estimate(date, trigger, calendar, term.unit, term.amount)
    }

    private fun workingDaysFrom(event: LocalDate, calendar: JuntaCalendar, amount: Int): LocalDate? {
        var day = event
        repeat(amount) {
            day = onOrAfter(day.plusDays(1), calendar) ?: return null
        }
        return day
    }

    private fun onOrAfter(candidate: LocalDate, calendar: JuntaCalendar): LocalDate? {
        var day = candidate
        while (JuntaCalendarEdition.covers(day)) {
            if (JuntaCalendarEdition.isWorking(day, calendar)) return day
            day = day.plusDays(1)
        }
        return null
    }
}
