package dev.junta.firmamobile.parocalc

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Gross credited days unused in the preceding six years, including the paid vacation ONCE
 * (LGSS art. 269.4). Paid leave is the certified calendar span, not a count of work shifts.
 */
internal data class EmploymentEnd(val lastWorked: LocalDate, val paidLeaveDays: Int, val unusedInsuredDays: Int) {
    internal fun coveredThrough(): LocalDate? {
        if (lastWorked.year !in EVENT_YEARS || paidLeaveDays !in 0..MAX_LEAVE) return null
        val last = lastWorked.plusDays(paidLeaveDays.toLong())
        val accrual = last.plusDays(1)
        val availableDays = ChronoUnit.DAYS.between(accrual.minusYears(LOOK_BACK_YEARS), accrual)
        return last.takeIf { unusedInsuredDays.toLong() in paidLeaveDays.toLong()..availableDays }
    }
}

internal data class FilingWindow(val firstDay: LocalDate, val timelyThrough: LocalDate) {
    fun startsFor(filedOn: LocalDate): LocalDate = if (filedOn <= timelyThrough) firstDay else filedOn

    /** Art. 268.2: the loss is counted from accrual, not from expiry of the filing window. */
    fun daysLostIfContributory(filedOn: LocalDate): Int {
        require(filedOn >= firstDay)
        return if (filedOn <= timelyThrough) 0 else Math.toIntExact(ChronoUnit.DAYS.between(firstDay, filedOn))
    }
}

/**
 * Supply the applicable holidays for the entire declared interval. Include local closures for
 * both the residence and office if applicable; use the register's calendar for online filing.
 * No silent weekend-only fallback past the end of the supplied calendar.
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-10565#a30
 * https://www.boe.es/buscar/act.php?id=BOE-A-2015-11724#a268
 */
internal class SepeCalendar(
    private val from: LocalDate,
    private val through: LocalDate,
    holidays: Set<LocalDate>,
) {
    init {
        require(from <= through && holidays.size <= MAX_CLOSURES)
    }

    private val closures = holidays.toSet()

    fun afterWork(end: EmploymentEnd): FilingWindow? = end.coveredThrough()?.let(::after)

    /** Last day of the exhausted award or last covered day after paid leave. */
    fun after(event: LocalDate): FilingWindow? {
        if (event.year !in EVENT_YEARS) return null
        val start = event.plusDays(1)
        val deadline = businessDaysFrom(start).take(FILING_DAYS).toList()
        return deadline.takeIf { it.size == FILING_DAYS }?.let { FilingWindow(start, it.last()) }
    }

    /** Ordinary initial subsidies only. An exception/extension requires individual review (art. 276). */
    fun ordinaryLimit(event: LocalDate): LocalDate? =
        if (event.year in EVENT_YEARS) businessDaysFrom(event.plusMonths(ORDINARY_MONTHS)).firstOrNull() else null

    internal fun ordinaryFilingProblem(event: LocalDate, filed: LocalDate): ParoIssue? {
        if (filed <= event.plusMonths(ORDINARY_MONTHS)) return null
        val limit = ordinaryLimit(event)
        return when {
            limit == null -> ParoIssue.DATES_OR_CALENDAR
            filed > limit -> ParoIssue.LATE_CLAIM
            else -> null
        }
    }

    private fun businessDaysFrom(start: LocalDate) =
        generateSequence(start) { it.plusDays(1) }
            .takeWhile { it in from..through }
            .filter { it.dayOfWeek <= DayOfWeek.FRIDAY && it !in closures }
}

private const val MAX_LEAVE = 366
private const val MAX_CLOSURES = 366
private const val FILING_DAYS = 15
private const val ORDINARY_MONTHS = 6L
private const val REFORM_YEAR = 2024
private const val LOOK_BACK_YEARS = 6L
private val EVENT_YEARS = REFORM_YEAR..SEPE_YEAR
