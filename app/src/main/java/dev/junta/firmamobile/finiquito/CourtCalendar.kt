package dev.junta.firmamobile.finiquito

import java.time.DayOfWeek
import java.time.LocalDate

internal sealed interface Challenge {
    /** Original dismissal contest window, not a wage claim. Never use after suspension or conciliation. */
    data class InitialDeadline(val lastDay: LocalDate) : Challenge
    data object CalendarNeeded : Challenge
    data object NotApplicable : Challenge
}

/**
 * Supply the complete holiday set at the competent court's seat for the declared interval.
 * ET art. 59 (formerly 59.3); LRJS arts. 43.4, 65, 103.1 (BOE-A-2011-15936).
 * The dismissal exception means no blanket August or Christmas recess. A conciliation
 * request can suspend the clock: this computes only the original, uninterrupted deadline.
 */
internal class CourtCalendar(
    private val coveredFrom: LocalDate,
    private val coveredThrough: LocalDate,
    holidays: Set<LocalDate>,
) {
    init {
        require(coveredFrom <= coveredThrough && holidays.size <= MAX_HOLIDAYS)
        require(holidays.all { it in coveredFrom..coveredThrough })
    }

    private val excluded = holidays.toSet()

    internal fun initialDeadline(job: Employment): Challenge {
        var counted = 0
        for (offset in 1L..MAX_LOOKAHEAD) {
            val date = job.lastDay.plusDays(offset)
            if (date !in coveredFrom..coveredThrough) break
            val weekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
            if (!weekend && date !in excluded) counted++
            if (counted == BUSINESS_DAYS) return Challenge.InitialDeadline(date)
        }
        return Challenge.CalendarNeeded
    }

    private companion object {
        const val MAX_HOLIDAYS = 2048
        const val MAX_LOOKAHEAD = 90L
        const val BUSINESS_DAYS = 20
    }
}
