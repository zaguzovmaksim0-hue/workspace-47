package dev.junta.firmamobile.sessionwatch

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionWatchInvariantTest {
    @Test
    fun seededForegroundAndCookieTracesMatchIndependentExpirationLedger() {
        val random = Random(0x5510_2026)
        repeat(512) {
            var now = random.nextLong(0, 1_000_000)
            val window = WarningWindow(random.nextLong(5_000, 24_000), random.nextLong(1, 5_000))
            val idle = random.nextLong(5_000, 85_000)
            val maximum = random.nextLong(1, 160_000)
            val seconds = random.nextLong(1, 200)
            val absoluteEnd = now + maximum
            var idleEnd = now + idle
            var cookieEnd = now + seconds * 1_000
            var foreground = true
            var expired = false
            var state = SessionWatch.start(
                SessionPortal.entries.random(random),
                now,
                SessionLimits(idle, maximum, CookieLifetime(seconds)),
                window,
            )
            repeat(64) {
                now += random.nextLong(1, 3_001)
                val newAge = random.nextLong(0, 100)
                val event = when (random.nextInt(8)) {
                    0 -> SessionEvent.Pause
                    1 -> SessionEvent.Resume
                    2, 3 -> SessionEvent.AcknowledgedActivity(now)
                    4 -> SessionEvent.CookieReissued(now, CookieLifetime(newAge))
                    else -> SessionEvent.Tick
                }
                expired = expired || now >= minOf(absoluteEnd, idleEnd, cookieEnd)
                when (event) {
                    SessionEvent.Pause -> foreground = false
                    SessionEvent.Resume -> foreground = true
                    is SessionEvent.AcknowledgedActivity -> if (!expired && foreground) idleEnd = now + idle
                    is SessionEvent.CookieReissued -> if (!expired) cookieEnd = now + newAge * 1_000
                    else -> Unit
                }
                val left = maxOf(0, minOf(absoluteEnd, idleEnd, cookieEnd) - now)
                expired = expired || left == 0L
                val expected = when {
                    expired -> SessionPhase.EXPIRED
                    left > window.soonMs -> SessionPhase.ACTIVE
                    left > window.criticalMs -> SessionPhase.WARNING_SOON
                    else -> SessionPhase.CRITICAL
                }
                state = state.update(state.session, now, event)
                assertEquals(expected, state.phase)
                assertEquals(left, state.remainingMs)
                assertEquals(foreground && expected != SessionPhase.ACTIVE, state.shouldWarn)
                assertFalse(state.confirmedEnded)
                if (expired || !foreground) assertNull(state.nextChangeInMs)
                else assertTrue(checkNotNull(state.nextChangeInMs) in 1..left)
            }
        }
    }

    @Test
    fun everyScheduledTickIsTheFirstActualPhaseChange() {
        val random = Random(0x25_0908)
        repeat(1_024) {
            val cut = random.nextLong(1L, 20_000L)
            val window = WarningWindow(cut + random.nextLong(1L, 200_000L), cut)
            val limit = random.nextLong(1L, 500_000L)
            var now = 0L
            var state = SessionWatch.start(SessionPortal.DGT, now, SessionLimits(absoluteRemainingMs = limit), window)
            var count = 0
            while (state.nextChangeInMs != null) {
                now += checkNotNull(state.nextChangeInMs)
                assertEquals(state.phase, state.update(state.session, now - 1).phase)
                val next = state.update(state.session, now)
                assertTrue(next.phase != state.phase)
                state = next
                count++
                assertTrue(count <= 3)
            }
            assertEquals(limit, now)
            assertEquals(SessionPhase.EXPIRED, state.phase)
        }
    }

    @Test
    fun delayedForegroundAcknowledgementCannotReviveAResumedSession() {
        val initial = SessionWatch.start(SessionPortal.IMPORTASS, 100, SessionLimits(idleTimeoutMs = 800))
        val paused = initial.update(initial.session, 200, SessionEvent.Pause)
        val resumed = paused.update(initial.session, 500, SessionEvent.Resume)
        val delayed = resumed.update(initial.session, 700, SessionEvent.AcknowledgedActivity(198))
        assertEquals(200L, delayed.remainingMs)
        assertEquals(800L, initial.remainingMs)
        assertEquals(SessionPhase.EXPIRED, delayed.update(initial.session, 900).phase)
    }

    @Test
    fun cookieTiesCannotPostponeAWarningButCanRecordDeletion() {
        val initial = SessionWatch.start(SessionPortal.CLAVE, 100, SessionLimits(cookie = CookieLifetime(60)))
        val later = initial.update(initial.session, 200, SessionEvent.CookieReissued(100, CookieLifetime(90)))
        assertEquals(59_900L, later.remainingMs)
        val earlier = later.update(initial.session, 250, SessionEvent.CookieReissued(100, CookieLifetime(40)))
        assertEquals(39_850L, earlier.remainingMs)
        val deletion = earlier.update(initial.session, 300, SessionEvent.CookieReissued(100, CookieLifetime(0)))
        assertEquals(SessionPhase.EXPIRED, deletion.phase)
        assertEquals(SessionBasis.COOKIE, deletion.basis)
    }

    @Test
    fun aFreshSessionOnlyCookieGivesNoEstimateAndOlderCallbacksCannotRestoreOne() {
        val initial = SessionWatch.start(SessionPortal.CLAVE, 10, SessionLimits(cookie = CookieLifetime(600)))
        val withoutTtl = initial.update(initial.session, 150, SessionEvent.CookieReissued(100, CookieLifetime()))
        assertEquals(SessionBasis.NO_ESTIMATE, withoutTtl.basis)
        val delayed = withoutTtl.update(initial.session, 200, SessionEvent.CookieReissued(99, CookieLifetime(1_000)))
        assertEquals(SessionPhase.UNKNOWN, delayed.phase)
        assertNull(delayed.remainingMs)
    }

    @Test
    fun cumulativeTimerOverflowAndBadWindowConfigurationCannotProducePhantomTime() {
        assertThrows(IllegalArgumentException::class.java) { WarningWindow(1, 1) }
        assertThrows(IllegalArgumentException::class.java) { WarningWindow(10, 0) }
        val start = Long.MAX_VALUE - 10
        val initial = SessionWatch.start(SessionPortal.SOCIAL_SECURITY, start, SessionLimits(idleTimeoutMs = 10))
        val late = initial.update(initial.session, start + 1, SessionEvent.AcknowledgedActivity(start + 1))
        assertEquals(SessionBasis.INVALID_EVIDENCE, late.basis)
        assertNull(late.remainingMs)
        assertEquals(SessionPhase.UNKNOWN, late.update(initial.session, Long.MAX_VALUE).phase)
    }

    @Test
    fun explicitTerminationIsStickyAndTakesPrecedenceOverUnknownClocks() {
        val start = SessionWatch.start(SessionPortal.ADMINISTRACIONES_PUBLICAS, 100)
        val ended = start.update(start.session, -1, SessionEvent.PortalEnded)
        assertTrue(ended.confirmedEnded)
        assertEquals(SessionPhase.EXPIRED, ended.phase)
        val ignored = ended.update(start.session, 120, SessionEvent.CookieReissued(120, CookieLifetime(1_000)))
        assertTrue(ignored.confirmedEnded)
        assertEquals(0L, ignored.remainingMs)
        assertNull(ignored.nextChangeInMs)
    }
}
