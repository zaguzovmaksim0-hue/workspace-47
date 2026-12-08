package dev.junta.firmamobile.ui

import dev.junta.firmamobile.certificate.CertificateSummary
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class CertificateForegroundClockTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val now = Instant.parse("2026-10-17T21:59:50Z")
    private val summary = CertificateSummary("Owner", "Issuer", now.minusSeconds(60), now.plusSeconds(600))

    @Test
    fun wakesAtNextMinuteAndLocalMidnight() {
        assertEquals(10_000L, delayAt(now))
    }

    @Test
    fun wakesAtNotBeforeAndJustAfterInclusiveNotAfter() {
        assertEquals(5_000L, delayAt(now, summary.copy(validFrom = now.plusSeconds(5))))
        val expiring = summary.copy(validUntil = now.plusSeconds(5))
        assertEquals(5_001L, delayAt(now, expiring))
        assertEquals(1L, delayAt(expiring.validUntil, expiring))
        assertEquals(4_999L, delayAt(expiring.validUntil.plusMillis(1), expiring))
    }

    @Test
    fun fractionalBoundaryIsRoundedUpWithoutOverflow() {
        assertEquals(1L, delayAt(now, summary.copy(validUntil = now.plusNanos(1))))
        assertEquals(10_000L, delayAt(now, summary.copy(validUntil = Instant.MAX)))
    }

    private fun delayAt(instant: Instant, certificate: CertificateSummary = summary): Long =
        nextCertificateRefreshMillis(CertificateClockSnapshot(instant, madrid), certificate)
}
