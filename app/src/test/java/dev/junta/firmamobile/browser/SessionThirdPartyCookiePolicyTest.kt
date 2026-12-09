package dev.junta.firmamobile.browser

import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionThirdPartyCookiePolicyTest {
    @Test
    fun seededConsentAndResetProperties() {
        val random = Random(SEED)
        repeat(CASES) {
            val owner = UUID(random.nextLong(), random.nextLong())
            val initial = SessionThirdPartyCookiePolicy(owner)
            val unsolicited = ThirdPartyCookieConsent(owner, initial.epoch)
            assertFalse(initial.enabled)
            assertNull(initial.consent())
            assertEquals(initial, initial.confirm(unsolicited))
            val requested = initial.request()
            assertFalse(requested.enabled)
            assertEquals(requested, requested.request())
            val token = requireNotNull(requested.consent())
            val wrongOwner = ThirdPartyCookieConsent(UUID(owner.mostSignificantBits.inv(), 0), token.epoch)
            assertEquals(requested, requested.confirm(wrongOwner))
            assertEquals(requested, requested.confirm(token.copy(epoch = token.epoch + 1)))
            val approved = requested.confirm(token)
            assertTrue(approved.enabled)
            assertEquals(approved, approved.confirm(token))
            assertEquals(approved, approved.request())

            // Disable and clear site data both revoke the current epoch; close and TLS retire the owner.
            val close = random.nextBoolean()
            val revoked = approved.reset(close = close)
            assertRevoked(revoked, token, close)
            assertEquals(revoked, revoked.reset(close = close))
            assertRevoked(requested.reset(close = close), token, close)
            val newSession = SessionThirdPartyCookiePolicy(wrongOwner.ownerId)
            assertFalse(newSession.enabled)
            assertFalse(newSession.request().confirm(token).enabled)
        }
    }

    private fun assertRevoked(
        revoked: SessionThirdPartyCookiePolicy,
        stale: ThirdPartyCookieConsent,
        closed: Boolean,
    ) {
        assertFalse(revoked.enabled)
        assertNull(revoked.consent())
        assertEquals(closed, revoked.closed)
        assertEquals(revoked, revoked.confirm(stale))
        val requestedAgain = revoked.request()
        assertFalse(requestedAgain.confirm(stale).enabled)
        if (closed) {
            assertEquals(revoked, requestedAgain)
        } else {
            assertTrue(requestedAgain.confirm(requireNotNull(requestedAgain.consent())).enabled)
        }
    }

    private companion object {
        const val SEED = 20261207
        const val CASES = 1000
    }
}
