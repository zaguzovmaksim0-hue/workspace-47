package dev.junta.firmamobile.docintel

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfReadLimitsTest {
    @Test fun exactBudgetBoundaryAndParentCancellationAreDifferent() {
        val job = Job()
        var clock = Long.MAX_VALUE - 2_000L
        val budget = PdfReadBudget(job) { clock }
        clock += PdfLimits.TIME_MS * 1_000_000L - 1
        budget.checkpoint()
        clock++
        assertEquals(PdfRead.Refusal.TIMEOUT, assertThrows(PdfReadStop::class.java) { budget.checkpoint() }.reason)
        job.cancel()
        assertThrows(CancellationException::class.java) { budget.checkpoint() }
        PdfReadBudget(EmptyCoroutineContext).checkpoint()
    }

    @Test fun totalCharacterBudgetIsIndependentOfChunkAndPageBoundaries() {
        val random = Random(0x6405)
        repeat(32) {
            var length = 0
            var delivered = 0
            val page = CharArray(PdfLimits.PAGE_CHARS) { 'A' }
            BoundedPageWriter { _, text -> delivered += text.length }.use { writer ->
                while (length < PdfLimits.TOTAL_CHARS) {
                    val n = minOf(random.nextInt(4_000, page.size + 1), PdfLimits.TOTAL_CHARS - length)
                    val cut = random.nextInt(0, n + 1)
                    writer.write(page, 0, cut)
                    writer.write(page, cut, n - cut)
                    length += n
                    writer.deliver(1)
                }
                assertEquals(PdfLimits.TOTAL_CHARS, delivered)
                assertEquals(PdfRead.Refusal.LIMIT, assertThrows(PdfReadStop::class.java) {
                    writer.write(page, 0, 1)
                }.reason)
            }
        }
    }

    @Test fun positivePageCountAndTextPageCoverageAreRequired() {
        for ((pages, count) in listOf(0 to 0, 1 to 0, 4 to 5, (PdfLimits.PAGES + 1) to 1)) {
            assertThrows(IllegalArgumentException::class.java) { PdfRead.Complete(pages, count) }
        }
        assertTrue(PdfRead.Complete(2, 1).textPages < 2)
    }
}
