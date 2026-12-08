package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.NavigationAttemptTracker
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PortalErrorRecoveryPolicyTest {
    private val target = "https://sede.example/mi-expediente"
    private val epoch = 13L

    @Test
    fun everyHttpStatusMethodAndNetworkConditionRequiresIndependentGetEvidence() {
        val seed = Random(0x130408)
        val conditions = PortalNetworkCondition.values().toList()
        val methods = listOf("GET", "POST", null, "", "HEAD", "get", " GET")
        for (status in (100..599).shuffled(seed)) {
            for (signal in conditions.shuffled(seed)) {
                val expected = expectedIssue(status, signal)
                for (method in methods.shuffled(seed)) {
                    for (ticket in listOf(target, null, "")) {
                        val result = PortalErrorRecoveryPolicy.resolve(status, signal, method, ticket)
                        assertEquals(expected, result?.issue)
                        if (result != null) {
                            val proven = method == "GET" && ticket == target
                            val retryable = expected in setOf(
                                PortalRecoveryIssue.SLOW, PortalRecoveryIssue.TIMEOUT, PortalRecoveryIssue.CONNECTION,
                            )
                            assertEquals(target.takeIf { proven && retryable }, result.retryGetUrl)
                            if (!proven) assertEquals(R.string.wave13_recovery_check_receipt, result.adviceRes)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun unknownOrSubmittedFormNeverSuggestsRetryEvenWithAnOldGetTicket() {
        val state = BrowserLoadFeedbackState().begin(target, epoch).fail()
        for (method in listOf("POST", null)) {
            val advice = requireNotNull(state.recoveryFor(state.observationRevision, epoch, method, status = 503))
            assertEquals(PortalRecoveryIssue.UNAVAILABLE, advice.issue)
            assertEquals(R.string.wave13_recovery_check_receipt, advice.adviceRes)
            assertNull(advice.retryGetUrl)
            val timeout = requireNotNull(
                state.recoveryFor(state.observationRevision, epoch, method, network = PortalNetworkCondition.TIMEOUT),
            )
            assertNull(timeout.retryGetUrl)
        }
    }

    @Test
    fun aSlowGetIsNotATimeoutAndLateCallbacksHaveNoRecoveryAuthority() {
        val active = BrowserLoadFeedbackState().begin(target, epoch)
        assertNull(active.recoveryFor(active.observationRevision, epoch, "GET"))
        val slow = active.timeout(active.token)
        val advice = requireNotNull(slow.recoveryFor(slow.observationRevision, epoch, "GET"))
        assertEquals(PortalRecoveryIssue.SLOW, advice.issue)
        assertEquals(target, advice.retryGetUrl)
        val timeout = requireNotNull(slow.recoveryFor(slow.observationRevision, epoch, "GET", network = PortalNetworkCondition.TIMEOUT))
        assertEquals(PortalRecoveryIssue.TIMEOUT, timeout.issue)
        assertNull(slow.recoveryFor(slow.observationRevision, epoch + 1, "GET", status = 403))
        val next = slow.begin("https://sede.example/otra", epoch)
        assertNull(next.recoveryFor(slow.observationRevision, epoch, "GET", status = 429))
        val retired = slow.retire()
        assertNull(retired.recoveryFor(retired.observationRevision, epoch, "GET", status = 503))
        val redirected = slow.redirect(null)
        assertNull(redirected.recoveryFor(redirected.observationRevision, epoch, "GET")?.retryGetUrl)
    }

    @Test
    fun lateFailureFromBeforeRedirectIsRejectedInSameEpoch() {
        val a = BrowserLoadFeedbackState().begin(target, epoch)
        val b = a.timeout(a.token).redirect("$target/redirect")
        assertEquals(a.token, b.token)
        assertEquals(true, b.slow)
        assertNull(b.recoveryFor(a.observationRevision, epoch, "GET", status = 503))
        assertEquals(b, b.fail(a.token, target, a.observationRevision))
        val current = requireNotNull(b.recoveryFor(
            b.observationRevision, epoch, "GET", network = PortalNetworkCondition.FAILED,
        ))
        assertEquals("$target/redirect", current.retryGetUrl)
    }

    @Test
    fun signInAndBusyDoNotOfferAnImmediateReplayEvenForConfirmedGet() {
        val active = BrowserLoadFeedbackState().begin(target, epoch).fail()
        for (code in listOf(401, 403, 429, 500, 502, 503, 599)) {
            val feedback = requireNotNull(active.recoveryFor(active.observationRevision, epoch, "GET", status = code))
            assertNull(feedback.retryGetUrl)
            val expected = if (code in listOf(401, 403)) R.string.wave13_recovery_sign_in else R.string.wave13_recovery_later
            assertEquals(expected, feedback.adviceRes)
        }
        assertNull(PortalErrorRecoveryPolicy.resolve(200, PortalNetworkCondition.NONE, "GET", target))
    }

    @Test
    fun sameDocumentNonGetAfterStartRevokesTheActiveTicketWithoutChangingIdentity() {
        val random = Random(0x130413)
        repeat(100) {
            val url = "$target/${random.nextLong()}"
            val owner = random.nextLong(1, 10_000)
            val tracker = NavigationAttemptTracker()
            tracker.onProvisionalNavigation(url, owner, retryGetUrl = url)
            val started = tracker.onStart(url, owner)
            assertEquals(url, started.retryGetUrl)
            val revision = tracker.onProvisionalNavigation(url, owner, explicit = false, isPost = random.nextBoolean())
            assertNotNull(revision)
            assertEquals(started.attemptId, tracker.currentAttempt?.attemptId)
            assertNull(tracker.onProvisionalNavigation(url, owner, explicit = false, retryGetUrl = url))
            val failure = requireNotNull(tracker.recordFailure(url, owner, url))
            assertNull(failure.retryGetUrl)
        }
    }

    private fun expectedIssue(status: Int, signal: PortalNetworkCondition): PortalRecoveryIssue? = when (status) {
        401, 403 -> PortalRecoveryIssue.SIGN_IN
        429, in 500..599 -> PortalRecoveryIssue.UNAVAILABLE
        in 400..499 -> PortalRecoveryIssue.OTHER_HTTP
        else -> when (signal) {
            PortalNetworkCondition.NONE -> null
            PortalNetworkCondition.SLOW -> PortalRecoveryIssue.SLOW
            PortalNetworkCondition.TIMEOUT -> PortalRecoveryIssue.TIMEOUT
            PortalNetworkCondition.FAILED -> PortalRecoveryIssue.CONNECTION
        }
    }
}
