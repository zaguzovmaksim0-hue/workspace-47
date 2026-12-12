package dev.junta.firmamobile.recursos

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.MonthDay

internal enum class CalendarScope { RESIDENCE_AND_AUTHORITY, ELECTRONIC_REGISTRY, COURT }

/**
 * Caller attests dated coverage of ALL applicable closures, including national, regional and local
 * holidays. Pass no calendar if coverage is unknown. Only the expiry and its roll-forward need
 * coverage: whole-month periods do not discount individual holidays in the intervening months.
 */
internal class FilingCalendar private constructor(
    val scope: CalendarScope,
    coverage: ClosedRange<LocalDate>,
    holidays: Set<LocalDate>,
) {
    private val covered = coverage.start..coverage.endInclusive
    private val closed = holidays.toSet()

    internal fun firstOpenOnOrAfter(nominal: LocalDate): LocalDate? =
        generateSequence(nominal) { if (it == LocalDate.MAX) null else it.plusDays(1) }
            .take(MAX_DATES_CHECKED)
            .takeWhile { it in covered }
            .firstOrNull { it.isOpen() }

    private fun LocalDate.isOpen(): Boolean =
        dayOfWeek != DayOfWeek.SATURDAY && dayOfWeek != DayOfWeek.SUNDAY &&
            this !in closed && (scope != CalendarScope.COURT || !isCourtRecess())

    // LOPJ arts. 182–185; LEC arts. 130/133. Winter recess affects the last day, not whole months.
    private fun LocalDate.isCourtRecess(): Boolean =
        month == Month.AUGUST || MonthDay.from(this) >= WINTER_START || MonthDay.from(this) <= WINTER_END

    companion object {
        private const val MAX_DATES_CHECKED = 62
        private val WINTER_START = MonthDay.of(Month.DECEMBER, 24)
        private val WINTER_END = MonthDay.of(Month.JANUARY, 6)

        // LPAC art. 30.6: if either calendar is closed, the date is not a working day.
        fun administrative(
            commonCoverage: ClosedRange<LocalDate>,
            residence: Set<LocalDate>,
            authority: Set<LocalDate>,
        ) = FilingCalendar(CalendarScope.RESIDENCE_AND_AUTHORITY, commonCoverage, residence + authority)

        // LPAC art. 31.3: the electronic registry has its own single applicable calendar.
        fun registry(coverage: ClosedRange<LocalDate>, holidays: Set<LocalDate>) =
            FilingCalendar(CalendarScope.ELECTRONIC_REGISTRY, coverage, holidays)

        fun court(coverage: ClosedRange<LocalDate>, holidays: Set<LocalDate>) =
            FilingCalendar(CalendarScope.COURT, coverage, holidays)
    }
}
