package dev.junta.firmamobile.lockpolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultLockPolicyTest {
    private val locked = VaultLockPolicy(VaultTimeouts(idleMillis = 100, graceMillis = 10, promptMillis = 20))

    @Test
    fun newOwnerRequestsSecureWindowAndWaitsForAnAcknowledgedForeground() {
        assertTrue(locked.requireSecureWindow)
        assertFalse(locked.canRevealContent)
        assertEquals(VaultPhase.UNAVAILABLE, locked.phase)
        val missingProtection = locked.advance(VaultSample(2), VaultEvent.RequestVerification)
        assertNull(missingProtection.launch)
        assertEquals(VaultPhase.UNAVAILABLE, missingProtection.phase)
        val hidden = missingProtection.advance(away(3), VaultEvent.RequestVerification)
        assertNull(hidden.launch)
        assertFalse(hidden.canRevealContent)
        assertEquals(VaultPhase.LOCKED, hidden.advance(front(4)).phase)
    }

    @Test
    fun onePromptOneTicketAndOnlyTheMatchingVerifiedResultGrantsAccess() {
        val pending = locked.advance(front(4), VaultEvent.RequestVerification)
        val ticket = requireNotNull(pending.launch)
        assertEquals(VaultPhase.VERIFYING, pending.phase)
        assertFalse(pending.canRevealContent)
        val duplicate = pending.advance(front(4), VaultEvent.RequestVerification)
        assertNull(duplicate.launch)
        val otherOwner = locked.advance(front(4), VaultEvent.RequestVerification)
        val foreign = requireNotNull(otherOwner.launch)
        assertNotSame(ticket, foreign)
        val unrelated = duplicate.advance(front(6), foreign.verified())
        assertFalse(unrelated.canRevealContent)
        val granted = unrelated.advance(front(7), ticket.verified())
        assertTrue(granted.canRevealContent)
        assertTrue(granted.requireSecureWindow)
        assertEquals(VaultPhase.REVEALED, granted.phase)
        assertNull(granted.advance(front(8), VaultEvent.RequestVerification).launch)
        val relocked = granted.advance(front(8), VaultEvent.LockNow)
        assertEquals(VaultPhase.LOCKED, relocked.advance(front(9), ticket.verified()).phase)
    }

    @Test
    fun cancelledOrExplicitlyLockedPromptCannotOpenTheNextRequest() {
        val pending = locked.advance(front(5), VaultEvent.RequestVerification)
        val ticket = requireNotNull(pending.launch)
        val cancelled = VaultEvent.Result(ticket, VerificationOutcome.CANCELLED)
        val first = pending.advance(front(5), cancelled)
        assertEquals(VaultPhase.LOCKED, first.phase)
        val second = first.advance(front(5), VaultEvent.RequestVerification)
        assertNotSame(ticket, second.launch)
        assertEquals(VaultPhase.VERIFYING, second.advance(front(5), ticket.verified()).phase)
        val released = second.advance(front(5), VaultEvent.LockNow)
        assertFalse(released.advance(front(5), requireNotNull(second.launch).verified()).canRevealContent)
    }

    @Test
    fun invalidSettingsAreRejectedRatherThanCreatingAnUnboundedLease() {
        assertThrows(IllegalArgumentException::class.java) { VaultTimeouts(0, 1, 1) }
        assertThrows(IllegalArgumentException::class.java) { VaultTimeouts(1, -1, 1) }
        assertThrows(IllegalArgumentException::class.java) { VaultTimeouts(1, 1, 0) }
    }
}

internal fun front(time: Long) = VaultSample(time, VaultWindow.SECURE_FOREGROUND)

internal fun away(time: Long) = VaultSample(time, VaultWindow.SECURE_BACKGROUND)

internal fun VerificationTicket.verified() = VaultEvent.Result(this, VerificationOutcome.VERIFIED)
