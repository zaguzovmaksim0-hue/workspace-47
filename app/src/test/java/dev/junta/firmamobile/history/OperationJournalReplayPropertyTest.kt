package dev.junta.firmamobile.history

import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationJournalReplayPropertyTest {
    @Test fun seededReplayExportsOnlyTheBoundedLocalMetadataInInsertionOrder() {
        val random = Random(904614)
        for (capacity in listOf(1, 7, 32, 64)) {
            val journal = InMemoryOperationJournal(capacity)
            val expected = mutableListOf<String>()
            var sequence = 0L
            repeat(360) {
                if (random.nextInt(70) == 0) {
                    journal.clear()
                    expected.clear()
                    sequence = 0
                } else {
                    val instant = Instant.ofEpochSecond(random.nextLong(-100_000, 100_000))
                    val kind = OperationKind.entries.random(random)
                    val outcome = LocalOutcome.entries.random(random)
                    journal.append(kind, outcome, instant)
                    sequence++
                    expected += """{"sequence":$sequence,"occurredAt":"$instant","kind":"$kind","outcome":"$outcome"}"""
                    if (expected.size > capacity) expected.removeAt(0)
                }
                val bytes = OperationJournalJson.toUtf8(journal.snapshot())
                assertTrue(bytes.size <= OperationJournalJson.MAX_EXPORT_BYTES)
                assertEquals(expected.joinToString(",", "{\"schemaVersion\":1,\"entries\":[", "]}\n"),
                    bytes.toString(Charsets.UTF_8))
            }
        }
    }
}
