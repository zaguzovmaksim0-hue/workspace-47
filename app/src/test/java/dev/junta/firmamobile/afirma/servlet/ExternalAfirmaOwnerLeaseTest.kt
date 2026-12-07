package dev.junta.firmamobile.afirma.servlet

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
        assertTrue(lease.revokeIfUnowned(lease.generation!!))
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
        assertTrue(lease.revokeIfUnowned(oldGeneration))
        unlocked = true
        assertFalse(lease.valid())
        assertTrue(lease.acquire())
        lease.register(oldGeneration, owner) { true }
        lease.windowChanged(oldGeneration, owner)
        assertFalse(lease.ownsFocusedDialog(oldGeneration, owner))
        assertFalse(lease.ownsFocusedDialog(lease.generation!!, owner))
        assertFalse(lease.endTransition(oldTransition))
        assertFalse(lease.revokeIfUnowned(oldGeneration))
        assertTrue(lease.valid())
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
