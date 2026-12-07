package dev.junta.firmamobile.certificate

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateValidityPresentationTest {
    private val utc = ZoneOffset.UTC
    private val madrid = ZoneId.of("Europe/Madrid")
    private val start = Instant.parse("2026-01-01T00:00:00Z")
    private val end = Instant.parse("2026-10-25T12:00:00Z")

    @Test
    fun inclusiveNanosecondBoundaries() {
        val before = evaluate(start.minusNanos(1))
        assertEquals(CertificateValidityStatus.NOT_YET_VALID, before.status)
        assertNull(before.segmentIndex)
        assertNull(before.warning)
        val first = evaluate(start)
        assertEquals(CertificateValidityStatus.VALID, first.status)
        assertEquals(0, first.segmentIndex)
        val last = evaluate(end)
        assertEquals(CertificateValidityStatus.EXPIRING_SOON, last.status)
        assertEquals(0L, last.daysRemaining)
        assertEquals(CertificateExpirationWindow.TODAY, last.warning?.window)
        assertEquals(23, last.segmentIndex)
        val after = evaluate(end.plusNanos(1))
        assertEquals(CertificateValidityStatus.EXPIRED, after.status)
        assertEquals(0L, after.daysRemaining)
        assertEquals(23, after.segmentIndex)
        assertEquals(CertificateExpirationWindow.EXPIRED, after.warning?.window)
    }

    @Test
    fun zeroAndSubMillisecondValidityWindowsRemainInclusive() {
        val point = evaluate(start, validUntil = start)
        assertEquals(CertificateValidityStatus.EXPIRING_SOON, point.status)
        assertEquals(23, point.segmentIndex)
        val short = evaluate(start.plusNanos(1), validUntil = start.plusNanos(2))
        assertEquals(12, short.segmentIndex)
        assertEquals(CertificateValidityStatus.EXPIRING_SOON, short.status)
    }

    @Test
    fun sevenAndThirtyDayWindowsMatchPolicyAtCalendarBoundaries() {
        assertEquals(CertificateValidityStatus.VALID, evaluate(end.minus(31, ChronoUnit.DAYS)).status)
        val thirty = evaluate(end.minus(30, ChronoUnit.DAYS))
        assertEquals(30L, thirty.daysRemaining)
        assertEquals(CertificateExpirationWindow.WITHIN_THIRTY_DAYS, thirty.warning?.window)
        val eight = evaluate(end.minus(8, ChronoUnit.DAYS))
        assertEquals(CertificateExpirationWindow.WITHIN_THIRTY_DAYS, eight.warning?.window)
        val seven = evaluate(end.minus(7, ChronoUnit.DAYS))
        assertEquals(7L, seven.daysRemaining)
        assertEquals(CertificateExpirationWindow.WITHIN_SEVEN_DAYS, seven.warning?.window)
    }

    @Test
    fun localMidnightChangesDaysAndWarningWithoutWaitingTwentyFourHours() {
        val madridMidnight = Instant.parse("2026-10-17T22:00:00Z")
        val before = evaluate(madridMidnight.minusNanos(1), madrid)
        val after = evaluate(madridMidnight, madrid)
        assertEquals(8L, before.daysRemaining)
        assertEquals(CertificateExpirationWindow.WITHIN_THIRTY_DAYS, before.warning?.window)
        assertEquals(7L, after.daysRemaining)
        assertEquals(CertificateExpirationWindow.WITHIN_SEVEN_DAYS, after.warning?.window)
        assertEquals(8L, evaluate(madridMidnight, utc).daysRemaining)
        assertEquals(7L, evaluate(Instant.parse("2026-10-18T00:00:00Z"), utc).daysRemaining)
    }

    @Test
    fun sameDayExpiryAndClockRollbackUseFullInstant() {
        val expiry = Instant.parse("2026-10-18T23:59:59Z")
        val before = evaluate(expiry.minusSeconds(1), validUntil = expiry)
        val after = evaluate(expiry.plusNanos(1), validUntil = expiry)
        assertEquals(CertificateValidityStatus.EXPIRING_SOON, before.status)
        assertEquals(0L, before.daysRemaining)
        assertEquals(CertificateValidityStatus.EXPIRED, after.status)
        assertEquals(before, evaluate(expiry.minusSeconds(1), validUntil = expiry))
        assertEquals(CertificateValidityStatus.NOT_YET_VALID, evaluate(start.minusNanos(1)).status)
    }

    @Test
    fun dstSpringAndAutumnUseCalendarDatesAndInclusiveInstants() {
        val spring = Instant.parse("2026-03-29T10:00:00Z")
        val springBefore = Instant.parse("2026-03-28T11:00:00Z")
        assertEquals(1L, evaluate(springBefore, madrid, validUntil = spring).daysRemaining)
        assertEquals(1L, evaluate(springBefore, utc, validUntil = spring).daysRemaining)
        val autumn = Instant.parse("2026-10-25T22:59:00Z")
        val autumnMidnight = Instant.parse("2026-10-24T22:00:00Z")
        assertEquals(0L, evaluate(autumnMidnight, madrid, validUntil = autumn).daysRemaining)
        assertEquals(1L, evaluate(autumnMidnight, utc, validUntil = autumn).daysRemaining)
        val repeatedHourExpiry = Instant.parse("2026-10-25T00:30:00Z")
        val after = Instant.parse("2026-10-25T01:00:00Z")
        assertEquals(
            CertificateValidityStatus.EXPIRED,
            evaluate(after, madrid, validUntil = repeatedHourExpiry).status,
        )
    }

    @Test
    fun hugeIntervalsDoNotOverflowDurationsOrCalendarDays() {
        for (zone in listOf(utc, madrid)) {
            val first = evaluate(Instant.MIN, zone, Instant.MIN, Instant.MAX)
            val middle = evaluate(Instant.EPOCH, zone, Instant.MIN, Instant.MAX)
            val last = evaluate(Instant.MAX, zone, Instant.MIN, Instant.MAX)
            assertTrue(first.daysRemaining > Int.MAX_VALUE)
            assertTrue(first.daysRemaining >= middle.daysRemaining)
            assertEquals(0L, last.daysRemaining)
            assertEquals(0, first.segmentIndex)
            assertTrue(checkNotNull(middle.segmentIndex) in 0..23)
            assertEquals(23, last.segmentIndex)
        }
    }

    @Test
    fun seededOneThousandCasesAgreeWithX509AndRemainMonotone() {
        val random = Random(20261207)
        repeat(1_000) {
            val zone = if (random.nextBoolean()) madrid else utc
            val wide = random.nextInt(10) == 0
            val begin = if (wide) {
                start.plusSeconds(random.nextLong(-20_000_000_000_000_000L, -10_000_000_000_000_000L))
            } else {
                start.plusSeconds(random.nextLong(-100_000_000L, 100_000_000L))
            }
            val finish = if (wide) {
                start.plusSeconds(random.nextLong(10_000_000_000_000_000L, 20_000_000_000_000_000L))
            } else {
                begin.plusSeconds(random.nextLong(1L, 100_000_000L))
            }
            val span = ChronoUnit.SECONDS.between(begin, finish)
            val segments = random.nextInt(1, 100)
            val points = listOf(
                begin.minusNanos(1),
                begin,
                begin.plusSeconds(random.nextLong(0L, span)),
                finish,
                finish.plusNanos(1),
                begin.plusSeconds(random.nextLong(0L, span)),
            ).sorted()
            var previousDays = Long.MAX_VALUE
            var previousIndex = -1
            points.forEach { now ->
                val result = CertificateValidityPresentation.evaluate(begin, finish, now, zone, segments)
                val inWindow = !now.isBefore(begin) && !now.isAfter(finish)
                val presentedAsCurrent = result.status in setOf(
                    CertificateValidityStatus.VALID,
                    CertificateValidityStatus.EXPIRING_SOON,
                )
                assertEquals(inWindow, presentedAsCurrent)
                val expectedDays = ChronoUnit.DAYS.between(
                    now.atZone(zone).toLocalDate(),
                    finish.atZone(zone).toLocalDate(),
                ).coerceAtLeast(0L)
                assertEquals(expectedDays, result.daysRemaining)
                assertTrue(result.daysRemaining in 0..previousDays)
                if (now.isBefore(begin)) {
                    assertNull(result.segmentIndex)
                    assertNull(result.warning)
                } else {
                    assertNotNull(result.segmentIndex)
                    assertTrue(checkNotNull(result.segmentIndex) in 0 until segments)
                    assertEquals(CertificateExpirationPolicy.warning(finish, now, zone), result.warning)
                }
                val index = result.segmentIndex ?: -1
                assertTrue(index >= previousIndex)
                previousDays = result.daysRemaining
                previousIndex = index
            }
        }
    }

    private fun evaluate(
        now: Instant,
        zone: ZoneId = utc,
        validFrom: Instant = start,
        validUntil: Instant = end,
    ) = CertificateValidityPresentation.evaluate(validFrom, validUntil, now, zone)
}
