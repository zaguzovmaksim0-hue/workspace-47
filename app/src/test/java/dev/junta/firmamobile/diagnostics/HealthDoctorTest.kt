package dev.junta.firmamobile.diagnostics

import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.history.OperationKind
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HealthDoctorTest {
    private val now = Instant.parse("2030-05-13T09:00:00Z")

    @Test
    fun onlyCompletedSignaturesAreCountedAndEvenOneErrorSuppressesTheReview() {
        val all = OperationKind.entries.mapIndexed { index, kind ->
            OperationJournalEntry(index.toLong() + 1, now, kind, LocalOutcome.COMPLETED)
        }
        val good = OperationJournalSnapshot(all)
        assertEquals(4, reviewStats(good, false).successfulSignatures)
        val failure = OperationJournalEntry(15, now, OperationKind.VERIFY, LocalOutcome.FAILED)
        val state = reviewStats(OperationJournalSnapshot(all + failure), false)
        assertFalse(ReviewPromptPolicy.evaluate(state, now).shouldPrompt)
        assertFalse(ReviewPromptPolicy.evaluate(reviewStats(good, true), now).shouldPrompt)
    }

    @Test
    fun diagnosticsNeverExportRawRecordTextOrReceiverValues() {
        val random = Random(409)
        repeat(75) {
            val text = "private-${random.nextLong()}@example.invalid"
            val report = checkNotNull(supportReport(35, null, listOf(text)))
            assertFalse(text in report)
            assertFalse("private-" in report)
        }
    }
}
