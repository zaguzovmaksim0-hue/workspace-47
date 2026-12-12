package dev.junta.firmamobile.silencio

import java.time.DayOfWeek
import java.time.LocalDate

private const val CERTIFICATE_DAYS = 15
private const val MAX_LOOKAHEAD = 366

/**
 * A confirmed inclusive calendar span for this procedure. Supply the union of applicable
 * national, regional and local closures under art. 30.6, or the applicable special calendar.
 * If any relevant calendar is missing, pass null to assessSilence instead.
 */
internal class SilenceCalendar(
    from: LocalDate,
    through: LocalDate,
    nonWorkingDates: Set<LocalDate>,
) {
    private val covered = from.toEpochDay()..through.toEpochDay()
    private val closed = nonWorkingDates.toSet()

    fun rollForward(date: LocalDate): LocalDate? = businessDate(date.toEpochDay(), 1)

    fun certificateDue(trigger: LocalDate): LocalDate? = businessDate(trigger.toEpochDay() + 1, CERTIFICATE_DAYS)

    private fun businessDate(first: Long, count: Int): LocalDate? {
        var remaining = count
        for (offset in 0L until MAX_LOOKAHEAD) {
            val epochDay = first + offset
            if (epochDay !in covered) break
            val day = LocalDate.ofEpochDay(epochDay)
            if (day.dayOfWeek !in WEEKEND && day !in closed) remaining--
            if (remaining == 0) return day
        }
        return null
    }

    private companion object {
        val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    }
}
