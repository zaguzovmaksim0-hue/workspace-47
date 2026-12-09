package dev.junta.firmamobile.ui.history

import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.history.OperationKind
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Relative days use the same local calendar as the journal headings, never a 24-hour window. */
internal sealed interface JournalDayFilter {
    data object All : JournalDayFilter
    data object Today : JournalDayFilter
    data object Yesterday : JournalDayFilter
    data class Date(val value: LocalDate) : JournalDayFilter

    fun matches(entry: OperationJournalEntry, zone: ZoneId, today: LocalDate): Boolean = when (this) {
        All -> true
        Today -> journalLocalTime(entry, zone)?.toLocalDate() == today
        Yesterday -> journalLocalTime(entry, zone)?.toLocalDate() == today.minusDays(1)
        is Date -> journalLocalTime(entry, zone)?.toLocalDate() == value
    }
}

internal data class JournalFilters(
    val outcome: VerificationJournalFilter = VerificationJournalFilter.ALL,
    val day: JournalDayFilter = JournalDayFilter.All,
    val kind: OperationKind? = null,
)

internal fun journalLocalTime(entry: OperationJournalEntry, zone: ZoneId): LocalDateTime? =
    try {
        LocalDateTime.ofInstant(entry.occurredAt, zone)
    } catch (_: DateTimeException) {
        null
    }

internal fun journalAvailableDates(snapshot: OperationJournalSnapshot, zone: ZoneId): List<LocalDate> =
    snapshot.entries.mapNotNull { journalLocalTime(it, zone)?.toLocalDate() }.distinct().sortedDescending()
