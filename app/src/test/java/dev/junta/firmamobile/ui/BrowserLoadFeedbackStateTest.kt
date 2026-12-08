package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.NavigationAttemptTracker
import dev.junta.firmamobile.browser.markFailed
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLoadFeedbackStateTest {
    @Test
    fun admittedPreConnectLoadIsImmediatelyVisibleAndTimesOutWithoutAStart() {
        val pending = BrowserLoadFeedbackState().begin("https://www.sevilla.org/")
        assertTrue(pending.pending)
        assertFalse(pending.slow)
        assertEquals(8_000L, SLOW_LOAD_HINT_DELAY_MS)
        val slow = pending.timeout(pending.token)
        assertTrue(slow.pending)
        assertTrue(slow.slow)
        assertEquals(slow.copy(awaitingStart = false), slow.started())
    }

    @Test
    fun retryRejectsPriorTimerAndSettledAttemptsCannotBeRevived() {
        val first = BrowserLoadFeedbackState().begin().let { it.timeout(it.token) }
        val retry = first.begin("https://ov.dipalme.org/")
        assertTrue(retry.token > first.token)
        assertFalse(retry.slow)
        assertEquals(retry, retry.timeout(first.token))
        assertEquals(retry, retry.settle(first.token))
        repeat(4) { // commit, finish, accepted error and cancellation share settlement.
            val settled = retry.timeout(retry.token).settle(retry.token)
            assertFalse(settled.pending)
            assertFalse(settled.slow)
            assertNull(settled.retryUrl)
            assertEquals(settled, settled.timeout(retry.token))
        }
    }

    @Test
    fun anUnreservedSubsequentDocumentStartCreatesNewAttempt() {
        val first = BrowserLoadFeedbackState().begin().started()
        val next = first.timeout(first.token).started()
        assertTrue(next.token > first.token)
        assertFalse(next.slow)
        assertEquals(next, next.timeout(first.token))
    }

    @Test
    fun redirectsKeepElapsedWaitAndDoNotReplayPostAsGet() {
        val first = BrowserLoadFeedbackState().begin("https://example.org/first")
        val redirected = first.timeout(first.token).redirect(null)
        assertEquals(first.token, redirected.token)
        assertTrue(redirected.slow)
        assertNull(redirected.retryUrl)
    }

    @Test
    fun trackerRejectedCallbacksCannotDismissNewerPreConnectAttempt() {
        val tracker = NavigationAttemptTracker()
        val old = "https://www.sevilla.org/"
        val next = "https://ov.dipalme.org/"
        tracker.onStart(old, 1)
        val first = BrowserLoadFeedbackState().begin(old)
        tracker.onProvisionalNavigation(next, 1)
        var feedback = first.begin(next)
        if (tracker.snapshotForFinish(old, 1, old) != null) feedback = feedback.settle()
        if (tracker.markFailed(old, 1, old)) feedback = feedback.settle()
        assertTrue(feedback.pending)
        assertEquals(feedback, feedback.timeout(first.token))
        assertTrue(feedback.timeout(feedback.token).slow)
        assertTrue(tracker.markFailed(next, 1, old))
        feedback = feedback.settle()
        assertFalse(feedback.pending)
        assertFalse(feedback.timeout(feedback.token).slow)
    }

    @Test
    fun preStartTlsFailureRequiresIndependentMainFrameEvidence() {
        val tracker = NavigationAttemptTracker()
        val target = "https://sede.dipgra.es/"
        tracker.onProvisionalNavigation(target, 1)
        assertFalse(tracker.isStaleError(target, null, 1, requireKnownTarget = true))
        assertTrue(tracker.isStaleError("https://example.org/image.png", null, 1, requireKnownTarget = true))
    }

    @Test
    fun displayedAAndPreStartFailureOfGetBRetainsOnlyBForRetry() {
        val tracker = NavigationAttemptTracker()
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        tracker.onStart(a, 1)
        tracker.onProvisionalNavigation(b, 2)
        val pending = BrowserLoadFeedbackState().begin(b)
        assertTrue(tracker.markFailed(b, 2, a))
        val failed = pending.timeout(pending.token).fail()
        assertFalse(failed.pending)
        assertFalse(failed.slow)
        assertEquals(b, failed.failedRetryUrl)
        assertNull(failed.retire().failedRetryUrl)
        val retry = failed.begin(failed.failedRetryUrl)
        assertEquals(b, retry.retryUrl)
        assertNull(retry.failedRetryUrl)
        assertNull(failed.begin().fail().failedRetryUrl)
    }

    @Test
    fun seededFailureRetryKeepsOnlyCurrentGetAndIgnoresRetiredTokens() {
        val random = Random(0xB2026)
        repeat(160) {
            val old = BrowserLoadFeedbackState().begin("https://portal.example/old")
            val url = "https://portal.example/${random.nextLong()}"
            val get = random.nextBoolean()
            val pending = old.begin(url.takeIf { get })
            assertEquals(pending, pending.fail(old.token))
            val failed = pending.timeout(pending.token).fail()
            assertEquals(url.takeIf { get }, failed.failedRetryUrl)
            assertFalse(failed.pending || failed.slow)
            assertEquals(failed, failed.timeout(pending.token))
            assertNull(failed.retire().failedRetryUrl)
            val next = failed.begin()
            assertNull(next.failedRetryUrl)
            assertNull(next.fail().failedRetryUrl)
        }
    }

    @Test
    fun retirementClearsRetryCapabilityAndOwnerEvenIfErrorSurfaceWasActive() {
        val target = "https://portal.example/auth?ticket=private"
        val failed = BrowserLoadFeedbackState().begin(target, ownerEpoch = 8).fail()
        assertEquals(target, failed.retryTarget(8))
        assertNull(failed.retryTarget(9))
        val retired = failed.retire()
        assertNull(retired.failedRetryUrl)
        assertNull(retired.retryUrl)
        assertNull(retired.ownerEpoch)
        assertNull(retired.retryTarget(8))
        assertEquals(retired, retired.timeout(failed.token))
        assertEquals(retired, retired.fail(failed.token, target))
    }

    @Test
    fun passiveStartOrFailureBeforeUiAdmissionDeliversOnlyConfirmedGet() {
        val random = Random(0xB202602)
        repeat(160) {
            val a = "https://portal.example/a"
            val b = "https://portal.example/b/${random.nextLong()}"
            val epoch = random.nextLong(1, 100)
            val get = random.nextBoolean()
            val tracker = NavigationAttemptTracker()
            tracker.onStart(a, epoch)
            tracker.snapshotForFinish(a, epoch, a)
            val revision = checkNotNull(
                tracker.onProvisionalNavigation(b, epoch, explicit = false, isPost = !get, retryGetUrl = b.takeIf { get }),
            )
            var feedback = BrowserLoadFeedbackState().begin(a, ownerEpoch = epoch)
            if (random.nextBoolean()) {
                val start = tracker.onStart(b, epoch)
                feedback = feedback.started(start.retryGetUrl)
                assertEquals(b.takeIf { get }, feedback.retryUrl)
            }
            val failure = checkNotNull(tracker.recordFailure(b, epoch, a))
            feedback = feedback.fail(failedRetryUrl = failure.retryGetUrl)
            assertEquals(b.takeIf { get }, feedback.retryTarget(epoch))
            assertFalse(feedback.pending || feedback.slow)
            assertTrue(revision != tracker.presentationRevisionSnapshot)
            assertNull(tracker.currentAttempt?.retryGetUrl)
            assertNull(feedback.retire().retryTarget(epoch))
        }
    }

    @Test
    fun seededRetirementClearsAllOwnerBoundRetryCapabilities() {
        val random = Random(0xB202604)
        repeat(160) {
            val epoch = random.nextLong(1, Long.MAX_VALUE)
            val url = "https://portal.example/${random.nextLong()}"
            val pending = BrowserLoadFeedbackState().begin(url, ownerEpoch = epoch)
            val failed = pending.fail()
            assertEquals(url, failed.retryTarget(epoch))
            assertNull(failed.retryTarget(epoch - 1))
            val retired = if (random.nextBoolean()) failed.retire() else failed.settle()
            assertNull(retired.failedRetryUrl)
            assertNull(retired.retryTarget(epoch))
            assertNull(retired.retryUrl)
            assertNull(retired.ownerEpoch)
        }
    }

    @Test
    fun seededTerminalSettlementNeverKeepsLoadingOrSlowHint() {
        val random = Random(0xB202605)
        repeat(120) {
            var feedback = BrowserLoadFeedbackState().begin()
            repeat(random.nextInt(1, 8)) {
                feedback = if (random.nextBoolean()) feedback.started() else feedback.redirect(null)
                feedback = feedback.timeout(feedback.token)
            }
            val terminal = if (random.nextBoolean()) feedback.fail() else feedback.settle()
            assertFalse(terminal.pending || terminal.slow || terminal.awaitingStart)
            assertEquals(terminal, terminal.timeout(feedback.token))
        }
    }


    @Test
    fun seededInterleavingsPreserveMonotonicTokensAndRejectAllRetiredCallbacks() {
        val random = Random(6942026)
        repeat(128) {
            var actual = BrowserLoadFeedbackState()
            var modelToken = 0L
            var modelPending = false
            var modelSlow = false
            var awaitingStart = false
            repeat(128) {
                val supplied = random.nextLong(modelToken + 2)
                when (random.nextInt(5)) {
                    0 -> {
                        actual = actual.begin()
                        modelToken++
                        modelPending = true
                        modelSlow = false
                        awaitingStart = true
                    }
                    1 -> {
                        actual = actual.started()
                        if (!modelPending || !awaitingStart) {
                            modelToken++
                            modelPending = true
                            modelSlow = false
                        }
                        awaitingStart = false
                    }
                    2 -> {
                        actual = actual.timeout(supplied)
                        if (modelPending && supplied == modelToken) modelSlow = true
                    }
                    3 -> {
                        actual = actual.settle(supplied)
                        if (supplied == modelToken) {
                            modelPending = false
                            modelSlow = false
                            awaitingStart = false
                        }
                    }
                    else -> {
                        actual = actual.redirect(null)
                        if (!modelPending) {
                            modelToken++
                            modelPending = true
                            modelSlow = false
                        }
                        awaitingStart = true
                    }
                }
                assertEquals(modelToken, actual.token)
                assertEquals(modelPending, actual.pending)
                assertEquals(modelSlow, actual.slow)
                assertEquals(awaitingStart, actual.awaitingStart)
                assertFalse(actual.slow && !actual.pending)
            }
        }
    }
}
