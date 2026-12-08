package dev.junta.firmamobile.afirma.servlet

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaRelayStoreTest {
    private val servletOrigin = "https://servlet.example"
    private var nowNanos = 1_000_000_000L
    private val store = AfirmaRelayStore(clock = { nowNanos })

    @Test
    fun newerUploadSupersedesOldBeforeDelayedInvalidation() = runBlocking {
        val first = AfirmaRelayStore.Scope(1L, "https://page.example")
        val next = first.copy(epoch = 2L)
        assertTrue(store.putUpload(first, "old", "old-data"))
        assertTrue(store.putUpload(next, "new", "new-data"))
        store.invalidate(1L)
        assertEquals("new-data", store.takeUpload(next, "new"))
        assertNull(store.takeUpload(first, "old"))
        assertFalse(store.putUpload(first, "late", "late-data"))
    }

    @Test
    fun retiredUploadCannotBeRecreated() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.putUpload(scope, "file", "data"))
        store.invalidate(1L)
        assertFalse(store.putUpload(scope, "file", "late"))
        assertNull(store.takeUpload(scope, "file"))
    }

    @Test
    fun terminalCloseRejectsAllLateAccessAndReleasesReceipt() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        val lease = checkNotNull(store.expectResult(scope, "session", servletOrigin))
        val receipt = checkNotNull(store.offerResult(lease, "result", servletOrigin))
        assertTrue(store.putUpload(scope, "file", "data"))
        store.close()
        val next = scope.copy(epoch = 2L)
        assertFalse(store.awaitReceipt(receipt, 100))
        assertFalse(store.markBlocked(next, scope.pageOrigin))
        assertFalse(store.isBlocked(scope, scope.pageOrigin))
        assertNull(store.expectResult(next, "session", servletOrigin))
        assertNull(store.offerResult(lease, "result", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "session", servletOrigin))
        assertFalse(store.withdraw(lease))
        assertFalse(store.putUpload(next, "file", "data"))
        assertNull(store.takeUpload(scope, "file"))
        store.invalidate()
        assertFalse(store.putUpload(next, "file", "data"))
    }

    @Test
    fun scopeRejectsNonHttpsAndMalformedOrigins() {
        listOf("http://page.example", "https://user:pass@page.example", "https://page.example/path?x=1")
            .forEach { origin ->
                try {
                    AfirmaRelayStore.Scope(1L, origin)
                    throw AssertionError("Expected IllegalArgumentException for $origin")
                } catch (_: IllegalArgumentException) {
                }
            }
    }

    @Test
    fun sessionsAndUploadsAreIsolatedByEpochAndOrigin() = runBlocking {
        val first = AfirmaRelayStore.Scope(1L, "https://page.example")
        val otherEpoch = AfirmaRelayStore.Scope(2L, "https://page.example")
        val otherOrigin = AfirmaRelayStore.Scope(1L, "https://other.example")
        assertTrue(store.markBlocked(first, servletOrigin))
        val lease = checkNotNull(store.expectResult(first, "session-1", servletOrigin))
        assertNotNull(store.offerResult(lease, "result", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(otherEpoch, "session-1", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(otherOrigin, "session-1", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Ready("result"), store.poll(first, "session-1", servletOrigin))
        assertTrue(store.putUpload(first, "file-1", "upload"))
        assertNull(store.takeUpload(otherEpoch, "file-1"))
        assertNull(store.takeUpload(otherOrigin, "file-1"))
        assertEquals("upload", store.takeUpload(first, "file-1"))
    }

    @Test
    fun sameHostPortsHaveSeparateResultAndUploadScopes() = runBlocking {
        val standard = AfirmaRelayStore.Scope(1L, "https://page.example")
        val alternate = AfirmaRelayStore.Scope(1L, "https://page.example:8443")
        val another = AfirmaRelayStore.Scope(1L, "https://page.example:4443")
        assertTrue(store.markBlocked(alternate, servletOrigin))
        val lease = checkNotNull(store.expectResult(alternate, "session-port", servletOrigin))
        assertNotNull(store.offerResult(lease, "result", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(standard, "session-port", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(another, "session-port", servletOrigin))
        assertTrue(store.putUpload(alternate, "file-port", "upload"))
        assertNull(store.takeUpload(standard, "file-port"))
        assertNull(store.takeUpload(another, "file-port"))
        assertEquals("upload", store.takeUpload(alternate, "file-port"))
        assertEquals(AfirmaRelayStore.PollResult.Ready("result"), store.poll(alternate, "session-port", servletOrigin))
    }

    @Test
    fun resultIsReadExactlyOnce() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        val lease = checkNotNull(store.expectResult(scope, "session-1", servletOrigin))
        assertNotNull(store.offerResult(lease, "result", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Ready("result"), store.poll(scope, "session-1", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "session-1", servletOrigin))
    }

    @Test
    fun offerReceiptCompletesWhenPollConsumesResult() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        val lease = checkNotNull(store.expectResult(scope, "session-1", servletOrigin))
        val receipt = store.offerResult(lease, "result", servletOrigin)
        assertNotNull(receipt)
        assertEquals(AfirmaRelayStore.PollResult.Ready("result"), store.poll(scope, "session-1", servletOrigin))
        assertTrue(receipt!!.isCompleted)
        assertTrue(receipt.getCompleted())
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "session-1", servletOrigin))
    }

    @Test
    fun invalidationCompletesReceiptAsNotConsumed() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        val lease = checkNotNull(store.expectResult(scope, "session-1", servletOrigin))
        val receipt = store.offerResult(lease, "result", servletOrigin)
        assertNotNull(receipt)
        store.invalidate()
        assertFalse(receipt!!.getCompleted())
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "session-1", servletOrigin))
    }

    @Test
    fun withdrawalCompletesReceiptAsNotConsumed() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        val lease = checkNotNull(store.expectResult(scope, "session-1", servletOrigin))
        val receipt = store.offerResult(lease, "result", servletOrigin)
        assertNotNull(receipt)
        assertTrue(store.withdraw(lease))
        assertFalse(receipt!!.getCompleted())
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "session-1", servletOrigin))
    }

    @Test
    fun pendingResultWaitsUntilTenMinutesThenPasses() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        assertNotNull(store.expectResult(scope, "session-1", servletOrigin))
        nowNanos += 9L * 60L * 1_000_000_000L
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, "session-1", servletOrigin))
        nowNanos += 59L * 1_000_000_000L
        assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, "session-1", servletOrigin))
        nowNanos += 2L * 1_000_000_000L
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "session-1", servletOrigin))
    }

    @Test
    fun uploadExpiresAfterTwoMinutes() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.putUpload(scope, "file-1", "upload"))
        nowNanos += 2L * 60L * 1_000_000_000L - 1L
        assertEquals("upload", store.takeUpload(scope, "file-1"))
        assertTrue(store.putUpload(scope, "file-2", "upload"))
        nowNanos += 2L * 60L * 1_000_000_000L
        assertNull(store.takeUpload(scope, "file-2"))
    }

    @Test
    fun oversizedUploadIsRejectedAndOnlyOneUploadMayWait() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        val oversized = "a".repeat(AfirmaDeferredInvocation.MAX_WIRE_BYTES + 1)
        assertFalse(store.putUpload(scope, "file-large", oversized))
        assertTrue(store.putUpload(scope, "file-1", "first"))
        assertFalse(store.putUpload(scope, "file-2", "second"))
        assertEquals("first", store.takeUpload(scope, "file-1"))
        assertTrue(store.putUpload(scope, "file-2", "second"))
    }

    @Test
    fun invalidIdsAndOversizedResultsAreRejected() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertNull(store.expectResult(scope, "bad/id", servletOrigin))
        assertFalse(store.putUpload(scope, "bad/id", "upload"))
        assertTrue(store.markBlocked(scope, servletOrigin))
        val lease = checkNotNull(store.expectResult(scope, "session-1", servletOrigin))
        assertNull(store.offerResult(lease, "a".repeat(AFIRMA_MAX_RESULT_CHARS + 1), servletOrigin))
    }

    @Test
    fun invalidationClearsStateAndReleasesWaiters() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        val lease = checkNotNull(store.expectResult(scope, "session-1", servletOrigin))
        val receipt = store.offerResult(lease, "result", servletOrigin)
        assertNotNull(receipt)
        val waiter = async { store.awaitReceipt(receipt!!, timeoutMillis = 1_000) }
        store.invalidate()
        assertFalse(waiter.await())
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "session-1", servletOrigin))
    }

    @Test
    fun blockedServletOriginsAreLimitedToFourPerScope() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        repeat(4) { index ->
            assertTrue(store.markBlocked(scope, "https://servlet$index.example"))
        }
        assertFalse(store.markBlocked(scope, "https://servlet4.example"))
        assertTrue(store.isBlocked(scope, "https://servlet0.example"))
        assertFalse(store.isBlocked(scope, "https://servlet4.example"))
    }

    @Test
    fun nonHttpsServletOriginIsRejected() = runBlocking {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        try {
            store.markBlocked(scope, "http://servlet.example")
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
        assertFalse(store.isBlocked(scope, "http://servlet.example"))
    }

    @Test
    fun consumedReservationCannotWithdrawOrOverwriteReplacement() {
        val scope = AfirmaRelayStore.Scope(1L, "https://page.example")
        assertTrue(store.markBlocked(scope, servletOrigin))
        val first = checkNotNull(store.expectResult(scope, "same", servletOrigin))
        assertNotNull(store.offerResult(first, "old", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Ready("old"), store.poll(scope, "same", servletOrigin))
        val replacement = checkNotNull(store.expectResult(scope, "same", servletOrigin))
        assertFalse(store.withdraw(first))
        assertNull(store.offerResult(first, "stale", servletOrigin))
        assertNull(store.offerResult(replacement, "unbound", null))
        assertNull(store.offerResult(replacement, "foreign", "https://foreign.example"))
        assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, "same", null))
        assertNotNull(store.offerResult(replacement, "new", servletOrigin))
        assertEquals(AfirmaRelayStore.PollResult.Ready("new"), store.poll(scope, "same", servletOrigin))
    }

    @Test
    fun seededLeaseReplacementRejectsExpiredAndConsumedOwnersAndForeignOrigins() {
        val random = kotlin.random.Random(202612086)
        repeat(64) { index ->
            val scope = AfirmaRelayStore.Scope(index.toLong() + 1, "https://page.example")
            val id = "session-$index"
            val origin = "https://servlet-$index.example"
            val foreign = "https://foreign-$index.example"
            assertTrue(store.markBlocked(scope, origin))
            assertTrue(store.markBlocked(scope, foreign))
            assertNull(store.expectResult(scope, id, null))
            val old = checkNotNull(store.expectResult(scope, id, origin))
            if (random.nextBoolean()) {
                nowNanos += 600_000_000_000L
                if (random.nextBoolean()) assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, id, origin))
            } else {
                assertNotNull(store.offerResult(old, "old", origin))
                assertEquals(AfirmaRelayStore.PollResult.Ready("old"), store.poll(scope, id, origin))
            }
            val live = checkNotNull(store.expectResult(scope, id, origin))
            assertFalse(store.withdraw(old))
            assertNull(store.offerResult(old, "stale", origin))
            for (invalid in listOf(null, foreign)) {
                assertNull(store.offerResult(live, "stale", invalid))
                assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, id, invalid))
            }
            assertEquals(AfirmaRelayStore.PollResult.Wait, store.poll(scope, id, origin))
            assertNotNull(store.offerResult(live, "live", origin))
            assertEquals(AfirmaRelayStore.PollResult.Pass, store.poll(scope, id, foreign))
            assertEquals(AfirmaRelayStore.PollResult.Ready("live"), store.poll(scope, id, origin))
        }
    }
}
