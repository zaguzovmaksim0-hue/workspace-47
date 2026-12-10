package dev.junta.firmamobile.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

internal data class CertificateClockSnapshot(val now: Instant, val zone: ZoneId) {
    fun validity(summary: CertificateSummary): CertificateValidityPresentation =
        CertificateValidityPresentation.evaluate(summary.validFrom, summary.validUntil, now, zone)
}

/** A subscription returns its cleanup; events carry no wall-clock value. */
internal fun interface CertificateClockEvents {
    fun subscribe(onChange: () -> Unit): () -> Unit
}

/** The home screen owns one clock; sample the current zone again on each foreground tick. */
@Composable
internal fun rememberCertificateForegroundClock(
    summary: CertificateSummary?,
    sample: () -> CertificateClockSnapshot = ::sampleCertificateClock,
    events: CertificateClockEvents? = null,
): CertificateClockSnapshot {
    if (summary == null) return sample()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current.applicationContext
    val source = remember(context, events) { events ?: androidCertificateClockEvents(context) }
    return key(summary, lifecycle, sample, source) {
        val initial = remember { sample() }
        val snapshot by produceState(initial) {
            observeCertificateClock(lifecycle, summary, sample, source) { value = it }
        }
        snapshot
    }
}

internal suspend fun observeCertificateClock(
    lifecycle: Lifecycle,
    summary: CertificateSummary,
    sample: () -> CertificateClockSnapshot,
    events: CertificateClockEvents,
    publish: (CertificateClockSnapshot) -> Unit,
) = lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
    val changes = Channel<Unit>(Channel.CONFLATED)
    val unsubscribe = events.subscribe { changes.trySend(Unit) }
    try {
        // Every event interrupts the old deadline; sample only after the receiver is registered.
        while (currentCoroutineContext().isActive) {
            val snapshot = sample()
            publish(snapshot)
            withTimeoutOrNull(nextCertificateRefreshMillis(snapshot, summary)) { changes.receive() }
        }
    } finally {
        changes.close()
        unsubscribe()
    }
}

private fun androidCertificateClockEvents(context: Context) = CertificateClockEvents { onChange ->
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onChange()
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_DATE_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
    }
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    val unsubscribe: () -> Unit = { context.unregisterReceiver(receiver) }
    unsubscribe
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
