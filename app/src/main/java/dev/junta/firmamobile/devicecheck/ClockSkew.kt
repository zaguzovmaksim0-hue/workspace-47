package dev.junta.firmamobile.devicecheck

import java.time.Duration
import java.time.Instant

/**
 * Caller-validated reference. Keep only in memory within this boot. Both ticks must use elapsedRealtime
 * (including sleep), not wall time. The error bound must include sampling delay and drift through the check.
 * If origin, boot continuity or uncertainty cannot be established, pass no reading to DeviceCheck.inspect.
 */
class TrustedTime(val utc: Instant, val elapsedMillis: Long, val uncertainty: Duration)

class ClockReading(val deviceTime: Instant, val elapsedMillis: Long, val reference: TrustedTime)

enum class ClockIssue { NO_REFERENCE, INVALID_SAMPLE, STALE }
enum class SkewBand { NORMAL, WARNING, CRITICAL }

sealed interface ClockReport {
    data class Unavailable(val issue: ClockIssue) : ClockReport

    /** Positive offset means the phone is ahead. A null certainBand means the interval crosses a threshold. */
    @ConsistentCopyVisibility
    data class Measured internal constructor(
        val signedOffset: Duration,
        val uncertainty: Duration,
        val age: Duration,
    ) : ClockReport {
        private val magnitude = signedOffset.abs()
        val least: SkewBand = band { threshold -> magnitude.minus(threshold) > uncertainty }
        val worst: SkewBand = band { threshold -> threshold.minus(magnitude) < uncertainty }
        val certainBand: SkewBand? get() = least.takeIf { it == worst }
    }
}

private const val WARNING_SECONDS = 30L
private const val CRITICAL_SECONDS = 120L
private val warningAfter = Duration.ofSeconds(WARNING_SECONDS)
private val criticalAfter = Duration.ofSeconds(CRITICAL_SECONDS)

// Compare differences instead of adding an arbitrary uncertainty to the offset, which could overflow.
private inline fun band(exceeds: (Duration) -> Boolean): SkewBand = when {
    exceeds(criticalAfter) -> SkewBand.CRITICAL
    exceeds(warningAfter) -> SkewBand.WARNING
    else -> SkewBand.NORMAL
}

internal fun ClockReading.assess(maxAge: Duration): ClockReport {
    val start = reference.elapsedMillis
    if (start < 0 || elapsedMillis < start || reference.uncertainty.isNegative) {
        return ClockReport.Unavailable(ClockIssue.INVALID_SAMPLE)
    }
    val age = Duration.ofMillis(elapsedMillis - start)
    return if (age > maxAge) {
        ClockReport.Unavailable(ClockIssue.STALE)
    } else {
        // Subtract age from the difference rather than shifting an Instant near its range limit.
        val offset = Duration.between(reference.utc, deviceTime).minus(age)
        ClockReport.Measured(offset, reference.uncertainty, age)
    }
}
