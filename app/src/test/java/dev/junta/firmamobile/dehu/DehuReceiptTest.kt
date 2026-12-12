package dev.junta.firmamobile.dehu

import java.time.Instant
import java.util.Collections
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DehuReceiptTest {
    private val stamp = Instant.parse("2026-02-25T08:34:00Z")
    private val notice = DehuNotice(DehuRoute.MANDATORY, stamp, DehuClock.MADRID)
    private val cutoff = Instant.parse("2026-03-07T23:00:00Z")
    private val later = cutoff.plusSeconds(86400)

    @Test
    fun formalAccessAndExpressRefusalRemainFinalEvenAfterTheTenthDay() {
        for (kind in listOf(DehuOutcome.ACCESSED, DehuOutcome.EXPRESS_REJECTION)) {
            val event = DehuReceipt(kind, cutoff.minusNanos(1))
            assertEquals(DehuState.Confirmed(event), DehuTimeline.evaluate(notice, event.at, listOf(event)))
            assertEquals(DehuState.Confirmed(event), DehuTimeline.evaluate(notice, later, listOf(event)))
            val optional = notice.copy(route = DehuRoute.NOT_CHOSEN, issuerClock = null)
            assertEquals(DehuState.Confirmed(event), DehuTimeline.evaluate(optional, later, listOf(event)))
        }
    }

    @Test
    fun onlyARecordedExpiryConfirmsAnUnreadNoticeAndLaterEventsDoNotReopenIt() {
        val expiry = DehuReceipt(DehuOutcome.EXPIRED, cutoff)
        val laterAccess = DehuReceipt(DehuOutcome.ACCESSED, later)
        assertTrue(DehuTimeline.evaluate(notice, later) is DehuState.PresumedRejection)
        assertEquals(DehuState.Confirmed(expiry), DehuTimeline.evaluate(notice, cutoff, listOf(expiry)))
        assertEquals(DehuState.Confirmed(expiry), DehuTimeline.evaluate(notice, later, listOf(laterAccess, expiry)))
    }

    @Test
    fun aDatedReceiptOutranksAnEstimateEvenWithAnUnknownClockOrNoDepositStamp() {
        val access = DehuReceipt(DehuOutcome.ACCESSED, later)
        val partial = notice.copy(dehuAvailableAt = null, issuerClock = null, route = DehuRoute.UNKNOWN)
        val unresolved = notice.copy(unresolvedIncident = true)
        for (input in listOf(notice, partial, unresolved)) {
            assertEquals(DehuState.Confirmed(access), DehuTimeline.evaluate(input, later, listOf(access)))
        }
    }

    @Test
    fun unsuccessfulPostalDeliveryPublishedInTeuIsNotElectronicExpiry() {
        val postal = notice.copy(route = DehuRoute.POSTAL_COPY)
        val teu = DehuReceipt(DehuOutcome.EXPIRED_TEU, cutoff)
        val delivered = DehuReceipt(DehuOutcome.POSTAL_DELIVERY, stamp.minusSeconds(60))
        val read = DehuReceipt(DehuOutcome.ACCESSED, stamp)
        assertEquals(DehuState.Confirmed(teu), DehuTimeline.evaluate(postal, later, listOf(teu)))
        assertEquals(DehuState.Confirmed(delivered), DehuTimeline.evaluate(postal, later, listOf(read, delivered)))
        assertEquals(
            DehuState.Review(DehuIssue.CONFLICTING_ROUTE),
            DehuTimeline.evaluate(postal, later, listOf(DehuReceipt(DehuOutcome.EXPIRED, cutoff))),
        )
        assertEquals(
            DehuState.Review(DehuIssue.CONFLICTING_ROUTE),
            DehuTimeline.evaluate(notice.copy(route = DehuRoute.COMMUNICATION), later, listOf(read)),
        )
    }

    @Test
    fun futureConflictingAndImpossibleReceiptsAreNotCollapsedIntoAFalseDecision() {
        val read = DehuReceipt(DehuOutcome.ACCESSED, stamp)
        val refused = DehuReceipt(DehuOutcome.EXPRESS_REJECTION, stamp)
        val cases = listOf(
            listOf(read, refused) to DehuIssue.CONFLICTING_RECEIPTS,
            listOf(refused, read) to DehuIssue.CONFLICTING_RECEIPTS,
            listOf(read.copy(at = stamp.minusNanos(1))) to DehuIssue.BEFORE_AVAILABILITY,
            listOf(read.copy(at = later.plusNanos(1))) to DehuIssue.FUTURE_TIMESTAMP,
        )
        for ((evidence, issue) in cases) {
            assertEquals(DehuState.Review(issue), DehuTimeline.evaluate(notice, later, evidence))
        }
    }

    @Test
    fun anOfficialPendingObservationCanBeStaleButNeverExtendsAWindowByItself() {
        val read = DehuReceipt(DehuOutcome.ACCESSED, cutoff.minusSeconds(60))
        val evidence = listOf(read)
        val conflict = DehuState.Review(DehuIssue.CONFLICTING_PENDING)

        assertEquals(DehuState.Confirmed(read), DehuTimeline.evaluate(notice, later, evidence, pendingAt = stamp))
        assertEquals(conflict, DehuTimeline.evaluate(notice, later, evidence, pendingAt = read.at))
        assertEquals(conflict, DehuTimeline.evaluate(notice, later, pendingAt = cutoff))
        assertTrue(DehuTimeline.evaluate(notice, later, pendingAt = stamp) is DehuState.PresumedRejection)
        assertEquals(
            DehuState.Review(DehuIssue.FUTURE_TIMESTAMP),
            DehuTimeline.evaluate(notice, cutoff, pendingAt = later),
        )
        assertEquals(
            DehuState.Review(DehuIssue.BEFORE_AVAILABILITY),
            DehuTimeline.evaluate(notice, cutoff, pendingAt = stamp.minusSeconds(1)),
        )
    }

    @Test
    fun expiryBeforeTheEndOfDayTenOrBeforeAConfirmedExtensionNeedsReview() {
        val premature = DehuReceipt(DehuOutcome.EXPIRED, cutoff.minusNanos(1))
        val atCutoff = premature.copy(at = cutoff)
        val extended = notice.copy(issuerLastDay = cutoff.atZone(DehuClock.MADRID.zone).toLocalDate())
        val conflict = DehuState.Review(DehuIssue.CONFLICTING_DATE)

        assertEquals(conflict, DehuTimeline.evaluate(notice, later, listOf(premature)))
        assertEquals(conflict, DehuTimeline.evaluate(extended, later, listOf(atCutoff)))
        assertEquals(DehuState.Confirmed(atCutoff), DehuTimeline.evaluate(notice, later, listOf(atCutoff)))
    }

    @Test
    fun seededFirstReceiptIsOrderIndependentIdempotentAndAbsorbing() {
        val random = Random(203202144L)
        repeat(1024) {
            val at = stamp.plusSeconds(random.nextInt(500_000).toLong())
            val outcome = if (random.nextBoolean()) DehuOutcome.ACCESSED else DehuOutcome.EXPRESS_REJECTION
            val first = DehuReceipt(outcome, at)
            val history = mutableListOf(first, first, DehuReceipt(DehuOutcome.EXPIRED, cutoff))
            repeat(random.nextInt(8)) {
                history.add(DehuReceipt(DehuOutcome.ACCESSED, at.plusSeconds(1L + random.nextInt(200_000))))
            }
            Collections.shuffle(history, random)

            val confirmed = DehuState.Confirmed(first)
            assertEquals(confirmed, DehuTimeline.evaluate(notice, at, listOf(first)))
            assertEquals(confirmed, DehuTimeline.evaluate(notice, cutoff, history))
            assertEquals(confirmed, DehuTimeline.evaluate(notice, later, history.reversed()))
        }
    }
}
