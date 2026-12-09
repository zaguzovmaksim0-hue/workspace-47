package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt.Entry
import dev.junta.firmamobile.afirma.servlet.NativeBatchReceipt.Origin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class Wave17BatchSummaryTest {
    private val known = linkedMapOf(
        "DONE_AND_SAVED" to BatchDisplayStatus.DONE,
        "OK" to BatchDisplayStatus.OK,
        "DONE_BUT_NOT_SAVED_YET" to BatchDisplayStatus.PENDING,
        "DONE_BUT_SAVED_SKIPPED" to BatchDisplayStatus.SAVE_SKIPPED,
        "DONE_BUT_ERROR_SAVING" to BatchDisplayStatus.SAVE_FAILED,
        "ERROR_PRE" to BatchDisplayStatus.PRE_FAILED,
        "ERROR_POST" to BatchDisplayStatus.POST_FAILED,
        "SKIPPED" to BatchDisplayStatus.SKIPPED,
        "NOT_STARTED" to BatchDisplayStatus.NOT_STARTED,
        "NP" to BatchDisplayStatus.NOT_STARTED,
        "SAVE_ROLLBACKED" to BatchDisplayStatus.ROLLBACK,
        "KO" to BatchDisplayStatus.FAILED,
    )
    private val completed = setOf("DONE_AND_SAVED", "OK")

    @Test
    fun everyKnownCodeHasExactlyOneExpectedCategoryAndHumanStatus() {
        known.forEach { (code, status) ->
            val summary = NativeBatchSummary(receipt(listOf(code)))
            assertEquals(code, status, summary.rows.single().status)
            assertEquals(code, if (code in completed) 1 else 0, summary.completedCount)
            assertEquals(code, if (code in completed) 0 else 1, summary.attentionCount)
            assertEquals(code, 0, summary.unknownCount)
        }
    }

    @Test
    fun okHasExplicitUnconfirmedSaveTextAndUnknownIsNotSuccessOrFailure() {
        val summary = NativeBatchSummary(receipt(listOf("OK", "FUTURE_STATUS", "DONE", "OK_UNKNOWN")))
        assertEquals(1, summary.completedCount)
        assertEquals(0, summary.attentionCount)
        assertEquals(3, summary.unknownCount)
        assertEquals(R.string.wave17_batch_status_ok, summary.rows.first().status.textResource)
        summary.rows.drop(1).forEach {
            assertEquals(BatchDisplayStatus.UNKNOWN, it.status)
            assertEquals(R.string.wave17_batch_status_unknown, it.status.textResource)
        }
    }

    @Test
    fun seededBatchesOfEveryAllowedSizeConserveCountsAndPreserveExactOrder() {
        val random = Random(1702)
        val codes = known.keys.toList() + listOf("NEW_STATUS", "UNKNOWN", "OK_UNKNOWN")
        for (size in 1..32) {
            repeat(40) {
                val sequence = List(size) { codes[random.nextInt(codes.size)] }
                val receipt = receipt(sequence, if (random.nextBoolean()) Origin.LOCAL else Origin.SERVICE)
                val summary = NativeBatchSummary(receipt)
                assertEquals(sequence.count { it in completed }, summary.completedCount)
                assertEquals(sequence.count { it in known && it !in completed }, summary.attentionCount)
                assertEquals(sequence.count { it !in known }, summary.unknownCount)
                assertEquals(size, summary.completedCount + summary.attentionCount + summary.unknownCount)
                assertEquals(receipt.entries, summary.rows.map { it.entry })
                assertEquals(sequence, summary.rows.map { it.entry.statusCode })
            }
        }
    }

    private fun receipt(codes: List<String>, origin: Origin = Origin.SERVICE) =
        NativeBatchReceipt(origin, codes.mapIndexed { index, code ->
            Entry("Document ${index % 3}", code, "Description $index")
        })
}
