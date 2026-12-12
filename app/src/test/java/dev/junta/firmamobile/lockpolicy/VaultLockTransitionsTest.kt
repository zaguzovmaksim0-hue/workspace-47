package dev.junta.firmamobile.lockpolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultLockTransitionsTest {
    private val owner = VaultLockPolicy(VaultTimeouts(100, 10, 20))

    @Test
    fun backgroundImmediatelyMasksAndCannotRenewGraceByDuplicateCallbacks() {
        val hidden = owner.reveal(5).advance(away(10))
        assertEquals(VaultPhase.HIDDEN, hidden.phase)
        assertTrue(hidden.requireSecureWindow)
        assertFalse(hidden.canRevealContent)
        val again = hidden.advance(away(19), VaultEvent.UserActivity)
        assertTrue(again.advance(front(19)).canRevealContent)
        assertEquals(VaultPhase.LOCKED, again.advance(front(20)).phase)
        assertFalse(again.advance(away(20)).advance(front(21)).canRevealContent)
    }

    @Test
    fun graceIsNotExtraIdleTimeAndResumeIsNotUserActivity() {
        val opened = owner.reveal(0)
        val first = opened.advance(away(43)).advance(front(51))
        val second = first.advance(away(97))
        assertTrue(second.advance(front(99)).canRevealContent)
        assertEquals(VaultPhase.LOCKED, second.advance(front(100)).phase)
        assertFalse(first.advance(front(100), VaultEvent.UserActivity).canRevealContent)
        val touched = first.advance(front(85), VaultEvent.UserActivity)
        assertTrue(touched.advance(front(184)).canRevealContent)
        assertFalse(touched.advance(front(185)).canRevealContent)
    }

    @Test
    fun explicitLockAndZeroGraceInvalidateEvenWithoutClockProgress() {
        val hidden = owner.reveal(42).advance(away(42))
        val forced = hidden.advance(away(42), VaultEvent.LockNow)
        assertFalse(forced.advance(front(42)).canRevealContent)
        val strict = VaultLockPolicy(VaultTimeouts(100, 0, 20))
        assertFalse(strict.reveal(42).advance(away(42)).advance(front(42)).canRevealContent)
    }

    @Test
    fun noGraceForPendingPromptAndLateCallbackCannotReviveIt() {
        val pending = owner.advance(front(2), VaultEvent.RequestVerification)
        val verified = requireNotNull(pending.launch).verified()
        assertTrue(pending.advance(front(21), verified).canRevealContent)
        assertFalse(pending.advance(front(22), verified).canRevealContent)
        assertFalse(pending.advance(away(3)).advance(front(4), verified).canRevealContent)
        assertFalse(pending.advance(VaultSample(3)).advance(front(4), verified).canRevealContent)
        assertNotNull(pending.advance(front(22), VaultEvent.RequestVerification).launch)
    }

    @Test
    fun missingWindowDeviceLockAndInvalidClockDestroyInsteadOfHidingTheGrant() {
        val signedIn = owner.reveal(8)
        val pending = owner.advance(front(8), VaultEvent.RequestVerification)
        val verified = requireNotNull(pending.launch).verified()
        val bad = listOf(null, front(7), front(-1), front(Long.MAX_VALUE), VaultSample(9))
        for (sample in bad) {
            val denied = signedIn.advance(sample, VaultEvent.UserActivity)
            assertEquals(VaultPhase.UNAVAILABLE, denied.phase)
            assertNull(denied.launch)
            assertTrue(denied.requireSecureWindow)
            assertFalse(denied.advance(front(10)).canRevealContent)
            assertFalse(pending.advance(sample, verified).advance(front(10), verified).canRevealContent)
        }
        val rolledBack = signedIn.advance(front(3))
        assertNull(rolledBack.advance(front(7), VaultEvent.RequestVerification).launch)
        assertTrue(rolledBack.reveal(9).canRevealContent)
    }

    @Test
    fun repeatedFailuresDoubleThenCapAndNeverCountTwiceForDuplicateCallbacks() {
        var time = 0L
        var state = owner
        for (delay in listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L, 60_000L)) {
            val prompt = state.advance(front(time), VaultEvent.RequestVerification)
            val ticket = requireNotNull(prompt.launch)
            val failed = prompt.advance(front(time), ticket.rejected())
            assertEquals(VaultPhase.COOLDOWN, failed.phase)
            val duplicate = failed.advance(front(time + 1), ticket.rejected())
            val retry = duplicate.advance(front(time + delay - 1), VaultEvent.RequestVerification)
            assertNull(retry.launch)
            assertEquals(VaultPhase.COOLDOWN, retry.advance(front(time + delay - 1), ticket.verified()).phase)
            time += delay
            state = retry.advance(front(time))
            assertEquals(VaultPhase.LOCKED, state.phase)
            assertFalse(state.canRevealContent)
        }
    }

    @Test
    fun onlySuccessfulVerificationResetsProgression() {
        val failed = owner.reject(10)
        val frozen = failed.advance(away(20), VaultEvent.LockNow).advance(null).advance(front(2))
        assertNull(frozen.advance(front(1009), VaultEvent.RequestVerification).launch)
        val prompt = frozen.advance(front(1010), VaultEvent.RequestVerification)
        val cancelled = VaultEvent.Result(requireNotNull(prompt.launch), VerificationOutcome.CANCELLED)
        val again = prompt.advance(front(1011), cancelled).reject(1011)
        assertEquals(VaultPhase.COOLDOWN, again.advance(front(3010)).phase)
        val unlocked = again.reveal(3011)
        assertTrue(unlocked.canRevealContent)
        val afterReset = unlocked.advance(front(3011), VaultEvent.LockNow).reject(3011)
        assertEquals(VaultPhase.COOLDOWN, afterReset.advance(front(4010)).phase)
        assertEquals(VaultPhase.LOCKED, afterReset.advance(front(4011)).phase)
    }

    @Test
    fun currentTicketIsRequiredEvenAfterAnOwnerIsRecreated() {
        val pending = owner.advance(front(40), VaultEvent.RequestVerification)
        val old = requireNotNull(pending.launch).verified()
        val visible = pending.advance(front(41), old)
        val fresh = VaultLockPolicy(VaultTimeouts(100, 10, 20))
        assertTrue(visible.canRevealContent)
        assertFalse(fresh.canRevealContent)
        assertEquals(VaultPhase.LOCKED, fresh.advance(front(42), old).phase)
        val next = fresh.advance(front(42), VaultEvent.RequestVerification)
        assertEquals(VaultPhase.VERIFYING, next.advance(front(42), old).phase)
    }

    @Test
    fun untrustedWindowOrBackgroundNeverReceivesALaunchEffectOrExtendsTheIdleDeadline() {
        val visible = owner.reveal(1)
        val awayOnce = visible.advance(away(98), VaultEvent.RequestVerification)
        assertNull(awayOnce.launch)
        assertFalse(awayOnce.canRevealContent)
        assertEquals(3L, awayOnce.nextCheckInMillis)
        val revoked = awayOnce.advance(VaultSample(99), VaultEvent.RequestVerification)
        assertNull(revoked.launch)
        assertNull(revoked.nextCheckInMillis)
        assertEquals(VaultPhase.LOCKED, revoked.advance(front(100)).phase)
    }

    @Test
    fun nearLongLimitNeitherCooldownNorDeadlineWrapsToThePast() {
        val time = Long.MAX_VALUE - 11
        val signedIn = owner.reveal(time)
        assertTrue(signedIn.advance(front(Long.MAX_VALUE - 1)).canRevealContent)
        val failed = owner.reject(time)
        assertEquals(VaultPhase.COOLDOWN, failed.advance(front(Long.MAX_VALUE - 1)).phase)
        assertNull(failed.advance(front(Long.MAX_VALUE), VaultEvent.RequestVerification).launch)
    }
}

internal fun VaultLockPolicy.reveal(time: Long): VaultLockPolicy {
    val prompt = advance(front(time), VaultEvent.RequestVerification)
    return prompt.advance(front(time), requireNotNull(prompt.launch).verified())
}

internal fun VaultLockPolicy.reject(time: Long): VaultLockPolicy {
    val prompt = advance(front(time), VaultEvent.RequestVerification)
    return prompt.advance(front(time), requireNotNull(prompt.launch).rejected())
}

private fun VerificationTicket.rejected() = VaultEvent.Result(this, VerificationOutcome.REJECTED)
