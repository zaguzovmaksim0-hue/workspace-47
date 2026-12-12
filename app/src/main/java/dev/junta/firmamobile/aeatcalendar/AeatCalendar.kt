package dev.junta.firmamobile.aeatcalendar

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.IsoFields
import java.util.Collections

internal enum class AeatScope { AEAT_GENERAL, FORAL, REGIONAL_OR_LOCAL, SPECIAL_OR_UNKNOWN }

internal enum class AeatFrequency { MONTHLY, QUARTERLY, ANNUAL }

/** Only these fixed schedules are covered. A change of frequency or partial period needs a separate check. */
internal enum class AeatSchedule(val form: String, val frequency: AeatFrequency, val acceptsDebit: Boolean) {
    M303_MONTHLY("303", AeatFrequency.MONTHLY, true),
    M303_QUARTERLY("303", AeatFrequency.QUARTERLY, true),
    M130_QUARTERLY("130", AeatFrequency.QUARTERLY, true),
    M111_MONTHLY("111", AeatFrequency.MONTHLY, true),
    M111_QUARTERLY("111", AeatFrequency.QUARTERLY, true),
    M115_MONTHLY("115", AeatFrequency.MONTHLY, true),
    M115_QUARTERLY("115", AeatFrequency.QUARTERLY, true),
    M349_MONTHLY("349", AeatFrequency.MONTHLY, false),
    M349_QUARTERLY("349", AeatFrequency.QUARTERLY, false),
    M390("390", AeatFrequency.ANNUAL, false),
    M190("190", AeatFrequency.ANNUAL, false),
    M180("180", AeatFrequency.ANNUAL, false),
    RENTA_100("100", AeatFrequency.ANNUAL, true),
}

/** STANDARD covers the full payment or, for Renta with instalments, at least the first instalment. */
internal enum class AeatDebit { NONE, STANDARD, RENTA_SECOND_ONLY }

internal data class AeatSelection(val schedule: AeatSchedule, val debit: AeatDebit = AeatDebit.NONE) {
    init {
        require(debit == AeatDebit.NONE || schedule.acceptsDebit) { "No direct debit for this schedule" }
        require(debit != AeatDebit.RENTA_SECOND_ONLY || schedule == AeatSchedule.RENTA_100) {
            "Second instalment only applies to Renta 100"
        }
    }
}

internal enum class AeatClosing { DIRECT_DEBIT, RENTA_SECOND_ONLY, FILING }

/** [periodEnd] is the final month of the *tax period*, not the month containing the deadline. */
internal data class AeatDeadline(
    val schedule: AeatSchedule,
    val periodEnd: YearMonth,
    val closing: AeatClosing,
    val date: LocalDate,
) {
    val periodLabel: String
        get() = when (schedule.frequency) {
            AeatFrequency.MONTHLY -> periodEnd.toString()
            AeatFrequency.QUARTERLY -> "${periodEnd.get(IsoFields.QUARTER_OF_YEAR)}T ${periodEnd.year}"
            AeatFrequency.ANNUAL -> periodEnd.year.toString()
        }
}

/**
 * National reference dates only, not an assessment of liability. Select the applicable forms explicitly.
 * The inclusive interval filters each closing independently. A debit entry means the last day to FILE
 * with that instruction, never when the bank will charge. The ordinary filing reference stays visible.
 * Reject mixed schedules, territorial adjustments and dates outside the checked calendar, even partially.
 */
internal class AeatCalendar(
    scope: AeatScope,
    selections: Set<AeatSelection>,
    fromInclusive: LocalDate,
    throughInclusive: LocalDate,
) {
    val deadlines: List<AeatDeadline>

    init {
        require(fromInclusive <= throughInclusive) { "Inverted deadline range" }
        require(fromInclusive.year == AeatCalendar2026.YEAR && throughInclusive.year == AeatCalendar2026.YEAR) {
            "Only filing dates in the 2026 edition are available"
        }
        val selected = selections.toList()
        require(selected.isNotEmpty() && selected.distinctBy { it.schedule.form }.size == selected.size) {
            "Select one schedule for each applicable form"
        }
        val events = selected.flatMap { AeatCalendar2026.deadlines(scope, it) }
            .filter { it.date in fromInclusive..throughInclusive }
            .sortedWith(compareBy({ it.date }, { it.schedule.form }, { it.periodEnd }, { it.closing }))
        deadlines = Collections.unmodifiableList(events)
    }
}
