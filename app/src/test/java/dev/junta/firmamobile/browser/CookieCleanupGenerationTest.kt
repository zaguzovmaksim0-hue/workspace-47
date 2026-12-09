package dev.junta.firmamobile.browser

import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieCleanupGenerationTest {
    @Test
    fun navigationAndCompetingDialogInvalidatePendingConsentButNotApprovedScope() {
        val random = Random(SEED)
        repeat(CASES) {
            val owner = UUID(random.nextLong(), random.nextLong())
            val pending = SessionThirdPartyCookiePolicy(owner).request(documentEpoch = 5)
            val old = requireNotNull(pending.consent())
            assertFalse(pending.confirm(old, currentNavigationEpoch = 6).enabled)
            val invalidated = pending.invalidatePending()
            assertNull(invalidated.consent())
            val renewed = invalidated.request(documentEpoch = 6)
            assertFalse(renewed.confirm(old).enabled)
            val approved = renewed.confirm(requireNotNull(renewed.consent()))
            assertTrue(approved.invalidatePending().enabled)
            assertFalse(SessionThirdPartyCookiePolicy(UUID.randomUUID()).request().confirm(old).enabled)
        }
    }

    @Test
    fun cleanMarkerFailureDoesNotPoisonBrowsing() {
        val gate = CookieCleanupGeneration()
        assertFalse(gate.acquire { false })
        assertTrue(gate.admitsNetwork)
        assertFalse(gate.dirty)
        assertTrue(gate.acquire { true })
        assertTrue(gate.admitsNetwork)
        assertTrue(gate.dirty)
    }

    @Test
    fun factoryBeforeReleaseAndTlsAdmissionWaitForBothCookieAndCertificateCallbacks() {
        val gate = CookieCleanupGeneration()
        assertTrue(gate.acquire { true })
        val fake = FakeStore(gate)
        fake.begin()
        assertFalse(gate.admitsNetwork)
        assertNull(gate.begin())
        assertFalse(gate.acquire { error("must not write during cleanup") })
        // Old renderer released only after new factory asks to load.
        fake.quiesce(true)
        assertEquals(1, fake.purgeRequests)
        assertFalse(gate.admitsNetwork)
        fake.purge(true)
        assertEquals(1, fake.workRequests)
        assertFalse(gate.admitsNetwork)
        fake.purge(true)
        assertEquals(1, fake.workRequests)
        fake.work(true)
        assertTrue(gate.admitsNetwork)
        assertFalse(gate.dirty)
        assertEquals(listOf(CookieCleanupOutcome(true, true)), fake.results)
    }

    @Test
    fun crashRecoveryAndFailedPurgeRemainClosedUntilVerifiedRetry() {
        val gate = CookieCleanupGeneration()
        gate.requireRecovery()
        assertFalse(gate.admitsNetwork)
        val first = FakeStore(gate)
        first.begin()
        first.quiesce(true)
        first.purge(false)
        assertFalse(gate.admitsNetwork)
        assertTrue(gate.dirty)
        assertEquals(0, first.workRequests)
        val retry = FakeStore(gate)
        retry.begin()
        first.purge(true)
        assertFalse(gate.admitsNetwork)
        retry.quiesce(true)
        retry.purge(true)
        retry.work(true)
        assertTrue(gate.admitsNetwork)
        assertFalse(gate.dirty)
    }

    @Test
    fun completedStorageOrCertificateErrorDoesNotPoisonCleanBrowser() {
        val gate = CookieCleanupGeneration()
        val fake = FakeStore(gate)
        fake.begin()
        fake.quiesce(true)
        assertEquals(0, fake.purgeRequests)
        fake.work(false)
        assertEquals(listOf(CookieCleanupOutcome(false, true)), fake.results)
        assertTrue(gate.admitsNetwork)
        assertFalse(gate.dirty)
    }

    @Test
    fun seededStaleAndDuplicateCallbacksNeverReleaseAnotherGeneration() {
        val random = Random(SEED)
        val gate = CookieCleanupGeneration()
        repeat(CASES) {
            val previous = FakeStore(gate)
            previous.begin()
            previous.quiesce(true)
            if (previous.purgeRequests > 0) previous.purge(true)
            previous.work(true)
            val current = FakeStore(gate)
            current.begin()
            repeat(random.nextInt(1, 8)) {
                previous.quiesce(random.nextBoolean())
                if (previous.purgeRequests > 0) previous.purge(random.nextBoolean())
                previous.work(random.nextBoolean())
                assertFalse(gate.admitsNetwork)
            }
            current.quiesce(true)
            if (current.purgeRequests > 0) current.purge(true)
            current.work(true)
            assertTrue(gate.admitsNetwork)
        }
    }

    private class FakeStore(private val gate: CookieCleanupGeneration) {
        lateinit var quiesce: (Boolean) -> Unit
        lateinit var purge: (Boolean) -> Unit
        lateinit var work: (Boolean) -> Unit
        var purgeRequests = 0
            private set
        var workRequests = 0
            private set
        val results = mutableListOf<CookieCleanupOutcome>()

        fun begin() {
            val token = requireNotNull(gate.begin())
            CookieCleanupSequence(
                gate, token, gate.dirty,
                purge = { callback -> purgeRequests++; purge = callback },
                work = { callback -> workRequests++; work = callback },
                settle = { outcome ->
                    assertTrue(gate.finish(token, outcome.safe))
                    results.add(outcome)
                },
            ).start { quiesce = it }
        }
    }

    private companion object {
        const val SEED = 20261207
        const val CASES = 1000
    }
}
