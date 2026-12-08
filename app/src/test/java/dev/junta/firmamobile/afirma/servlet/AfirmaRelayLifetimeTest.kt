package dev.junta.firmamobile.afirma.servlet

import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaRelayLifetimeTest {
    private val scope = AfirmaRelayStore.Scope(1, "https://page.example")
    private val origin = "https://servlet.example"
    private var now = 0L
    private val store = AfirmaRelayStore { now }

    @Test fun anOfferedResultGetsItsOwnWindowButCannotBeClaimedForever() = runBlocking {
        assertTrue(store.markBlocked(scope, origin))
        val first = checkNotNull(store.expectResult(scope, "first", origin))
        now += RESULT_TTL - 1
        val firstReceipt = checkNotNull(store.offerResult(first, "on time", origin))
        now += RESULT_TTL - 1
        assertEquals(AfirmaRelayStore.PollResult.Ready("on time"), store.poll(scope, "first", origin))
        assertTrue(firstReceipt.await())

        val second = checkNotNull(store.expectResult(scope, "second", origin))
        val expired = checkNotNull(store.offerResult(second, "expired", origin))
        now += RESULT_TTL
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "second", origin))
        assertTrue(expired.isCompleted)
        assertFalse(expired.await())
        assertFalse(store.withdraw(second))
    }

    @Test fun admissionDropsExpiredReservationsEvenWhenTheirIdsAreNeverPolled() = runBlocking {
        val first = checkNotNull(store.expectResult(scope, "unpolled", origin))
        val abandoned = checkNotNull(store.offerResult(first, "result", origin))
        now += RESULT_TTL
        assertNotNull(store.expectResult(scope, "different", origin))
        assertTrue(abandoned.isCompleted)
        assertFalse(abandoned.await())
        assertFalse(store.withdraw(first))
    }

    @Test fun completionCallbackCanReenterAndReplaceTheDetachedOwnerAtCapacity() = runBlocking {
        assertTrue(store.markBlocked(scope, origin))
        val original = checkNotNull(store.expectResult(scope, "reentrant", origin))
        val other = checkNotNull(store.expectResult(scope, "other-result", origin))
        val full = "a".repeat(AFIRMA_MAX_RESULT_CHARS)
        val firstReceipt = checkNotNull(store.offerResult(original, full, origin))
        assertNotNull(store.offerResult(other, full, origin))
        repeat(126) { checkNotNull(store.expectResult(scope, "pending-$it", origin)) }
        assertNull(store.expectResult(scope, "overflow", origin))
        var replacement: AfirmaRelayStore.ReservationLease? = null
        var nextReceipt: kotlinx.coroutines.Deferred<Boolean>? = null
        firstReceipt.invokeOnCompletion {
            replacement = store.expectResult(scope, "reentrant", origin)
            nextReceipt = replacement?.let { store.offerResult(it, full, origin) }
        }
        assertEquals(AfirmaRelayStore.PollResult.Ready(full), store.poll(scope, "reentrant", origin))
        assertTrue(firstReceipt.await())
        assertNotNull(replacement)
        assertNotNull(nextReceipt)
        assertFalse(store.withdraw(original))
        assertNull(store.expectResult(scope, "overflow", origin))
        assertEquals(AfirmaRelayStore.PollResult.Ready(full), store.poll(scope, "reentrant", origin))
        assertTrue(checkNotNull(nextReceipt).await())
        assertNotNull(store.expectResult(scope, "released", origin))
    }

    @Test fun uploadMayCrossTheMonotonicCounterBoundaryButExpiresAtItsAge() {
        now = Long.MAX_VALUE - 5
        assertTrue(store.putUpload(scope, "on-time", "recibo"))
        now += 10
        assertEquals("recibo", store.takeUpload(scope, "on-time"))

        assertTrue(store.putUpload(scope, "rolled-back", "old"))
        now--
        assertNull(store.takeUpload(scope, "rolled-back"))
    }

    @Test fun seededResultAndUploadAgesIgnoreTheClockOriginAndHaveExactDeadlines() {
        val random = Random(2026120903)
        assertTrue(store.markBlocked(scope, origin))
        repeat(128) { index ->
            now = if (index % 2 == 0) Long.MAX_VALUE - random.nextLong(UPLOAD_TTL) else random.nextLong()
            val age = listOf(-1L, 0L, 1L, UPLOAD_TTL - 1, UPLOAD_TTL, RESULT_TTL - 1, RESULT_TTL)
                .random(random)
            val id = "id-$index"
            val lease = checkNotNull(store.expectResult(scope, id, origin))
            val receipt = checkNotNull(store.offerResult(lease, "firmado", origin))
            assertTrue(store.putUpload(scope, id, "solicitud"))
            now += age
            val poll = store.poll(scope, id, origin)
            val expected = if (age in 0L until RESULT_TTL) AfirmaRelayStore.PollResult.Ready("firmado")
                else AfirmaRelayStore.PollResult.Pass
            assertEquals(expected, poll)
            assertTrue(receipt.isCompleted)
            assertEquals(if (age in 0L until UPLOAD_TTL) "solicitud" else null, store.takeUpload(scope, id))
        }
    }

    @Test fun reservationPressureNeverEvictsALiveOwnerAndReleasesOneSlotOnWithdrawal() {
        val leases = (0 until 128).map { checkNotNull(store.expectResult(scope, "pending-$it", origin)) }
        assertNull(store.expectResult(scope, "overflow", origin))
        assertTrue(store.withdraw(leases[63]))
        assertNotNull(store.expectResult(scope, "replacement", origin))
        assertNull(store.expectResult(scope, "other", origin))
        assertNotNull(store.offerResult(leases.first(), "first", origin))
    }

    @Test fun retainedResultsHaveAnAggregateBudgetAndReleasedSpaceCanBeReused() {
        val text = "a".repeat(AFIRMA_MAX_RESULT_CHARS)
        val leases = (0..2).map { checkNotNull(store.expectResult(scope, "budget-$it", origin)) }
        assertNotNull(store.offerResult(leases[0], text, origin))
        assertNotNull(store.offerResult(leases[1], text, origin))
        assertNull(store.offerResult(leases[2], "x", origin))
        assertTrue(store.withdraw(leases[0]))
        assertNotNull(store.offerResult(leases[2], "x", origin))
    }

    @Test fun seededAdmissionsKeepEveryLiveLeaseAndRejectOnlyWhenTheBudgetIsFull() {
        val rng = Random(9174)
        val live = mutableListOf<AfirmaRelayStore.ReservationLease>()
        repeat(600) { n ->
            if (live.isNotEmpty() && rng.nextInt(4) == 0) {
                assertTrue(store.withdraw(live.removeAt(rng.nextInt(live.size))))
            } else {
                val new = store.expectResult(scope, "pending-$n", origin)
                if (live.size == 128) assertNull(new) else live.add(checkNotNull(new))
            }
        }
        live.forEach { assertTrue(store.withdraw(it)) }
    }

    @Test fun wireBudgetCountsEncodedBytesWithoutDuplicatingAReceipt() {
        assertTrue(fitsRelayUploadBudget("ñ", 2))
        assertFalse(fitsRelayUploadBudget("ñ", 1))
        val random = Random(9013)
        val chars = listOf("a", "ñ", "€", "𐐀", "\uD800", "\uDC00")
        repeat(128) {
            val text = buildString { repeat(random.nextInt(30)) { append(chars.random(random)) } }
            val size = text.toByteArray(Charsets.UTF_8).size
            for (limit in (size - 1)..(size + 1)) assertEquals(size <= limit, fitsRelayUploadBudget(text, limit))
        }
    }

    companion object {
        private const val RESULT_TTL = 10L * 60 * 1_000_000_000
        private const val UPLOAD_TTL = 2L * 60 * 1_000_000_000
    }
}
