package dev.junta.firmamobile.devicecheck

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClockSkewTest {
    private val sample = Instant.parse("2026-10-25T00:59:59Z")
    private val policy = DevicePolicy(maxClockAge = Duration.ofMinutes(10))

    @Test
    fun thresholdsAreStrictInBothDirectionsEvenAtOneNanosecond() {
        val warning = Duration.ofSeconds(30)
        val critical = Duration.ofSeconds(120)
        for (sign in listOf(-1L, 1L)) {
            assertEquals(SkewBand.NORMAL, measured(warning.multipliedBy(sign)).certainBand)
            assertEquals(SkewBand.WARNING, measured(warning.plusNanos(1).multipliedBy(sign)).certainBand)
            assertEquals(SkewBand.WARNING, measured(critical.multipliedBy(sign)).certainBand)
            assertEquals(SkewBand.CRITICAL, measured(critical.plusNanos(1).multipliedBy(sign)).certainBand)
        }
    }

    @Test
    fun elapsedAgeIncludesSleepAndDoesNotBecomeSkewAcrossDaylightSaving() {
        val result = measured(Duration.ofSeconds(-11), ageMillis = 600_000)
        assertEquals(Duration.ofMinutes(10), result.age)
        assertEquals(Duration.ofSeconds(-11), result.signedOffset)
        assertEquals(SkewBand.NORMAL, result.certainBand)
    }

    @Test
    fun missingStaleAndInvalidReferencesCannotProducePassOrCritical() {
        assertEquals(ClockReport.Unavailable(ClockIssue.NO_REFERENCE), DeviceCheck.clock(null, policy))
        assertIssue(ClockIssue.STALE, reading(ageMillis = 600_001))
        assertIssue(ClockIssue.INVALID_SAMPLE, reading(ageMillis = -1))
        assertIssue(ClockIssue.INVALID_SAMPLE, reading(uncertainty = Duration.ofNanos(-1)))
        assertIssue(ClockIssue.INVALID_SAMPLE, ClockReading(sample, 1L, TrustedTime(sample, -1L, Duration.ZERO)))
        assertIssue(ClockIssue.INVALID_SAMPLE, ClockReading(sample, Long.MIN_VALUE, anchor()))
    }

    @Test
    fun uncertaintySpanningThresholdDoesNotInventACertainBand() {
        val result = measured(Duration.ofSeconds(-121), Duration.ofSeconds(1))
        assertEquals(SkewBand.WARNING, result.least)
        assertEquals(SkewBand.CRITICAL, result.worst)
        assertNull(result.certainBand)
        assertEquals(SkewBand.NORMAL, measured(Duration.ofSeconds(29), Duration.ofSeconds(1)).certainBand)
        assertNull(measured(Duration.ZERO, Duration.ofSeconds(Long.MAX_VALUE)).certainBand)
    }

    @Test
    fun extremeInputsDoNotOverflowOrWrapTheOffset() {
        val maxAge = DevicePolicy(maxClockAge = Duration.ofSeconds(Long.MAX_VALUE))
        val origin = TrustedTime(Instant.MAX, 0L, Duration.ZERO)
        val extreme = ClockReading(Instant.MIN, Long.MAX_VALUE, origin)
        val result = DeviceCheck.clock(extreme, maxAge) as ClockReport.Measured
        assertEquals(SkewBand.CRITICAL, result.certainBand)
        assertEquals(Duration.between(Instant.MAX, Instant.MIN).minusMillis(Long.MAX_VALUE), result.signedOffset)
    }

    @Test
    fun seededIntervalsAgreeWithIndependentIntegerBounds() {
        val random = Random(480013)
        repeat(2_000) {
            val skew = random.nextLong(-300_000L, 300_001L)
            val width = random.nextLong(0L, 180_001L)
            val age = random.nextLong(0L, 600_001L)
            val actual = measured(Duration.ofMillis(skew), Duration.ofMillis(width), age)
            assertEquals(msBand((abs(skew) - width).coerceAtLeast(0)), actual.least)
            assertEquals(msBand(abs(skew) + width), actual.worst)
            assertEquals(Duration.ofMillis(skew), actual.signedOffset)
        }
    }

    private fun msBand(ms: Long) = when {
        ms <= 30_000 -> SkewBand.NORMAL
        ms <= 120_000 -> SkewBand.WARNING
        else -> SkewBand.CRITICAL
    }

    private fun assertIssue(issue: ClockIssue, reading: ClockReading) {
        assertEquals(ClockReport.Unavailable(issue), DeviceCheck.clock(reading, policy))
    }

    private fun measured(
        offset: Duration,
        uncertainty: Duration = Duration.ZERO,
        ageMillis: Long = 0L,
    ) = DeviceCheck.clock(reading(offset, uncertainty, ageMillis), policy) as ClockReport.Measured

    private fun anchor(uncertainty: Duration = Duration.ZERO) = TrustedTime(sample, 1000L, uncertainty)

    private fun reading(
        offset: Duration = Duration.ZERO,
        uncertainty: Duration = Duration.ZERO,
        ageMillis: Long = 0L,
    ) = ClockReading(sample.plusMillis(ageMillis).plus(offset), 1000L + ageMillis, anchor(uncertainty))
}
