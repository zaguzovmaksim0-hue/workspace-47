package dev.junta.firmamobile.ui.history

import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationJournalSnapshot

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

internal enum class VerificationJournalFilter(private val outcome: LocalOutcome?) {
    ALL(null),
    COMPLETED(LocalOutcome.COMPLETED),
    CANCELLED(LocalOutcome.CANCELLED),
    FAILED(LocalOutcome.FAILED),
    ;

    fun matches(entry: OperationJournalEntry): Boolean = outcome == null || entry.outcome == outcome
}

internal data class VerificationJournalView(
    val totalCount: Int,
    val visibleCount: Int,
    val isJournalEmpty: Boolean,
    val isFilterEmpty: Boolean,
    val rows: List<OperationJournalEntry>,
)

/** Presentation only: the detached snapshot and its oldest-first JSON export remain unchanged. */
internal fun presentJournal(
    snapshot: OperationJournalSnapshot,
    filter: VerificationJournalFilter,
): VerificationJournalView {
    return journalView(snapshot, snapshot.entries, filter)
}

private fun journalView(
    snapshot: OperationJournalSnapshot,
    dayEntries: List<OperationJournalEntry>,
    filter: VerificationJournalFilter,
): VerificationJournalView {
    val rows = dayEntries.filter(filter::matches).sortedByDescending { it.sequence }
    return VerificationJournalView(
        totalCount = snapshot.entries.size,
        visibleCount = rows.size,
        isJournalEmpty = snapshot.entries.isEmpty(),
        isFilterEmpty = snapshot.entries.isNotEmpty() && rows.isEmpty(),
        rows = rows,
    )
}

internal data class JournalDatedRow(
    val entry: OperationJournalEntry,
    val localTime: LocalDateTime?,
    val heading: LocalDate?,
    val repeatDate: Boolean,
)

internal data class JournalListPresentation(
    val view: VerificationJournalView,
    val counts: Map<VerificationJournalFilter, Int>,
    val rows: List<JournalDatedRow>,
)

/** Sequence, not the device clock, defines newest first. Never regroup non-contiguous days
 * after a clock change: spell out the date on returning rows instead of duplicating a heading. */
internal fun presentJournalList(
    snapshot: OperationJournalSnapshot,
    filter: VerificationJournalFilter,
    zone: ZoneId,
): JournalListPresentation {
    return presentJournalList(snapshot, filter, zone, JournalDayFilter.All, LocalDate.now(zone))
}

internal fun presentJournalList(
    snapshot: OperationJournalSnapshot,
    filter: VerificationJournalFilter,
    zone: ZoneId,
    day: JournalDayFilter,
    today: LocalDate,
): JournalListPresentation {
    val dayEntries = snapshot.entries.filter { day.matches(it, zone, today) }
    val view = journalView(snapshot, dayEntries, filter)
    val counts = VerificationJournalFilter.entries.associateWith { dayEntries.count(it::matches) }
    val seenDays = mutableSetOf<LocalDate>()
    var previousDay: LocalDate? = null
    var repeatedDay = false
    val rows = view.rows.map { entry ->
        val local = journalLocalTime(entry, zone)
        val day = local?.toLocalDate()
        val first = day != null && seenDays.add(day)
        if (day != previousDay) repeatedDay = day != null && !first
        previousDay = day
        JournalDatedRow(entry, local, day.takeIf { first }, repeatedDay)
    }
    return JournalListPresentation(view, counts, rows)
}
