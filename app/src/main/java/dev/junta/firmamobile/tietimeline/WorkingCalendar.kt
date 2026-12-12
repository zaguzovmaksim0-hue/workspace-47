package dev.junta.firmamobile.tietimeline

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Ley 39/2015 (BOE-A-2015-10565), arts 30 and 31.3. Supply the complete official non-working
 * days for the indicated interval. Missing coverage is NOT permission to assume weekdays are open.
 * An electronic registry uses its own calendar; ordinary deadlines consider both municipalities.
 */
internal class WorkingCalendar private constructor(
    coverage: ClosedRange<LocalDate>,
    holidays: Set<LocalDate>,
    val electronic: Boolean,
) {
    private val known = coverage.start..coverage.endInclusive
    private val closed = holidays.toSet()

    internal fun onOrAfter(day: LocalDate) = businessDays(day, 1L).firstOrNull()

    internal fun onOrBefore(day: LocalDate) = businessDays(day, -1L).firstOrNull()

    internal fun workingDaysAfter(start: LocalDate, count: Int): LocalDate? =
        if (count > 0 && start < LocalDate.MAX) {
            businessDays(start.plusDays(1), 1L).drop(count - 1).firstOrNull()
        } else {
            null
        }

    private fun businessDays(first: LocalDate, step: Long): Sequence<LocalDate> {
        val edge = if (step > 0) LocalDate.MAX else LocalDate.MIN
        return generateSequence(first) { if (it == edge) null else it.plusDays(step) }
            .take(SEARCH_LIMIT)
            .takeWhile { it in known }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY && it !in closed }
    }

    companion object {
        // Fail closed on a corrupt all-holidays calendar, even if its declared range spans centuries.
        private const val SEARCH_LIMIT = 366

        fun office(
            coverage: ClosedRange<LocalDate>,
            residenceHolidays: Set<LocalDate>,
            authorityHolidays: Set<LocalDate>,
        ) = WorkingCalendar(coverage, residenceHolidays + authorityHolidays, electronic = false)

        fun registry(coverage: ClosedRange<LocalDate>, registryHolidays: Set<LocalDate>) =
            WorkingCalendar(coverage, registryHolidays, electronic = true)
    }
}
