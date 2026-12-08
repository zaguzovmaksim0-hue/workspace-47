package dev.junta.firmamobile.afirma.servlet

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ExternalAfirmaOwnerLeaseTest {
    @Test fun ownDialogTransitionAllowsOnlyActualOwnedFocus() {
        var activity = true
        var dialog = false
        val owner = Any()
        val lease = ExternalAfirmaOwnerLease({ true }, { activity })
        assertTrue(lease.acquire())
        val transition = lease.expectDialog()!!
        activity = false
        assertFalse(lease.valid())
        lease.register(lease.generation!!, owner) { dialog }
        assertFalse(lease.valid())
        dialog = true
        lease.windowChanged(lease.generation!!, owner)
        assertTrue(lease.valid())
        assertNull(lease.transition)
        assertTrue(lease.ownsFocusedDialog(lease.generation!!, owner))
        assertFalse(lease.endTransition(transition))
        dialog = false
        assertFalse(lease.valid())
        assertTrue(lease.revoke())
        dialog = true
        assertFalse(lease.valid())
    }

    @Test fun lockAndStaleCallbacksCannotRestoreRevokedLease() {
        var unlocked = true
        val owner = Any()
        val lease = ExternalAfirmaOwnerLease({ unlocked }, { true })
        assertTrue(lease.acquire())
        val oldGeneration = lease.generation!!
        val oldTransition = lease.expectDialog()!!
        lease.register(lease.generation!!, owner) { true }
        unlocked = false
        assertFalse(lease.valid())
        assertTrue(lease.revoke())
        unlocked = true
        assertFalse(lease.valid())
        assertTrue(lease.acquire())
        lease.register(oldGeneration, owner) { true }
        lease.windowChanged(oldGeneration, owner)
        assertFalse(lease.ownsFocusedDialog(oldGeneration, owner))
        assertFalse(lease.ownsFocusedDialog(lease.generation!!, owner))
        assertFalse(lease.endTransition(oldTransition))
        assertTrue(lease.valid())
    }

    @Test fun queuedRefreshIsCoalescedAndCannotSurviveRevocation() {
        val random = Random(0xAFF1)
        repeat(128) {
            var activity = true
            var eligible = true
            var refreshes = 0
            val lease = ExternalAfirmaOwnerLease({ eligible }, { activity })
            assertTrue(lease.acquire())
            val transition = lease.expectDialog()!!
            activity = false
            repeat(random.nextInt(1, 10)) { lease.refreshIdentityWhenOwned(requested = true) { refreshes++ } }
            assertEquals(0, refreshes)
            assertFalse(lease.valid())
            when (random.nextInt(3)) {
                0 -> {
                    activity = true
                    lease.refreshIdentityWhenOwned { refreshes++ }
                    lease.refreshIdentityWhenOwned { refreshes++ }
                    assertEquals(1, refreshes)
                }
                1 -> assertTrue(lease.endTransition(transition))
                else -> {
                    eligible = false
                    assertTrue(lease.revoke())
                }
            }
            lease.revoke()
            eligible = true
            activity = true
            assertTrue(lease.acquire())
            val before = refreshes
            lease.refreshIdentityWhenOwned { refreshes++ }
            assertEquals(before, refreshes)
        }
    }

    @Test fun switchingBetweenOwnDialogsDoesNotAuthorizeDuringFocusGap() {
        var activity = true
        var first = false
        var second = false
        val one = Any()
        val two = Any()
        val lease = ExternalAfirmaOwnerLease({ true }, { activity })
        assertTrue(lease.acquire())
        lease.expectDialog()
        lease.register(lease.generation!!, one) { first }
        activity = false
        first = true
        lease.windowChanged(lease.generation!!, one)
        val change = lease.expectDialog()!!
        first = false
        lease.unregister(lease.generation!!, one)
        assertFalse(lease.valid())
        lease.register(lease.generation!!, two) { second }
        lease.windowChanged(lease.generation!!, one)
        assertFalse(lease.valid())
        second = true
        lease.windowChanged(lease.generation!!, two)
        assertTrue(lease.valid())
        assertFalse(lease.endTransition(change))
        assertTrue(lease.revoke())
        assertFalse(lease.valid())
    }
}
