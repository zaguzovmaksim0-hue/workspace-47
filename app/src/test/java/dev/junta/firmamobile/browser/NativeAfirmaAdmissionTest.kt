package dev.junta.firmamobile.browser

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAfirmaAdmissionTest {
    @Test
    fun deferredResponseClaimsSessionBeforeInlineCanReuseIt() {
        val owner = Any()
        val gate = NativeAfirmaAdmission<Any>()
        val deferred = NativeAfirmaAdmission.Reservation(owner, 1, "https://portal.example")
        val inline = NativeAfirmaAdmission.Reservation(owner, 1, deferred.origin)
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(deferred, "file=A", null, true, false))
        gate.release(deferred)
        assertTrue(gate.claimResponse(deferred, "response"))
        assertEquals(NativeAfirmaOutcome.Rejected, gate.reserve(inline, "id=response", "response", true, false))
        val next = NativeAfirmaAdmission.Reservation(owner, 2, deferred.origin)
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(next, "id=response", "response", true, false))
        assertFalse(gate.claimResponse(deferred, "response"))
    }

    @Test
    fun inlineResponseCannotBeReclaimedByDeferredRetrieval() {
        val gate = NativeAfirmaAdmission<Any>()
        val owner = Any()
        val inline = NativeAfirmaAdmission.Reservation(owner, 1, "https://portal.example")
        val deferred = NativeAfirmaAdmission.Reservation(owner, 1, inline.origin)
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(inline, "id=response", "response", true, false))
        gate.release(inline)
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(deferred, "file=A", null, true, false))
        assertFalse(gate.claimResponse(deferred, "response"))
    }

    @Test
    fun differentFilesCannotClaimSameResponseAndExplicitIdCannotChange() {
        val gate = NativeAfirmaAdmission<Any>()
        val owner = Any()
        val first = NativeAfirmaAdmission.Reservation(owner, 1, "https://portal.example")
        val second = NativeAfirmaAdmission.Reservation(owner, 1, first.origin)
        val third = NativeAfirmaAdmission.Reservation(owner, 1, first.origin)
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(first, "file=A", null, true, false))
        gate.release(first)
        assertTrue(gate.claimResponse(first, "response"))
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(second, "file=B", null, true, false))
        gate.release(second)
        assertFalse(gate.claimResponse(second, "response"))
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(third, "file=C", "expected", true, false))
        assertFalse(gate.claimResponse(third, "different"))
        assertTrue(gate.claimResponse(third, "expected"))
    }

    @Test
    fun failedSynchronousHandoffCanRetryButConsumedAttemptCannot() {
        val gate = NativeAfirmaAdmission<Any>()
        val first = NativeAfirmaAdmission.Reservation(Any(), 1, "https://portal.example")
        val next = NativeAfirmaAdmission.Reservation(first.owner, first.epoch, first.origin)
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(first, "uri", "session", true, false))
        gate.rollback(first)
        assertEquals(0, gate.size)
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(next, "uri", "session", true, false))
        gate.rollback(first)
        gate.release(next)
        assertEquals(NativeAfirmaOutcome.Duplicate, gate.reserve(first, "uri", "session", true, false))
    }

    @Test
    fun seededConcurrentDeliveryPermutationsKeepOneReservationAndTombstone() {
        val random = Random(0xAF17)
        repeat(500) { iteration ->
            val owner = Any()
            val oldOwner = Any()
            val epoch = random.nextLong(1, Long.MAX_VALUE - 1)
            val origin = "https://portal.example:" + random.nextInt(1024, 65536)
            val cap = random.nextInt(2, 9)
            val gate = NativeAfirmaAdmission<Any>(cap)
            val uri = "afirma://sign?id=$iteration&dat=YWJj"
            val id = iteration.toString()
            fun source() = NativeAfirmaAdmission.Reservation(owner, epoch, origin)
            // Main frame, verified parent and reviewed shim carry the same extracted URI.
            val deliveries = listOf("main", "frame", "shim").shuffled(random)
            deliveries.forEachIndexed { index, _ ->
                assertEquals(
                    if (index == 0) NativeAfirmaOutcome.Consumed else NativeAfirmaOutcome.Duplicate,
                    gate.reserve(source(), uri, id, eligible = true, busy = index != 0),
                )
            }
            val reservation = checkNotNull(gate.reservation)
            assertTrue(gate.isPreparing)
            val conflict = "afirma://sign?id=$iteration&dat=ZGVm"
            assertEquals(
                NativeAfirmaOutcome.Rejected,
                gate.reserve(source(), conflict, id, true, false),
            )
            assertEquals(
                NativeAfirmaOutcome.Rejected,
                gate.reserve(source(), "$uri&other=1", "other", true, false),
            )
            val stale = NativeAfirmaAdmission.Reservation(oldOwner, epoch - 1, origin)
            assertEquals(NativeAfirmaOutcome.Rejected, gate.reserve(stale, uri, id, false, false))
            assertTrue(gate.owns(reservation))
            if (random.nextBoolean()) gate.release(reservation) else gate.cancelPreparation()
            assertFalse(gate.isPreparing)
            assertTrue(gate.isDuplicate(source(), uri))
            assertEquals(NativeAfirmaOutcome.Duplicate, gate.reserve(source(), uri, id, true, false))
            for (index in 1 until cap) {
                val token = source()
                assertEquals(
                    NativeAfirmaOutcome.Consumed,
                    gate.reserve(token, "afirma://sign?id=next-$index", "next-$index", true, false),
                )
                gate.release(token)
            }
            assertEquals(cap, gate.size)
            assertEquals(
                NativeAfirmaOutcome.Rejected,
                gate.reserve(source(), "afirma://sign?id=overflow", "overflow", true, false),
            )
            assertEquals(NativeAfirmaOutcome.Duplicate, gate.reserve(source(), uri, id, true, false))
            gate.clear()
            val next = NativeAfirmaAdmission.Reservation(owner, epoch + 1, origin)
            assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(next, uri, id, true, false))
            gate.release(reservation)
            assertTrue(gate.owns(next))
        }
    }

    @Test
    fun differentOriginOrDocumentCannotBorrowDuplicateAuthority() {
        val owner = Any()
        val gate = NativeAfirmaAdmission<Any>()
        val first = NativeAfirmaAdmission.Reservation(owner, 1, "https://portal.example")
        val alternate = NativeAfirmaAdmission.Reservation(owner, 1, "https://portal.example:8443")
        val uri = "afirma://sign?id=one"
        assertEquals(NativeAfirmaOutcome.Consumed, gate.reserve(first, uri, "one", true, false))
        assertFalse(gate.isDuplicate(alternate, uri))
        assertFalse(gate.isDuplicate(NativeAfirmaAdmission.Reservation(Any(), 1, first.origin), uri))
        assertFalse(gate.isDuplicate(NativeAfirmaAdmission.Reservation(owner, 2, first.origin), uri))
    }
}
