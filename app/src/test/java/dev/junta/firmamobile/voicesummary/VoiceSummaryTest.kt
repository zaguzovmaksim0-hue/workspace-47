package dev.junta.firmamobile.voicesummary

import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.random.Random

class VoiceSummaryTest {
    private val voice = VoiceSummary(Locale.ENGLISH)
    private val madrid = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 3, 29)
    private val start = today.atStartOfDay(madrid).toInstant()

    private fun validity(end: Instant, now: Instant = start) =
        CertificateValidityPresentation.evaluate(start, end, now, madrid)

    @Test
    fun expiryIsInclusiveAndLocalMidnightNeedNotBeTwentyFourHoursAway() {
        val tomorrow = today.plusDays(1).atStartOfDay(madrid).toInstant()
        assertEquals(23 * 3600L, tomorrow.epochSecond - start.epochSecond)
        assertEquals(
            "Certificate locked. Expires tomorrow.",
            voice.certificate(CertificateAccess.LOCKED, validity(tomorrow)),
        )
        val unlocked = CertificateAccess.UNLOCKED
        assertEquals("Certificate unlocked. Expires today.", voice.certificate(unlocked, validity(start)))
        assertEquals(
            "Certificate unlocked. Expired. Choose another certificate.",
            voice.certificate(unlocked, validity(start, start.plusNanos(1))),
        )
        assertTrue(voice.certificate(unlocked, validity(start, start.minusNanos(1))).contains("Not yet valid."))
    }

    @Test
    fun aSelectionChangeCannotLeakOldDatesOrInventSigningEligibility() {
        val expired = validity(start, start.plusSeconds(1))
        assertEquals("No certificate selected.", voice.certificate(CertificateAccess.NONE, expired))
        assertEquals(
            "Certificate locked. Dates unavailable.",
            voice.certificate(CertificateAccess.LOCKED, null),
        )
        val later = validity(today.plusDays(31).atStartOfDay(madrid).toInstant())
        assertEquals(
            "Certificate unlocked. Within its validity period.",
            voice.certificate(CertificateAccess.UNLOCKED, later),
        )
        val invalidCount = validity(start).copy(daysRemaining = Long.MAX_VALUE)
        assertTrue(voice.certificate(CertificateAccess.LOCKING, invalidCount).contains("Dates unavailable."))
    }

    @Test
    fun accessAndExpiryAreBothSpokenWithoutIdentityOrFingerprint() {
        val random = Random(38114)
        repeat(400) {
            val days = random.nextInt(2, 31)
            val end = today.plusDays(days.toLong()).atStartOfDay(madrid).toInstant()
            for (access in CertificateAccess.entries - CertificateAccess.NONE) {
                val summary = voice.certificate(access, validity(end))
                assertTrue(summary, summary.endsWith("Expires in $days days."))
                assertEquals(listOf(days), summary.numbers())
            }
        }
    }

    @Test
    fun consentNeverSoundsLikeCompletionAndCountsAreBounded() {
        for (size in listOf(1, 8, 32, 128)) {
            val review = voice.batchReview(size)
            assertEquals(listOf(size), review.numbers())
            assertTrue(review.contains("Check each document and the recipient before signing."))
        }
        for (invalid in listOf(Int.MIN_VALUE, -1, 0, 129, Int.MAX_VALUE)) {
            assertEquals("Check the batch size before signing.", voice.batchReview(invalid))
        }
        assertEquals("Batch result unavailable. Check the portal receipt.", voice.batch(emptyList()))
        val excessive = object : AbstractList<BatchItem>() {
            override val size = Int.MAX_VALUE
            override fun get(index: Int): BatchItem = error("Must not traverse oversized input")
        }
        assertEquals(voice.batch(emptyList()), voice.batch(excessive))
    }

    @Test
    fun unknownRollbackAndDeferredSaveAreNotSuccessfulOrSafeToRepeat() {
        val items = listOf("DONE_AND_SAVED", "OK", "SAVE_ROLLBACKED", "DONE_BUT_NOT_SAVED_YET", "KO", "NP", "?")
        assertEquals(
            "Batch. Completed: 2 of 7. Saving unconfirmed: 2. Failed: 1. Skipped: 1. Unknown: 1. " +
                "Check the portal receipt before repeating.",
            voice.batch(items.map(BatchItem::fromCode)),
        )
        assertEquals(
            "Batch. Completed: 1 of 1. This does not confirm delivery.",
            voice.batch(listOf(BatchItem.COMPLETE)),
        )
    }

    @Test
    fun everyNativeStatusHasAnExactClassAndNoGuessingFromSimilarCodes() {
        val groups = mapOf(
            BatchItem.COMPLETE to listOf("DONE_AND_SAVED", "OK"),
            BatchItem.UNSAVED to listOf(
                "DONE_BUT_NOT_SAVED_YET", "DONE_BUT_SAVED_SKIPPED", "DONE_BUT_ERROR_SAVING", "SAVE_ROLLBACKED",
            ),
            BatchItem.FAILED to listOf("ERROR_POST", "ERROR_PRE", "KO"),
            BatchItem.SKIPPED to listOf("SKIPPED", "NOT_STARTED", "NP"),
            BatchItem.UNKNOWN to listOf(null, "", "ok", "OK ", "OK\u0000", "OK\u202e", "x".repeat(100_000)),
        )
        groups.forEach { (expected, codes) -> codes.forEach { assertEquals(expected, BatchItem.fromCode(it)) } }
    }

    @Test
    fun batchCountsAreOrderIndependentAndEachDocumentIsCountedOnce() {
        val random = Random(38216)
        repeat(500) {
            val items = List(random.nextInt(1, 129)) { BatchItem.entries.random(random) }
            val summary = voice.batch(items)
            assertEquals(voice.batch(items.shuffled(random)), summary)
            val numbers = summary.numbers()
            assertEquals(items.count { it == BatchItem.COMPLETE }, numbers.first())
            assertEquals(items.size, numbers[1])
            assertEquals(items.size, numbers.first() + numbers.drop(2).sum())
            assertEquals(items.all { it == BatchItem.COMPLETE }, summary.contains("does not confirm delivery"))
            assertFalse(summary.contains(": 0."))
        }
    }

    @Test
    fun aClockRollbackDoesNotChangeWhichOperationWasLastAndTimesAreNotSpoken() {
        val journal = InMemoryOperationJournal()
        assertEquals("Local history is empty.", voice.history(journal.snapshot()))
        journal.append(OperationKind.SIGN, LocalOutcome.COMPLETED, Instant.MAX)
        journal.append(OperationKind.BATCH, LocalOutcome.CANCELLED, Instant.EPOCH)
        journal.append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.MIN)
        val state = journal.snapshot()
        assertEquals(
            "Local history. Showing 3 of 3. Failed: 1. Cancelled: 1. Latest: verification. Failed.",
            voice.history(state),
        )
        val completed = voice.history(state, LocalOutcome.COMPLETED)
        assertTrue(completed.contains("Showing 1 of 3."))
        assertTrue(completed.endsWith("Latest: signing. Completed here. This does not confirm delivery."))
        journal.clear()
        assertEquals("Local history is empty.", voice.history(journal.snapshot()))
        assertEquals(completed, voice.history(state, LocalOutcome.COMPLETED))
    }

    @Test
    fun finishingVerificationDoesNotMeanPassingIt() {
        val journal = InMemoryOperationJournal(1)
        journal.append(OperationKind.SIGN, LocalOutcome.CANCELLED, start)
        journal.append(OperationKind.VERIFY, LocalOutcome.COMPLETED, start)
        val snapshot = journal.snapshot()
        assertEquals(
            "Local history. Showing 1 of 1. Latest: verification. Completed here. Check the verdict.",
            voice.history(snapshot),
        )
        assertEquals(
            "No local operations match this filter.",
            voice.history(snapshot, LocalOutcome.CANCELLED),
        )
    }
}

private fun String.numbers(): List<Int> = Regex("[0-9]+").findAll(this).map { it.value.toInt() }.toList()
