package dev.junta.firmamobile.dgt

import java.time.DayOfWeek
import java.time.LocalDate

/** Offline planning only. Unknown is not a refusal, a zero balance or an expired right. */
sealed interface DgtEstimate<out T> {
    data class Calculated<T>(val value: T) : DgtEstimate<T>
    data class Unknown(val reason: DgtIssue) : DgtEstimate<Nothing>
}

enum class DgtIssue {
    EVENT_REQUIRED, CHECK_DATES, CALENDAR_REQUIRED, CHECK_HISTORY, CHECK_OFFENCE, CONFLICTING_RECORD,
    SAME_DAY_ORDER_UNKNOWN,
}

/**
 * Return null for incomplete coverage. Supply the applicable official weekday calendar, including
 * local closures on either side (or the specific e-registry calendar for filings there).
 * Ley 39/2015 arts. 30.5–6, 31.3: https://www.boe.es/buscar/act.php?id=BOE-A-2015-10565#a30
 */
fun interface DgtCalendar {
    fun isWorkingWeekday(day: LocalDate): Boolean?
}

data class DgtDeadline(val nominal: LocalDate, val lastDay: LocalDate)

internal inline fun <T> DgtEstimate<DgtDeadline>.withDates(
    action: (DgtDeadline) -> DgtEstimate<T>,
): DgtEstimate<T> = when (this) {
    is DgtEstimate.Calculated -> action(value)
    is DgtEstimate.Unknown -> this
}

/**
 * [RESPONSE]: effective notification of the complaint or a separate request to identify a driver.
 * [FINAL_PAYMENT]: actual administrative finality, NOT notification plus an assumed delay.
 * [APREMIO]: effective service of the enforcement order. Dates are inclusive.
 * RDL 6/2015 arts. 83, 93–95, 110: https://www.boe.es/buscar/act.php?id=BOE-A-2015-11722#a93
 * LGT art. 62.5 (not 62.2): https://www.boe.es/buscar/act.php?id=BOE-A-2003-23186#a62
 */
enum class DgtPeriod {
    RESPONSE, FINAL_PAYMENT, APREMIO;

    /** Only confirmed effective events. Neither a reminder nor a BOE publication alone establishes one. */
    fun deadline(event: LocalDate?, asOf: LocalDate, calendar: DgtCalendar): DgtEstimate<DgtDeadline> = when {
        event == null -> DgtEstimate.Unknown(DgtIssue.EVENT_REQUIRED)
        !event.supportedThrough(asOf) -> DgtEstimate.Unknown(DgtIssue.CHECK_DATES)
        else -> calendar.adjust(nominalEnd(event))
    }

    private fun nominalEnd(event: LocalDate): LocalDate = when (this) {
        RESPONSE -> event.plusDays(RESPONSE_DAYS)
        FINAL_PAYMENT -> event.plusDays(FINAL_DAYS)
        APREMIO -> if (event.dayOfMonth <= FIRST_HALF_END) {
            event.withDayOfMonth(SAME_MONTH_DAY)
        } else {
            event.plusMonths(1).withDayOfMonth(FOLLOWING_MONTH_DAY)
        }
    }
}

// Natural days include all intermediate weekends and holidays. Only the end can move.
private fun DgtCalendar.adjust(nominal: LocalDate): DgtEstimate<DgtDeadline> {
    var day = nominal
    val limit = nominal.plusDays(MAX_CALENDAR_LOOKAHEAD)
    while (day < limit) {
        if (day.dayOfWeek < DayOfWeek.SATURDAY) {
            when (isWorkingWeekday(day)) {
                true -> return DgtEstimate.Calculated(DgtDeadline(nominal, day))
                null -> break
                false -> Unit
            }
        }
        day = day.plusDays(1)
    }
    return DgtEstimate.Unknown(DgtIssue.CALENDAR_REQUIRED)
}

internal fun LocalDate.supportedThrough(asOf: LocalDate): Boolean =
    this >= CURRENT_PROCEDURE_FROM && this <= asOf && asOf <= SAFE_HORIZON

// Current art. 93.2 exclusions effective 21 March 2022. Ceiling leaves room for date arithmetic.
private val CURRENT_PROCEDURE_FROM = LocalDate.parse("2022-03-21")
private val SAFE_HORIZON = LocalDate.parse("9999-12-31")
private const val MAX_CALENDAR_LOOKAHEAD = 366L
private const val RESPONSE_DAYS = 20L
private const val FINAL_DAYS = 15L
private const val FIRST_HALF_END = 15
private const val SAME_MONTH_DAY = 20
private const val FOLLOWING_MONTH_DAY = 5
