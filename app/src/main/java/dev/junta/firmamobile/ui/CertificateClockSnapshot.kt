package dev.junta.firmamobile.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.ProduceStateScope
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal data class CertificateClockSnapshot(val now: Instant, val zone: ZoneId) {
    fun validity(summary: CertificateSummary): CertificateValidityPresentation =
        CertificateValidityPresentation.evaluate(summary.validFrom, summary.validUntil, now, zone)
}

/** The home screen owns one clock; sample the current zone again on each foreground tick. */
@Composable
internal fun rememberCertificateForegroundClock(summary: CertificateSummary?): CertificateClockSnapshot {
    if (summary == null) return sampleCertificateClock()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return key(summary) {
        val initial = remember { sampleCertificateClock() }
        val snapshot by produceState(initial, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                refreshCertificateClock(summary)
            }
        }
        snapshot
    }
}

private suspend fun ProduceStateScope<CertificateClockSnapshot>.refreshCertificateClock(summary: CertificateSummary) {
    // Use the lifecycle child coroutine's context, not the outer ProduceStateScope's job.
    while (kotlin.coroutines.coroutineContext.isActive) {
        val sample = sampleCertificateClock()
        value = sample
        delay(nextCertificateRefreshMillis(sample, summary))
    }
}

private fun sampleCertificateClock() = CertificateClockSnapshot(Instant.now(), ZoneId.systemDefault())

/** Align to the next minute, local midnight or inclusive X.509 boundary, whichever comes first. */
internal fun nextCertificateRefreshMillis(sample: CertificateClockSnapshot, summary: CertificateSummary): Long {
    val now = sample.now
    val local = now.atZone(sample.zone)
    val midnight = local.toLocalDate().plusDays(1).atStartOfDay(sample.zone).toInstant()
    val minute = now.truncatedTo(ChronoUnit.MINUTES).plusSeconds(SECONDS_PER_MINUTE)
    return minOf(
        millisUntil(now, minute),
        millisUntil(now, midnight),
        millisUntil(now, summary.validFrom),
        millisUntil(now, summary.validUntil, inclusive = true),
    )
}

private fun millisUntil(now: Instant, boundary: Instant, inclusive: Boolean = false): Long {
    val remaining = Duration.between(now, boundary)
    return when {
        remaining.isNegative -> REFRESH_MILLIS
        remaining.isZero && !inclusive -> REFRESH_MILLIS
        remaining > Duration.ofMillis(REFRESH_MILLIS) -> REFRESH_MILLIS
        else -> roundedDelay(remaining, inclusive)
    }
}

private fun roundedDelay(remaining: Duration, inclusive: Boolean): Long {
    val millis = remaining.toMillis()
    val needsNextMillisecond = inclusive || remaining > Duration.ofMillis(millis)
    return (millis + if (needsNextMillisecond) 1L else 0L).coerceIn(1L, REFRESH_MILLIS)
}

@StringRes
internal fun CertificateValidityStatus.labelRes(): Int = when (this) {
    CertificateValidityStatus.NOT_YET_VALID -> R.string.certificate_validity_not_yet_valid
    CertificateValidityStatus.EXPIRED -> R.string.certificate_validity_expired
    CertificateValidityStatus.EXPIRING_SOON -> R.string.certificate_validity_expiring_soon
    CertificateValidityStatus.VALID -> R.string.certificate_validity_valid
}

private const val REFRESH_MILLIS = 60_000L
private const val SECONDS_PER_MINUTE = 60L
