package dev.junta.firmamobile.apoderamiento

import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal enum class Projection { LISTED, NOT_COVERED, UNKNOWN }

/** Results concern a selected record only. Even LISTED never authorizes signing, filing or reading. */
internal enum class Finding(val projection: Projection) {
    LISTED_IN_SNAPSHOT(Projection.LISTED),
    REVOKED(Projection.NOT_COVERED),
    RENOUNCED(Projection.NOT_COVERED),
    PENDING_REGISTRATION(Projection.NOT_COVERED),
    PENDING_ACCEPTANCE(Projection.NOT_COVERED),
    OTHER_PARTIES(Projection.NOT_COVERED),
    OTHER_AUTHORITY(Projection.NOT_COVERED),
    PROCEDURE_NOT_LISTED(Projection.NOT_COVERED),
    NOT_STARTED(Projection.NOT_COVERED),
    EXPIRED(Projection.NOT_COVERED),
    NO_RECORD(Projection.UNKNOWN),
    INVALID_REQUEST(Projection.UNKNOWN),
    INCOMPLETE_RECORD(Projection.UNKNOWN),
    UNVERIFIED(Projection.UNKNOWN),
    CONFLICT(Projection.UNKNOWN),
    CHECK_WITH_REGISTER(Projection.UNKNOWN),
    STALE(Projection.UNKNOWN),
}

internal data class PowerReview(val finding: Finding, val expiry: PowerExpiry? = null)

internal enum class ExpiryWarning { TODAY, TOMORROW, WITHIN_SEVEN_DAYS, WITHIN_THIRTY_DAYS, NONE }

/** Calendar only: a stale observation may still remind the user to renew or recheck it. */
internal data class PowerExpiry(val checkedOn: LocalDate, val validThrough: LocalDate, val referenceDate: LocalDate) {
    val daysLeft: Long = ChronoUnit.DAYS.between(referenceDate, validThrough)
    val warning = when (daysLeft) {
        0L -> ExpiryWarning.TODAY
        1L -> ExpiryWarning.TOMORROW
        in 2L..ONE_WEEK -> ExpiryWarning.WITHIN_SEVEN_DAYS
        in (ONE_WEEK + 1)..THIRTY_DAYS -> ExpiryWarning.WITHIN_THIRTY_DAYS
        else -> ExpiryWarning.NONE
    }

    private companion object {
        const val ONE_WEEK = 7L
        const val THIRTY_DAYS = 30L
    }
}
