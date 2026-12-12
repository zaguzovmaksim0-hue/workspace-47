package dev.junta.firmamobile.sessionwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionWatchTest {
    @Test
    fun exactOriginsNotAgencyFamiliesAndNoPageDataIsKept() {
        val pages = mapOf(
            "sede.agenciatributaria.gob.es" to SessionPortal.AEAT,
            "www1.agenciatributaria.gob.es" to SessionPortal.AEAT_ACCESS,
            "sede.seg-social.gob.es" to SessionPortal.SOCIAL_SECURITY,
            "portal.seg-social.gob.es" to SessionPortal.IMPORTASS,
            "clave.gob.es" to SessionPortal.CLAVE,
            "pasarela.clave.gob.es" to SessionPortal.CLAVE_GATEWAY,
            "pasarela-ident.clave.gob.es" to SessionPortal.CLAVE_IDENTITY,
            "sede.dgt.gob.es" to SessionPortal.DGT,
            "sede.administracionespublicas.gob.es" to SessionPortal.ADMINISTRACIONES_PUBLICAS,
        )
        pages.forEach { (host, expected) ->
            val actual = SessionPortal.fromPage("https://${host.uppercase()}:443/path?example=omitted#fragment")
            assertEquals(expected, actual)
            assertEquals(expected.name, actual.toString())
            assertNull(SessionPortal.fromPage("http://$host/"))
            assertNull(SessionPortal.fromPage("https://$host:444/"))
            assertNull(SessionPortal.fromPage("https://$host.example.org/"))
        }
        assertNull(SessionPortal.fromPage("https://example.org/"))
        assertNull(SessionPortal.fromPage("https://user@clave.gob.es/"))
        assertNull(SessionPortal.fromPage(""))
    }

    @Test
    fun thresholdsAreInclusiveAndOnlyTheNextVisibleTransitionNeedsATick() {
        val initial = watch(idle = 600_000)
        val samples = listOf(
            Triple(0L, SessionPhase.ACTIVE, 480_000L),
            Triple(479_999L, SessionPhase.ACTIVE, 1L),
            Triple(480_000L, SessionPhase.WARNING_SOON, 90_000L),
            Triple(569_999L, SessionPhase.WARNING_SOON, 1L),
            Triple(570_000L, SessionPhase.CRITICAL, 30_000L),
            Triple(599_999L, SessionPhase.CRITICAL, 1L),
            Triple(600_000L, SessionPhase.EXPIRED, null),
            Triple(Long.MAX_VALUE, SessionPhase.EXPIRED, null),
        )
        samples.forEach { (at, phase, next) ->
            val result = initial.tick(at)
            assertEquals(phase, result.phase)
            assertEquals(next, result.nextChangeInMs)
            assertEquals(phase != SessionPhase.ACTIVE, result.shouldWarn)
            assertEquals(SessionBasis.IDLE, result.basis)
            assertEquals((600_000L - at).coerceAtLeast(0), result.remainingMs)
            assertFalse(result.confirmedEnded)
        }
    }

    @Test
    fun cookieMaximumAgeWinsOverCivilExpiryAndIsNeverAnOnlineVerdict() {
        val limits = SessionLimits(
            idleTimeoutMs = 120_000,
            absoluteRemainingMs = 300_000,
            cookie = CookieLifetime(maxAgeSeconds = 60, expiresAtEpochMs = 901_000, receivedEpochMs = 900_000),
        )
        val start = SessionWatch.start(SessionPortal.AEAT, 500, limits)
        assertEquals(SessionBasis.COOKIE, start.basis)
        assertEquals(60_000L, start.remainingMs)
        val expired = start.tick(60_500)
        assertEquals(SessionPhase.EXPIRED, expired.phase)
        assertFalse(expired.confirmedEnded)
        val closed = expired.tick(60_800, SessionEvent.PortalEnded)
        assertEquals(SessionBasis.PORTAL_ENDED, closed.basis)
        assertTrue(closed.confirmedEnded)
        assertEquals(SessionPhase.EXPIRED, closed.phase)
        assertNull(closed.nextChangeInMs)
    }

    @Test
    fun expiredOrDeletedCookieDoesNotExtendADeadline() {
        listOf(
            CookieLifetime(maxAgeSeconds = 0, expiresAtEpochMs = 2_000, receivedEpochMs = 1_000),
            CookieLifetime(maxAgeSeconds = -1),
            CookieLifetime(maxAgeSeconds = Long.MIN_VALUE),
            CookieLifetime(expiresAtEpochMs = 999, receivedEpochMs = 1_000),
            CookieLifetime(expiresAtEpochMs = 1_000, receivedEpochMs = 1_000),
        ).forEach { cookie ->
            val start = watch(idle = 5_000, cookie = cookie)
            assertEquals(SessionPhase.EXPIRED, start.phase)
            assertEquals(0L, start.remainingMs)
            assertEquals(SessionBasis.COOKIE, start.basis)
            assertFalse(start.confirmedEnded)
        }
    }

    @Test
    fun absoluteCookieDateIsConvertedOnceAndResumingDoesNotResetInactivity() {
        val cookie = CookieLifetime(expiresAtEpochMs = 1_900_000, receivedEpochMs = 900_000)
        val paused = watch(idle = 400_000, cookie = cookie).tick(90_000, SessionEvent.Pause)
        val inBackground = paused.tick(385_000, SessionEvent.AcknowledgedActivity(385_000))
        assertEquals(SessionPhase.CRITICAL, inBackground.phase)
        assertFalse(inBackground.shouldWarn)
        assertNull(inBackground.nextChangeInMs)
        val resumed = inBackground.tick(390_000, SessionEvent.Resume)
        assertTrue(resumed.shouldWarn)
        assertEquals(10_000L, resumed.remainingMs)
        assertEquals(10_000L, resumed.nextChangeInMs)
        assertEquals(SessionPhase.EXPIRED, paused.tick(425_000, SessionEvent.Resume).phase)
        assertEquals(1_000_000L, watch(cookie = cookie).remainingMs)
    }

    @Test
    fun freshAcknowledgementResetsOnlyIdleAndUsesEventTimeNotCallbackTime() {
        val start = watch(idle = 180_000, absolute = 400_000, cookie = CookieLifetime(maxAgeSeconds = 500))
        val ack = start.tick(140_000, SessionEvent.AcknowledgedActivity(130_000))
        assertEquals(170_000L, ack.remainingMs)
        assertEquals(SessionBasis.IDLE, ack.basis)
        val stale = ack.tick(145_000, SessionEvent.AcknowledgedActivity(120_000))
        assertEquals(165_000L, stale.remainingMs)
        val capped = stale.tick(300_000, SessionEvent.AcknowledgedActivity(300_000))
        assertEquals(SessionBasis.ABSOLUTE, capped.basis)
        assertEquals(100_000L, capped.remainingMs)
        assertEquals(SessionPhase.EXPIRED, capped.tick(400_000, SessionEvent.AcknowledgedActivity(400_000)).phase)
    }

    @Test
    fun cookieRenewalDoesNotRenewIdleOrAcceptOlderInformation() {
        val start = watch(idle = 200_000, cookie = CookieLifetime(maxAgeSeconds = 100))
        val updated = start.tick(50_000, SessionEvent.CookieReissued(40_000, CookieLifetime(maxAgeSeconds = 80)))
        assertEquals(70_000L, updated.remainingMs)
        val old = updated.tick(60_000, SessionEvent.CookieReissued(20_000, CookieLifetime(maxAgeSeconds = 600)))
        assertEquals(60_000L, old.remainingMs)
        val later = old.tick(70_000, SessionEvent.CookieReissued(65_000, CookieLifetime(maxAgeSeconds = 600)))
        assertEquals(SessionBasis.IDLE, later.basis)
        assertEquals(130_000L, later.remainingMs)
        val expired = updated.tick(120_000, SessionEvent.CookieReissued(120_000, CookieLifetime(maxAgeSeconds = 600)))
        assertEquals(SessionPhase.EXPIRED, expired.phase)
        assertEquals(SessionPhase.EXPIRED, expired.tick(121_000, SessionEvent.AcknowledgedActivity(121_000)).phase)
    }

    @Test
    fun unknownTtlIsNotInfiniteAndCannotBeInferredFromPortalOrActivity() {
        SessionPortal.entries.forEach { portal ->
            val start = SessionWatch.start(portal, 1_000)
            val stillUnknown = start.tick(2_000, SessionEvent.AcknowledgedActivity(2_000))
            assertEquals(SessionPhase.UNKNOWN, stillUnknown.phase)
            assertEquals(SessionBasis.NO_ESTIMATE, stillUnknown.basis)
            assertNull(stillUnknown.remainingMs)
            assertNull(stillUnknown.nextChangeInMs)
            assertFalse(stillUnknown.shouldWarn)
            val newCookie = stillUnknown.tick(2_001, SessionEvent.CookieReissued(2_000, CookieLifetime(61)))
            assertEquals(60_999L, newCookie.remainingMs)
            assertEquals(SessionBasis.COOKIE, newCookie.basis)
        }
    }

    @Test
    fun generationAndPortalAreBoundToOneBrowserSessionAndOldEventsCannotEndANewLogin() {
        val old = watch(idle = 10)
        val other = SessionWatch.start(SessionPortal.CLAVE_GATEWAY, 0, SessionLimits(idleTimeoutMs = 15))
        val renewed = SessionWatch.start(SessionPortal.AEAT, 10, SessionLimits(idleTimeoutMs = 900_000))
        val parallel = SessionWatch.start(SessionPortal.AEAT, 10, SessionLimits(idleTimeoutMs = 3))
        listOf(old, other, parallel).forEach { watch ->
            assertSame(renewed, renewed.update(watch.session, Long.MAX_VALUE, SessionEvent.PortalEnded))
            assertSame(renewed, renewed.update(watch.session, -1, SessionEvent.Pause))
            assertSame(renewed, renewed.update(watch.session, 14, SessionEvent.AcknowledgedActivity(14)))
        }
        assertEquals(SessionPhase.EXPIRED, old.tick(10).phase)
        assertEquals(SessionPhase.EXPIRED, parallel.tick(13).phase)
        assertEquals(SessionPhase.ACTIVE, renewed.tick(13).phase)
        assertEquals(900_000L, renewed.remainingMs)
    }

    @Test
    fun rollbackOrBogusTimeStopsTheEstimateUntilFreshAuthentication() {
        val start = watch(idle = 20_000)
        val rollback = start.tick(1_000).tick(999, SessionEvent.AcknowledgedActivity(999))
        assertEquals(SessionPhase.UNKNOWN, rollback.phase)
        assertEquals(SessionBasis.CLOCK_DISCONTINUITY, rollback.basis)
        assertNull(rollback.tick(1_001).remainingMs)
        assertEquals(SessionPhase.UNKNOWN, SessionWatch.start(SessionPortal.DGT, -1).phase)
        val future = start.tick(100, SessionEvent.AcknowledgedActivity(101))
        assertEquals(SessionBasis.INVALID_EVIDENCE, future.basis)
        assertEquals(SessionPhase.UNKNOWN, future.phase)
        val futureCookie = start.tick(120, SessionEvent.CookieReissued(121, CookieLifetime(maxAgeSeconds = 90)))
        assertEquals(SessionBasis.INVALID_EVIDENCE, futureCookie.basis)
        val expired = start.tick(20_000)
        assertEquals(SessionPhase.EXPIRED, expired.tick(10).phase)
    }

    @Test
    fun malformedOrOutOfRangeEvidenceNeverBecomesAnActiveTimer() {
        val invalid = listOf(
            SessionLimits(idleTimeoutMs = -1),
            SessionLimits(idleTimeoutMs = 0),
            SessionLimits(absoluteRemainingMs = -1),
            SessionLimits(absoluteRemainingMs = Long.MAX_VALUE),
            SessionLimits(cookie = CookieLifetime(maxAgeSeconds = Long.MAX_VALUE)),
            SessionLimits(cookie = CookieLifetime(expiresAtEpochMs = 5)),
            SessionLimits(cookie = CookieLifetime(expiresAtEpochMs = 8, receivedEpochMs = -1)),
        )
        invalid.forEach { limits ->
            val bad = SessionWatch.start(SessionPortal.DGT, 1, limits)
            assertEquals(SessionPhase.UNKNOWN, bad.phase)
            assertEquals(SessionBasis.INVALID_EVIDENCE, bad.basis)
            assertNull(bad.remainingMs)
        }
        assertEquals(SessionPhase.EXPIRED, watch(absolute = 0).phase)
        assertEquals(SessionPhase.UNKNOWN, watch(cookie = CookieLifetime()).phase)
        val max = SessionWatch.start(SessionPortal.DGT, Long.MAX_VALUE - 1, SessionLimits(idleTimeoutMs = 1))
        assertEquals(SessionPhase.EXPIRED, max.tick(Long.MAX_VALUE).phase)
    }

    private fun watch(idle: Long? = null, absolute: Long? = null, cookie: CookieLifetime? = null): SessionWatch =
        SessionWatch.start(SessionPortal.AEAT, 0, SessionLimits(idle, absolute, cookie))

    private fun SessionWatch.tick(atMs: Long, event: SessionEvent = SessionEvent.Tick): SessionWatch =
        update(session, atMs, event)
}
