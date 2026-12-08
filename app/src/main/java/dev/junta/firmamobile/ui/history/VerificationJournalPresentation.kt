package dev.junta.firmamobile.ui.history

import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationJournalSnapshot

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
    val rows = snapshot.entries.filter(filter::matches).sortedByDescending { it.sequence }
    return VerificationJournalView(
        totalCount = snapshot.entries.size,
        visibleCount = rows.size,
        isJournalEmpty = snapshot.entries.isEmpty(),
        isFilterEmpty = snapshot.entries.isNotEmpty() && rows.isEmpty(),
        rows = rows,
    )
}
