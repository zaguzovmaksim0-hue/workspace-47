package dev.junta.firmamobile.recursos

import java.time.LocalDate
import java.time.Month

/**
 * Filing (not decision) estimates: Ley 39/2015 arts. 30–31, 121–125; Ley 29/1998 arts. 46, 115, 128.
 * No inferred extensions, interruptions, tax procedures or judicial exceptions. In particular,
 * protection of fundamental rights has its own short periods and August CAN count (art. 128.2).
 */
internal object AppealDeadlines {
    private const val FIRST_YEAR_AFTER_2020_SUSPENSIONS = 2021
    private const val FIRST_FULL_YEAR_WITH_WINTER_RECESS = 2023
    private const val LAST_INPUT_YEAR = 9994
    private const val DOCUMENT_OR_JUDGMENT_MONTHS = 3L
    private const val FACTUAL_ERROR_YEARS = 4L
    private const val COURT_MONTHS = 2L

    fun calculate(appeal: Appeal, calendar: FilingCalendar?): AppealResult {
        val date = appeal.date
        val firstYear = if (appeal.route == AppealRoute.CONTENCIOSO) FIRST_FULL_YEAR_WITH_WINTER_RECESS
        else FIRST_YEAR_AFTER_2020_SUSPENSIONS
        return when {
            appeal.procedure != Procedure.STANDARD_CONFIRMED -> AppealResult.Review(ReviewReason.SPECIAL_PROCEDURE)
            !appeal.isAvailable() -> AppealResult.Review(ReviewReason.ROUTE_NOT_CONFIRMED)
            date == null || date.year !in firstYear..LAST_INPUT_YEAR ->
                AppealResult.Review(ReviewReason.DATE_NOT_SUPPORTED)
            appeal.route == AppealRoute.EXTRAORDINARY_REVIEW -> appeal.extraordinary(date, calendar)
            else -> appeal.ordinary(date, calendar)
        }
    }

    // Do not repeat an administrative appeal or start a court clock while reposición is pending.
    private fun Appeal.isAvailable(): Boolean = when (route) {
        AppealRoute.ALZADA -> stage == ActStage.OPEN_ADMINISTRATIVE_ROUTE
        AppealRoute.REPOSICION -> stage == ActStage.ENDS_ADMINISTRATIVE_ROUTE
        AppealRoute.EXTRAORDINARY_REVIEW -> stage == ActStage.FIRM_ACT
        AppealRoute.CONTENCIOSO -> stage == ActStage.ENDS_ADMINISTRATIVE_ROUTE ||
            stage == ActStage.ALZADA_DECIDED || stage == ActStage.REPOSICION_DECIDED
    }

    private fun Appeal.ordinary(event: LocalDate, calendar: FilingCalendar?): AppealResult {
        val court = route == AppealRoute.CONTENCIOSO
        return when (trigger) {
            AppealTrigger.EXPRESS_NOTICE -> finish(if (court) courtEnd(event) else event.plusMonths(1), calendar)
            // STC 52/2014 FJ 5: no mechanical six-month cutoff for negative silence.
            // A presumed grant is a distinct case: seek review instead of applying the denial rule.
            AppealTrigger.NEGATIVE_SILENCE, AppealTrigger.POSITIVE_SILENCE ->
                if (court) AppealResult.Review(ReviewReason.JUDICIAL_SILENCE)
                else AppealResult.OpenFrom(event.plusDays(1))
            else -> AppealResult.Review(ReviewReason.TRIGGER_NOT_CONFIRMED)
        }
    }

    private fun Appeal.extraordinary(event: LocalDate, calendar: FilingCalendar?): AppealResult = when (trigger) {
        AppealTrigger.FACT_ERROR_NOTICE -> finish(event.plusYears(FACTUAL_ERROR_YEARS), calendar)
        AppealTrigger.ESSENTIAL_DOCUMENT_KNOWN,
        AppealTrigger.FALSE_EVIDENCE_JUDGMENT_FINAL,
        AppealTrigger.OFFENCE_JUDGMENT_FINAL -> finish(event.plusMonths(DOCUMENT_OR_JUDGMENT_MONTHS), calendar)
        else -> AppealResult.Review(ReviewReason.TRIGGER_NOT_CONFIRMED)
    }

    // LJCA art. 128.2. STS 913/2026: service IN August → September 1 → November 1 before rolling.
    // Date to date: add to the original anchor once to avoid truncation in intermediate months.
    private fun courtEnd(notice: LocalDate): LocalDate = when (notice.month) {
        Month.JUNE, Month.JULY -> notice.plusMonths(COURT_MONTHS + 1)
        Month.AUGUST -> LocalDate.of(notice.year, Month.SEPTEMBER, 1).plusMonths(COURT_MONTHS)
        else -> notice.plusMonths(COURT_MONTHS)
    }

    private fun Appeal.finish(nominal: LocalDate, calendar: FilingCalendar?): AppealResult {
        val court = route == AppealRoute.CONTENCIOSO
        val applicable = calendar?.takeIf { (it.scope == CalendarScope.COURT) == court }
        val due = applicable?.firstOpenOnOrAfter(nominal)
        return if (due != null) AppealResult.Estimate(route, trigger, nominal, due, applicable.scope)
        else AppealResult.Review(ReviewReason.CALENDAR_NOT_CONFIRMED)
    }
}
