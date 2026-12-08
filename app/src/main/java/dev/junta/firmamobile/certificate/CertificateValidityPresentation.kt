package dev.junta.firmamobile.certificate

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor

internal enum class CertificateValidityStatus {
    NOT_YET_VALID,
    EXPIRED,
    EXPIRING_SOON,
    VALID,
}

/** Temporal presentation only: not a signing eligibility or unlock decision. */
internal data class CertificateValidityPresentation(
    val status: CertificateValidityStatus,
    val daysRemaining: Long,
    val segmentIndex: Int?,
    val warning: CertificateExpirationWarning?,
) {
    companion object {
        const val SEGMENT_COUNT = 24

        fun evaluate(
            validFrom: Instant,
            validUntil: Instant,
            now: Instant,
            zone: ZoneId,
            segmentCount: Int = SEGMENT_COUNT,
        ): CertificateValidityPresentation {
            require(segmentCount > 0)
            val warning = CertificateExpirationPolicy.warning(validUntil, now, zone)
            val status = when {
                now.isBefore(validFrom) -> CertificateValidityStatus.NOT_YET_VALID
                now.isAfter(validUntil) -> CertificateValidityStatus.EXPIRED
                warning != null -> CertificateValidityStatus.EXPIRING_SOON
                else -> CertificateValidityStatus.VALID
            }
            return CertificateValidityPresentation(
                status = status,
                daysRemaining = warning?.daysRemaining
                    ?: CertificateExpirationPolicy.calendarDaysRemaining(validUntil, now, zone),
                segmentIndex = segmentIndex(validFrom, validUntil, now, segmentCount),
                warning = warning.takeUnless { status == CertificateValidityStatus.NOT_YET_VALID },
            )
        }

        private fun segmentIndex(start: Instant, end: Instant, now: Instant, count: Int): Int? =
            when {
                now.isBefore(start) -> null
                !now.isBefore(end) -> count - 1
                else -> {
                    val elapsed = Duration.between(start, now).fractionalSeconds()
                    val total = Duration.between(start, end).fractionalSeconds()
                    floor(elapsed / total * count).toInt().coerceIn(0, count - 1)
                }
            }

        // Avoid Duration.toMillis()/toNanos() overflow, even for the full Instant range.
        private fun Duration.fractionalSeconds(): Double = seconds.toDouble() + nano / NANOS_PER_SECOND
    }
}

private const val NANOS_PER_SECOND = 1_000_000_000.0
