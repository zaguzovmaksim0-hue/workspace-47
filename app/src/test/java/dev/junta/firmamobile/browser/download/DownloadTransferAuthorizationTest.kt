package dev.junta.firmamobile.browser.download

import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTransferAuthorizationTest {

    private class ModelHarness(private val issuedAt: Long, private val url: URI, private val wrongUrl: URI) {
        var now = issuedAt
        val auth = DownloadTransferAuthorization(url, "GET") { now }
        var state = 0 // 0=RESERVED, 1=ACTIVE, 2=CLOSED
        var beginSuccesses = 0
        var finishSuccesses = 0
        var hasCancel = false
        var expectedCancelHits = 0
        var actualCancelHits = 0

        fun syncExpiration() {
            val elapsed = now - issuedAt
            if (state != 2 && (elapsed < 0L || elapsed >= DownloadTransferAuthorization.LIFETIME_NANOS)) {
                state = 2
                if (hasCancel) {
                    expectedCancelHits++
                    hasCancel = false
                }
            }
        }

        fun applyBeginOrMatch(isBegin: Boolean, useRight: Boolean) {
            syncExpiration()
            val candidate = if (useRight) url else wrongUrl
            if (!isBegin) {
                assertEquals(state == 0 && useRight, auth.matches(candidate, "GET"))
                return
            }
            val shouldStart = state == 0 && useRight
            if (shouldStart) {
                state = 1
                beginSuccesses++
            }
            assertEquals(shouldStart, auth.begin(candidate, "GET"))
        }

        fun applyTerminalOrCancel(op: Int) {
            when (op) {
                2 -> {
                    syncExpiration()
                    if (state == 1) hasCancel = true else expectedCancelHits++
                    auth.watchCancellation { actualCancelHits++ }
                }
                3 -> {
                    hasCancel = false
                    auth.clearCancellation()
                }
                4 -> {
                    syncExpiration()
                    val shouldFinish = state == 1
                    if (shouldFinish) {
                        state = 2
                        hasCancel = false
                        finishSuccesses++
                    }
                    assertEquals(shouldFinish, auth.finish())
                }
                else -> {
                    if (hasCancel) {
                        expectedCancelHits++
                        hasCancel = false
                    }
                    state = 2
                    auth.close()
                }
            }
        }
    }

    @Test
    fun lifecycleTransitionsFromReservedToActiveToClosedAreOneShot() {
        val now = 1_000L
        val target = URI("https://sede.example.es/receipt/42.pdf")
        val other = URI("https://sede.example.es/receipt/99.pdf")
        val auth = DownloadTransferAuthorization(target, "GET") { now }

        assertFalse(auth.isActive())
        assertFalse(auth.isClosed())
        assertTrue(auth.matches(target, "GET"))
        assertFalse(auth.matches(other, "GET"))
        assertFalse(auth.matches(target, "POST"))
        assertFalse(auth.matches(target, "get"))

        assertFalse(auth.finish())
        assertFalse(auth.begin(other, "GET"))
        assertFalse(auth.begin(target, "POST"))
        assertTrue(auth.matches(target, "GET"))

        assertTrue(auth.begin(target, "GET"))
        assertTrue(auth.isActive())
        assertFalse(auth.isClosed())
        assertFalse(auth.matches(target, "GET"))
        assertFalse(auth.begin(target, "GET"))

        assertTrue(auth.finish())
        assertFalse(auth.isActive())
        assertTrue(auth.isClosed())
        assertFalse(auth.finish())
        assertFalse(auth.begin(target, "GET"))
    }

    @Test
    fun watchCancellationInvokesImmediatelyOutsideActiveAndOnceOnClose() {
        val now = 10_000L
        val target = URI("https://sede.example.es/doc.pdf")
        val auth = DownloadTransferAuthorization(target, "POST") { now }

        var reservedHits = 0
        auth.watchCancellation { reservedHits++ }
        assertEquals(1, reservedHits)
        assertFalse(auth.isClosed())

        assertTrue(auth.begin(target, "POST"))
        var activeHits = 0
        auth.watchCancellation { activeHits++ }
        assertEquals(0, activeHits)

        auth.close()
        assertEquals(1, activeHits)
        assertTrue(auth.isClosed())

        auth.close()
        assertEquals(1, activeHits)

        var closedHits = 0
        auth.watchCancellation { closedHits++ }
        assertEquals(1, closedHits)
    }

    @Test
    fun clearCancellationAndNormalFinishDoNotInvokeCallback() {
        val now = 5_000L
        val target = URI("https://sede.example.es/doc.pdf")

        val cleared = DownloadTransferAuthorization(target, "GET") { now }
        assertTrue(cleared.begin(target, "GET"))
        var clearedHits = 0
        cleared.watchCancellation { clearedHits++ }
        cleared.clearCancellation()
        cleared.close()
        assertEquals(0, clearedHits)

        val finished = DownloadTransferAuthorization(target, "GET") { now }
        assertTrue(finished.begin(target, "GET"))
        var finishedHits = 0
        finished.watchCancellation { finishedHits++ }
        assertTrue(finished.finish())
        finished.close()
        assertEquals(0, finishedHits)
    }

    @Test
    fun expirationAtExactLifetimeBoundaryClosesAndTriggersCancellation() {
        val issuedAt = 100_000L
        var now = issuedAt
        val target = URI("https://sede.example.es/file.pdf")
        val auth = DownloadTransferAuthorization(target, "GET") { now }

        now = issuedAt + DownloadTransferAuthorization.LIFETIME_NANOS - 1L
        assertTrue(auth.matches(target, "GET"))
        assertTrue(auth.begin(target, "GET"))
        var cancelCount = 0
        auth.watchCancellation { cancelCount++ }
        assertTrue(auth.isActive())
        assertEquals(0, cancelCount)

        now = issuedAt + DownloadTransferAuthorization.LIFETIME_NANOS
        assertFalse(auth.isActive())
        assertTrue(auth.isClosed())
        assertEquals(1, cancelCount)
        assertFalse(auth.finish())
        auth.close()
        assertEquals(1, cancelCount)
    }

    @Test
    fun clockRollbackInvalidatesAuthorizationImmediately() {
        val issuedAt = 50_000L
        var now = issuedAt
        val target = URI("https://sede.example.es/file.pdf")
        val auth = DownloadTransferAuthorization(target, "GET") { now }
        assertTrue(auth.begin(target, "GET"))
        var cancelCount = 0
        auth.watchCancellation { cancelCount++ }

        now = issuedAt - 1L
        assertFalse(auth.isActive())
        assertTrue(auth.isClosed())
        assertEquals(1, cancelCount)
        assertFalse(auth.begin(target, "GET"))
    }

    @Test
    fun cancellationCallbackRunsOutsideMonitorAllowingReentrantInspection() {
        val issuedAt = 20_000L
        var now = issuedAt
        val target = URI("https://sede.example.es/file.pdf")
        val auth = DownloadTransferAuthorization(target, "GET") { now }
        assertTrue(auth.begin(target, "GET"))

        var observedClosed = false
        var observedActive = true
        var heldLockDuringExpiry = true
        auth.watchCancellation {
            heldLockDuringExpiry = Thread.holdsLock(auth)
            observedClosed = auth.isClosed()
            observedActive = auth.isActive()
        }

        now = issuedAt + DownloadTransferAuthorization.LIFETIME_NANOS
        assertFalse(auth.isActive())
        assertFalse(heldLockDuringExpiry)
        assertTrue(observedClosed)
        assertFalse(observedActive)

        val closeAuth = DownloadTransferAuthorization(target, "GET") { issuedAt }
        assertTrue(closeAuth.begin(target, "GET"))
        var heldLockDuringClose = true
        closeAuth.watchCancellation { heldLockDuringClose = Thread.holdsLock(closeAuth) }
        closeAuth.close()
        assertFalse(heldLockDuringClose)
    }

    @Test
    fun seededPropertyRandomOperationSequencesPreserveStateMachineInvariants() {
        val rng = Random(13037)
        val url = URI("https://sede.example.es/receipt.pdf")
        val wrongUrl = URI("https://sede.example.es/other.pdf")
        repeat(200) {
            val issuedAt = rng.nextLong(1_000L, 1_000_000L)
            val harness = ModelHarness(issuedAt, url, wrongUrl)
            repeat(rng.nextInt(15, 30)) {
                val op = rng.nextInt(8)
                when {
                    op <= 1 -> harness.applyBeginOrMatch(op == 1, rng.nextBoolean())
                    op <= 5 -> harness.applyTerminalOrCancel(op)
                    op == 6 -> harness.now += rng.nextLong(1L, DownloadTransferAuthorization.LIFETIME_NANOS / 2)
                    else -> harness.now = issuedAt - rng.nextLong(1L, 1_000L)
                }
                harness.syncExpiration()
                assertEquals(harness.state == 1, harness.auth.isActive())
                assertEquals(harness.state == 2, harness.auth.isClosed())
                assertEquals(harness.expectedCancelHits, harness.actualCancelHits)
                assertTrue(
                    harness.beginSuccesses <= 1 &&
                        harness.finishSuccesses <= 1 &&
                        harness.finishSuccesses <= harness.beginSuccesses,
                )
            }
        }
    }
}
