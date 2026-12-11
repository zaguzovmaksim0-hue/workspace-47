package dev.junta.firmamobile.ui.polish

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkWebViewAntiFlashPolicyTest {

    @Test
    fun lightModeKeepsCoverHiddenAcrossFullNavigationLifecycle() {
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = false)

        assertEquals(AntiFlashCoverPhase.HIDDEN, policy.state.phase)
        assertFalse(policy.state.isCoverVisible)
        assertEquals(0f, policy.state.targetAlpha, 0f)

        val started = policy.onPageStarted("https://sede.agenciatributaria.gob.es/", nowMs = 1_000L)
        assertEquals(AntiFlashCoverPhase.HIDDEN, started.phase)
        assertFalse(started.isCoverVisible)
        assertNull(started.timeoutDeadlineMs)
        assertEquals(1L, started.navigationId)

        val committed = policy.onPageCommitVisible("https://sede.agenciatributaria.gob.es/")
        assertEquals(AntiFlashCoverPhase.HIDDEN, committed.phase)
        assertFalse(committed.revealedByTimeout)

        val timedOut = policy.onSafetyTimeout(nowMs = 10_000L)
        assertEquals(AntiFlashCoverPhase.HIDDEN, timedOut.phase)
        assertFalse(timedOut.revealedByTimeout)
    }

    @Test
    fun darkModeCoversOnPageStartedAndFadesOutOnPageCommitVisible() {
        val policy = DarkWebViewAntiFlashPolicy(
            darkModeEnabled = true,
            safetyTimeoutMs = 1_500L,
            fadeOutDurationMs = 180L,
        )

        val started = policy.onPageStarted("https://sede.administracion.gob.es/", nowMs = 2_000L)
        assertEquals(AntiFlashCoverPhase.OPAQUE, started.phase)
        assertTrue(started.isCoverVisible)
        assertTrue(started.isOpaque)
        assertEquals(1f, started.targetAlpha, 0f)
        assertEquals(3_500L, started.timeoutDeadlineMs)
        assertFalse(started.revealedByTimeout)

        val committed = policy.onPageCommitVisible("https://sede.administracion.gob.es/")
        assertEquals(AntiFlashCoverPhase.FADING_OUT, committed.phase)
        assertTrue(committed.isCoverVisible)
        assertFalse(committed.isOpaque)
        assertEquals(0f, committed.targetAlpha, 0f)
        assertNull(committed.timeoutDeadlineMs)
        assertFalse(committed.revealedByTimeout)

        val completed = policy.onFadeOutCompleted(committed.navigationId)
        assertEquals(AntiFlashCoverPhase.HIDDEN, completed.phase)
        assertFalse(completed.isCoverVisible)
    }

    @Test
    fun safetyTimeoutRevealsStalledDarkNavigationAtDeadlineAndNotBefore() {
        val policy = DarkWebViewAntiFlashPolicy(
            darkModeEnabled = true,
            safetyTimeoutMs = 1_200L,
            fadeOutDurationMs = 150L,
        )

        val started = policy.onPageStarted("https://clave.gob.es/", nowMs = 5_000L)
        assertEquals(6_200L, started.timeoutDeadlineMs)

        val beforeDeadline = policy.onSafetyTimeout(nowMs = 6_199L, navigationId = started.navigationId)
        assertEquals(AntiFlashCoverPhase.OPAQUE, beforeDeadline.phase)
        assertFalse(beforeDeadline.revealedByTimeout)

        val atDeadline = policy.onSafetyTimeout(nowMs = 6_200L, navigationId = started.navigationId)
        assertEquals(AntiFlashCoverPhase.FADING_OUT, atDeadline.phase)
        assertTrue(atDeadline.revealedByTimeout)
        assertNull(atDeadline.timeoutDeadlineMs)

        val completed = policy.onFadeOutCompleted(atDeadline.navigationId)
        assertEquals(AntiFlashCoverPhase.HIDDEN, completed.phase)
        assertTrue(completed.revealedByTimeout)
    }

    @Test
    fun safetyTimeoutAfterPageCommitVisibleIsNoOp() {
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true, safetyTimeoutMs = 1_000L)

        val started = policy.onPageStarted("https://sede.fnmt.gob.es/", nowMs = 100L)
        policy.onPageCommitVisible(navigationId = started.navigationId)

        val afterTimeout = policy.onSafetyTimeout(nowMs = 5_000L, navigationId = started.navigationId)
        assertEquals(AntiFlashCoverPhase.FADING_OUT, afterTimeout.phase)
        assertFalse(afterTimeout.revealedByTimeout)
    }

    @Test
    fun repeatedNavigationsIgnoreStaleCommitTimeoutAndFadeCallbacks() {
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true, safetyTimeoutMs = 1_000L)

        val nav1 = policy.onPageStarted("https://portal.example/step1", nowMs = 1_000L)
        policy.onPageCommitVisible(navigationId = nav1.navigationId)
        assertEquals(AntiFlashCoverPhase.FADING_OUT, policy.state.phase)

        // Second navigation starts while nav1 is still fading out.
        val nav2 = policy.onPageStarted("https://portal.example/step2", nowMs = 1_100L)
        assertEquals(AntiFlashCoverPhase.OPAQUE, nav2.phase)
        assertEquals(nav1.navigationId + 1L, nav2.navigationId)
        assertEquals(2_100L, nav2.timeoutDeadlineMs)

        // Stale callbacks from nav1 must not disturb nav2's opaque cover.
        assertEquals(AntiFlashCoverPhase.OPAQUE, policy.onFadeOutCompleted(nav1.navigationId).phase)
        assertEquals(AntiFlashCoverPhase.OPAQUE, policy.onPageCommitVisible(navigationId = nav1.navigationId).phase)
        assertEquals(
            AntiFlashCoverPhase.OPAQUE,
            policy.onPageFinished("https://portal.example/step1", navigationId = nav1.navigationId).phase,
        )
        assertEquals("https://portal.example/step2", policy.state.activeUrl)
        assertEquals(
            AntiFlashCoverPhase.OPAQUE,
            policy.onSafetyTimeout(nowMs = 9_999L, navigationId = nav1.navigationId).phase,
        )

        // Valid commit for nav2 transitions cleanly to fade-out and then hidden.
        val nav2Committed = policy.onPageCommitVisible("https://portal.example/step2", navigationId = nav2.navigationId)
        assertEquals(AntiFlashCoverPhase.FADING_OUT, nav2Committed.phase)
        assertEquals(AntiFlashCoverPhase.HIDDEN, policy.onFadeOutCompleted(nav2.navigationId).phase)

        // Third navigation re-arms cleanly from HIDDEN.
        val nav3 = policy.onPageStarted("https://portal.example/step3", nowMs = 4_000L)
        assertEquals(AntiFlashCoverPhase.OPAQUE, nav3.phase)
        assertEquals(nav2.navigationId + 1L, nav3.navigationId)
    }

    @Test
    fun staleOnPageFinishedFromPreviousNavigationWithSameUrlIsIgnored() {
        val sameUrl = "https://sede.agenciatributaria.gob.es/tramite"
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true, safetyTimeoutMs = 1_500L)

        val nav1 = policy.onPageStarted(sameUrl, nowMs = 1_000L)
        val nav2 = policy.onPageStarted(sameUrl, nowMs = 1_300L)
        assertEquals(nav1.navigationId + 1L, nav2.navigationId)

        val afterStaleFinished = policy.onPageFinished(url = sameUrl, navigationId = nav1.navigationId)
        assertEquals(AntiFlashCoverPhase.OPAQUE, afterStaleFinished.phase)
        assertTrue(afterStaleFinished.isOpaque)
        assertEquals(nav2.navigationId, afterStaleFinished.navigationId)
        assertEquals(2_800L, afterStaleFinished.timeoutDeadlineMs)
        assertFalse(afterStaleFinished.revealedByTimeout)

        val afterActiveFinished = policy.onPageFinished(url = sameUrl, navigationId = nav2.navigationId)
        assertEquals(AntiFlashCoverPhase.FADING_OUT, afterActiveFinished.phase)
        assertNull(afterActiveFinished.timeoutDeadlineMs)
        assertFalse(afterActiveFinished.revealedByTimeout)

        val hidden = policy.onFadeOutCompleted(nav2.navigationId)
        assertEquals(AntiFlashCoverPhase.HIDDEN, hidden.phase)
        assertFalse(hidden.isCoverVisible)
    }

    @Test
    fun staleVisualCommitFromPreviousNavigationWithSameUrlIsIgnored() {
        val sameUrl = "https://sede.administracion.gob.es/ciudadano"
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true, safetyTimeoutMs = 1_500L)

        val nav1 = policy.onPageStarted(sameUrl, nowMs = 2_000L)
        val nav2 = policy.onPageStarted(sameUrl, nowMs = 2_400L)
        assertEquals(nav1.navigationId + 1L, nav2.navigationId)

        val afterStaleCommit = policy.onPageCommitVisible(url = sameUrl, navigationId = nav1.navigationId)
        assertEquals(AntiFlashCoverPhase.OPAQUE, afterStaleCommit.phase)
        assertTrue(afterStaleCommit.isOpaque)
        assertEquals(nav2.navigationId, afterStaleCommit.navigationId)
        assertEquals(3_900L, afterStaleCommit.timeoutDeadlineMs)

        val afterActiveCommit = policy.onPageCommitVisible(url = sameUrl, navigationId = nav2.navigationId)
        assertEquals(AntiFlashCoverPhase.FADING_OUT, afterActiveCommit.phase)
        assertNull(afterActiveCommit.timeoutDeadlineMs)
        assertFalse(afterActiveCommit.revealedByTimeout)

        val hidden = policy.onFadeOutCompleted(nav2.navigationId)
        assertEquals(AntiFlashCoverPhase.HIDDEN, hidden.phase)
        assertFalse(hidden.isCoverVisible)
    }

    @Test
    fun nonPositiveAndFutureNavigationIdsAreIgnoredByCommitAndFinish() {
        val url = "https://sede.gob.es/cert"
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true, safetyTimeoutMs = 1_000L)
        val active = policy.onPageStarted(url, nowMs = 500L)

        assertEquals(AntiFlashCoverPhase.OPAQUE, policy.onPageFinished(url, navigationId = 0L).phase)
        assertEquals(AntiFlashCoverPhase.OPAQUE, policy.onPageFinished(url, navigationId = -1L).phase)
        assertEquals(
            AntiFlashCoverPhase.OPAQUE,
            policy.onPageFinished(url, navigationId = active.navigationId + 1L).phase,
        )
        assertEquals(AntiFlashCoverPhase.OPAQUE, policy.onPageCommitVisible(url, navigationId = 0L).phase)
        assertEquals(AntiFlashCoverPhase.OPAQUE, policy.onPageCommitVisible(url, navigationId = -1L).phase)
        assertEquals(
            AntiFlashCoverPhase.OPAQUE,
            policy.onPageCommitVisible(url, navigationId = active.navigationId + 1L).phase,
        )
        assertEquals(1_500L, policy.state.timeoutDeadlineMs)
    }

    @Test
    fun switchingFromDarkToLightClearsActiveCoverImmediately() {
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true)
        policy.onPageStarted("https://sede.juntadeandalucia.es/", nowMs = 500L)
        assertEquals(AntiFlashCoverPhase.OPAQUE, policy.state.phase)

        val lightState = policy.setDarkMode(false)
        assertEquals(AntiFlashCoverPhase.HIDDEN, lightState.phase)
        assertFalse(lightState.darkModeEnabled)
        assertNull(lightState.timeoutDeadlineMs)
    }

    @Test
    fun switchingFromLightToDarkDoesNotCoverIdlePageUntilNextNavigation() {
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = false)
        policy.onPageStarted("https://sede.juntadeandalucia.es/", nowMs = 500L)

        val darkIdle = policy.setDarkMode(true)
        assertEquals(AntiFlashCoverPhase.HIDDEN, darkIdle.phase)
        assertTrue(darkIdle.darkModeEnabled)

        val nextNav = policy.onPageStarted("https://sede.juntadeandalucia.es/tramite", nowMs = 1_500L)
        assertEquals(AntiFlashCoverPhase.OPAQUE, nextNav.phase)
    }

    @Test
    fun onPageFinishedActsAsFallbackWhenCommitVisibleWasMissed() {
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true)
        val started = policy.onPageStarted("https://sede.gob.es/error", nowMs = 100L)

        val finished = policy.onPageFinished("https://sede.gob.es/error", navigationId = started.navigationId)
        assertEquals(AntiFlashCoverPhase.FADING_OUT, finished.phase)
        assertFalse(finished.revealedByTimeout)
    }

    @Test
    fun zeroFadeDurationTransitionsDirectlyToHidden() {
        val policy = DarkWebViewAntiFlashPolicy(
            darkModeEnabled = true,
            safetyTimeoutMs = 1_000L,
            fadeOutDurationMs = 0L,
        )

        val started = policy.onPageStarted("https://sede.gob.es/", nowMs = 0L)
        assertEquals(AntiFlashCoverPhase.OPAQUE, started.phase)

        val committed = policy.onPageCommitVisible(navigationId = started.navigationId)
        assertEquals(AntiFlashCoverPhase.HIDDEN, committed.phase)
        assertFalse(committed.isCoverVisible)
    }

    @Test
    fun resetClearsCoverAndInvalidatesPreviousNavigationCallbacks() {
        val policy = DarkWebViewAntiFlashPolicy(darkModeEnabled = true)
        val started = policy.onPageStarted("https://sede.gob.es/", nowMs = 100L)

        val resetState = policy.reset()
        assertEquals(AntiFlashCoverPhase.HIDDEN, resetState.phase)
        assertNull(resetState.activeUrl)
        assertNull(resetState.timeoutDeadlineMs)
        assertTrue(resetState.darkModeEnabled)
        assertEquals(started.navigationId + 1L, resetState.navigationId)

        assertEquals(AntiFlashCoverPhase.HIDDEN, policy.onPageCommitVisible(navigationId = started.navigationId).phase)
        assertEquals(
            AntiFlashCoverPhase.HIDDEN,
            policy.onPageFinished("https://sede.gob.es/", navigationId = started.navigationId).phase,
        )
        assertNull(policy.state.activeUrl)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPositiveSafetyTimeoutIsRejected() {
        DarkWebViewAntiFlashPolicy(safetyTimeoutMs = 0L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeFadeOutDurationIsRejected() {
        DarkWebViewAntiFlashPolicy(fadeOutDurationMs = -1L)
    }
}
