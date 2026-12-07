package dev.junta.firmamobile.browser

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAfirmaAdmissionTest {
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
