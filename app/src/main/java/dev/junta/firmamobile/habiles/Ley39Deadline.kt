package dev.junta.firmamobile.habiles

import java.time.LocalDate

enum class DeadlineUnit { WORKING_DAYS, CALENDAR_DAYS, MONTHS, YEARS }
enum class DeadlineProblem { INVALID_AMOUNT, OUTSIDE_EDITION, REGISTRY_CALENDAR_MISSING }

data class DeadlineDates(val startsOn: LocalDate, val unadjusted: LocalDate, val lastDay: LocalDate)

sealed interface Deadline {
    data class Calculated(val dates: DeadlineDates) : Deadline

    /** A planning bound only: additional municipal holidays can postpone, not advance, this date. */
    data class Projection(
        val earliestByKnownCalendar: DeadlineDates,
        val checkResidenceYears: Set<Int>,
        val checkOfficeYears: Set<Int>,
    ) : Deadline

    data class Unknown(val reason: DeadlineProblem) : Deadline
}

/**
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-10565#a30 (arts. 30.2–7 and 31.3)
 * Date-level AGE computation, not a filing timestamp, an hours calculation or a legal determination.
 * [event] is the effective day of notification, publication or administrative silence, already
 * established by the caller. No guessing of special rules, suspensions, extensions, or court calendars.
 * Use CALENDAR_DAYS only when the governing rule explicitly prescribes días naturales.
 */
fun calculateDeadline(
    event: LocalDate,
    amount: Int,
    calendar: DeadlineCalendar,
    unit: DeadlineUnit = DeadlineUnit.WORKING_DAYS,
): Deadline {
    return when {
        amount <= 0 -> Deadline.Unknown(DeadlineProblem.INVALID_AMOUNT)
        event < EARLIEST_EVENT || event >= LAST_SUPPORTED || amount > MAX_DAYS ->
            Deadline.Unknown(DeadlineProblem.OUTSIDE_EDITION)
        else -> deadlineWithinEdition(event, amount, calendar, unit)
    }
}

// Month/year anniversaries use the original event, not startsOn or a series of clipped additions.
private fun nominalDay(event: LocalDate, amount: Int, unit: DeadlineUnit): LocalDate? =
    when (unit) {
        DeadlineUnit.WORKING_DAYS -> null
        DeadlineUnit.CALENDAR_DAYS -> event.plusDays(amount.toLong())
        DeadlineUnit.MONTHS -> event.plusMonths(amount.toLong())
        DeadlineUnit.YEARS -> event.plusYears(amount.toLong())
    }

private fun deadlineWithinEdition(
    event: LocalDate,
    amount: Int,
    calendar: DeadlineCalendar,
    unit: DeadlineUnit,
): Deadline {
    val startsOn = event.plusDays(1)
    val nominal = nominalDay(event, amount, unit)
    var day = nominal ?: startsOn
    var remaining = if (nominal == null) amount else 1
    val countedYears = mutableSetOf<Int>()
    // For calendar units only the final day rolls. For working days count every open date once.
    while (day <= LAST_SUPPORTED) {
        when (calendar.isClosed(day)) {
            null -> return Deadline.Unknown(DeadlineProblem.REGISTRY_CALENDAR_MISSING)
            false -> {
                countedYears.add(day.year)
                remaining--
                if (remaining == 0) break
            }
            true -> Unit
        }
        day = day.plusDays(1)
    }
    return if (remaining == 0) {
        calendar.assess(DeadlineDates(startsOn, nominal ?: day, day), countedYears)
    } else {
        Deadline.Unknown(DeadlineProblem.OUTSIDE_EDITION)
    }
}

private fun DeadlineCalendar.assess(dates: DeadlineDates, countedYears: Set<Int>): Deadline {
    if (this !is DeadlineCalendar.Ordinary) return Deadline.Calculated(dates)
    val home = residence.missingFrom(countedYears)
    val seat = office.missingFrom(countedYears)
    return if (home.isEmpty() && seat.isEmpty()) {
        Deadline.Calculated(dates)
    } else {
        Deadline.Projection(dates, home, seat)
    }
}

private val EARLIEST_EVENT = AgeEdition.AGE_2026.firstDay.minusDays(1)
private val LAST_SUPPORTED = AgeEdition.AGE_2027.firstDay.plusYears(1).minusDays(1)
private val MAX_DAYS = LAST_SUPPORTED.toEpochDay() - EARLIEST_EVENT.toEpochDay()
