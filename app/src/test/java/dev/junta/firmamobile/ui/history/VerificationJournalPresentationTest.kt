package dev.junta.firmamobile.ui.history

import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.history.OperationKind
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationJournalPresentationTest {
    @Test
    fun seededSnapshotsPreservePartitionCountsIdempotenceAndByteExactExport() {
        val random = Random(26012026)
        repeat(500) { case ->
            val journal = InMemoryOperationJournal(random.nextInt(1, InMemoryOperationJournal.MAX_CAPACITY + 1))
            repeat(random.nextInt(0, InMemoryOperationJournal.MAX_CAPACITY * 2 + 1)) {
                journal.append(
                    OperationKind.VERIFY,
                    LocalOutcome.entries.random(random),
                    Instant.ofEpochSecond(random.nextLong(-100, 101)),
                )
            }
            val snapshot = journal.snapshot()
            verifySnapshot(snapshot)
            // Also exercise a detached, deliberately unsorted input: wall time is never the sort key.
            verifySnapshot(OperationJournalSnapshot(snapshot.entries.shuffled(random)))
            assertEquals("case $case", snapshot.entries, journal.snapshot().entries)
        }
    }

    private fun verifySnapshot(snapshot: OperationJournalSnapshot) {
        val original = snapshot.entries.toList()
        val exported = OperationJournalJson.toUtf8(snapshot)
        val all = presentJournal(snapshot, VerificationJournalFilter.ALL)
        assertEquals(original.sortedByDescending { it.sequence }, all.rows)
        val partition = VerificationJournalFilter.entries.filterNot { it == VerificationJournalFilter.ALL }
            .flatMap { filter -> verifyFilter(snapshot, filter).rows }
        assertEquals(all.rows, partition.sortedByDescending { it.sequence })
        assertEquals(all.rows.size, partition.toSet().size)
        verifyFilter(snapshot, VerificationJournalFilter.ALL)
        assertEquals(original, snapshot.entries)
        assertArrayEquals(exported, OperationJournalJson.toUtf8(snapshot))
    }

    private fun verifyFilter(
        snapshot: OperationJournalSnapshot,
        filter: VerificationJournalFilter,
    ): VerificationJournalView {
        val expected = snapshot.entries.filter { entry -> includes(filter, entry) }
        val view = presentJournal(snapshot, filter)
        assertEquals(expected.sortedByDescending { it.sequence }, view.rows)
        assertTrue(view.rows.zipWithNext().all { (first, second) -> first.sequence > second.sequence })
        assertEquals(snapshot.entries.size, view.totalCount)
        assertEquals(expected.size, view.visibleCount)
        assertEquals(snapshot.entries.isEmpty(), view.isJournalEmpty)
        assertEquals(snapshot.entries.isNotEmpty() && expected.isEmpty(), view.isFilterEmpty)
        assertEquals(view, presentJournal(snapshot, filter))
        val filteredAgain = presentJournal(OperationJournalSnapshot(view.rows), filter)
        assertEquals(view.rows, filteredAgain.rows)
        assertEquals(view.visibleCount, filteredAgain.visibleCount)
        return view
    }

    private fun includes(filter: VerificationJournalFilter, entry: OperationJournalEntry): Boolean = when (filter) {
        VerificationJournalFilter.ALL -> true
        VerificationJournalFilter.COMPLETED -> entry.outcome == LocalOutcome.COMPLETED
        VerificationJournalFilter.CANCELLED -> entry.outcome == LocalOutcome.CANCELLED
        VerificationJournalFilter.FAILED -> entry.outcome == LocalOutcome.FAILED
    }

    @Test
    fun zeroMatchesAndAnEmptyJournalAreDistinctEvenAfterClear() {
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH)
        }
        val filtered = presentJournal(journal.snapshot(), VerificationJournalFilter.FAILED)
        assertEquals(VerificationJournalView(1, 0, false, true, emptyList()), filtered)
        journal.clear()
        val empty = presentJournal(journal.snapshot(), VerificationJournalFilter.FAILED)
        assertEquals(VerificationJournalView(0, 0, true, false, emptyList()), empty)
    }
}
