package dev.junta.firmamobile.lockpolicy

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultLockPropertyTest {
    @Test
    fun noTouchOrResumeCanRepairAnExpiredGrant() {
        val random = Random(0xA117)
        repeat(4_096) { index ->
            val idle = random.nextLong(1, 50_001)
            val grace = random.nextLong(0, 50_001)
            val start = if (index % 2 == 0) Long.MAX_VALUE - 500_000 else 0
            val entered = start + random.nextLong(0, idle)
            val horizon = minOf(start + idle, entered + grace)
            val owner = VaultLockPolicy(VaultTimeouts(idle, grace, 100))
            val hidden = owner.reveal(start).advance(away(entered))
            assertTrue(hidden.requireSecureWindow)
            assertFalse(hidden.canRevealContent)
            val expired = hidden.advance(front(horizon), VaultEvent.UserActivity)
            assertEquals(VaultPhase.LOCKED, expired.phase)
            assertNull(expired.nextCheckInMillis)
            if (entered < horizon) {
                assertEquals(horizon - entered, hidden.nextCheckInMillis)
                val stillAway = hidden.advance(away(horizon - 1), VaultEvent.UserActivity)
                assertEquals(1L, stillAway.nextCheckInMillis)
                assertFalse(stillAway.advance(front(horizon)).canRevealContent)
                val inside = stillAway.advance(front(horizon - 1))
                assertTrue(inside.canRevealContent)
                assertEquals(start + idle - (horizon - 1), inside.nextCheckInMillis)
            }
        }
    }

    @Test
    fun promptAcceptanceHasAnExclusiveDeadlineAndRenewalChangesIdentity() {
        val random = Random(0x22AC)
        repeat(2_048) {
            val duration = random.nextLong(1, 100_000)
            val time = random.nextLong(0, 1_000_000)
            val policy = VaultLockPolicy(VaultTimeouts(500, 1, duration))
            val pending = policy.advance(front(time), VaultEvent.RequestVerification)
            assertEquals(duration, pending.nextCheckInMillis)
            val first = requireNotNull(pending.launch).verified()
            val before = pending.advance(front(time + duration - 1))
            assertEquals(1L, before.nextCheckInMillis)
            assertTrue(before.advance(front(time + duration - 1), first).canRevealContent)
            val renewed = before.advance(front(time + duration), VaultEvent.RequestVerification)
            assertEquals(VaultPhase.VERIFYING, renewed.advance(front(time + duration), first).phase)
            val current = requireNotNull(renewed.launch).verified()
            assertTrue(renewed.advance(front(time + duration), current).canRevealContent)
        }
    }

    @Test
    fun foregroundTicksAreNotActivityAndTheRetryClockDoesNotRestart() {
        val owner = VaultLockPolicy(VaultTimeouts(50, 5, 25))
        val active = owner.reveal(11).advance(front(20))
        assertEquals(41L, active.nextCheckInMillis)
        assertEquals(50L, active.advance(front(20), VaultEvent.UserActivity).nextCheckInMillis)
        val first = owner.reject(25)
        assertEquals(1_000L, first.nextCheckInMillis)
        assertEquals(1L, first.advance(front(1_024), VaultEvent.LockNow).nextCheckInMillis)
        assertNull(first.advance(front(1_025)).nextCheckInMillis)
        val limit = owner.reject(Long.MAX_VALUE - 9)
        assertEquals(9L, limit.nextCheckInMillis)
        assertFalse(limit.advance(front(Long.MAX_VALUE)).canRevealContent)
    }

    @Test
    fun arbitraryEventsWithoutASuccessfulCurrentTicketNeverExposeContent() {
        val random = Random(0x1629)
        var policy = VaultLockPolicy(VaultTimeouts(2_000, 150, 1_000))
        var time = 0L
        repeat(32_768) {
            time += random.nextLong(0, 1_001)
            val sample = when (random.nextInt(10)) {
                0 -> null
                1 -> front(time - 2_000)
                2 -> VaultSample(time)
                3 -> away(time)
                else -> front(time)
            }
            val event = when (random.nextInt(5)) {
                0 -> VaultEvent.RequestVerification
                1 -> VaultEvent.UserActivity
                2 -> VaultEvent.LockNow
                3 -> VerificationTicket(time).verified()
                else -> VaultEvent.Observe
            }
            policy = policy.advance(sample, event)
            assertTrue(policy.requireSecureWindow)
            assertFalse(policy.canRevealContent)
            policy.nextCheckInMillis?.let { delay -> assertTrue(delay > 0) }
            if (policy.launch != null) {
                assertEquals(VaultWindow.SECURE_FOREGROUND, sample?.window)
                assertEquals(VaultEvent.RequestVerification, event)
                assertEquals(VaultPhase.VERIFYING, policy.phase)
            }
        }
    }
}
