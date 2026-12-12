package dev.junta.firmamobile.dehu

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The issuing authority's stated clock, never inferred from the phone or recipient's location. */
internal enum class DehuClock(val zone: ZoneId) {
    MADRID(ZoneId.of("Europe/Madrid")),
    CANARY(ZoneId.of("Atlantic/Canary")),
}

internal enum class DehuRoute {
    MANDATORY,
    EXPRESSLY_CHOSEN,
    NOT_CHOSEN,
    POSTAL_COPY,
    COMMUNICATION,
    UNKNOWN,
}

/**
 * A single act in the ordinary Ley 39/2015 regime. Only supply official puesta a disposición
 * timestamps, not an email, the time a list was refreshed, or a later visit to Carpeta Ciudadana.
 * [issuerLastDay] is the verified inclusive date for the FIRST delivery, including any confirmed
 * extension, not the end of a second mirror's window. An unresolved incident needs issuer review.
 */
internal data class DehuNotice(
    val route: DehuRoute,
    val dehuAvailableAt: Instant?,
    val issuerClock: DehuClock?,
    val sedeAvailableAt: Instant? = null,
    val issuerLastDay: LocalDate? = null,
    val unresolvedIncident: Boolean = false,
) {
    val firstAvailableAt: Instant? = listOfNotNull(dehuAvailableAt, sedeAvailableAt).minOrNull()
}

internal enum class DehuBasis { TEN_CALENDAR_DAYS, ISSUER_DATE }

internal data class DehuWindow(
    val lastDay: LocalDate,
    val clock: DehuClock,
    val basis: DehuBasis,
) {
    /** Exclusive boundary. Convert this same instant for display elsewhere, never recalculate it. */
    val expiresAt: Instant = lastDay.plusDays(1).atStartOfDay(clock.zone).toInstant()
}

/**
 * Only formal dated service evidence for the same act. ACCESSED means access by the addressee
 * or representative, not viewing a summary, downloading an archived act or an unread badge.
 * EXPIRED_TEU denotes a failed postal notice, not refusal by electronic non-access.
 */
internal enum class DehuOutcome { ACCESSED, EXPRESS_REJECTION, EXPIRED, POSTAL_DELIVERY, EXPIRED_TEU }

internal data class DehuReceipt(val outcome: DehuOutcome, val at: Instant)

internal enum class DehuIssue {
    UNKNOWN_ROUTE,
    UNKNOWN_AVAILABILITY,
    UNKNOWN_CLOCK,
    FUTURE_TIMESTAMP,
    OUT_OF_RANGE,
    CHECK_EXTENSION,
    CONFLICTING_DATE,
    CONFLICTING_RECEIPTS,
    CONFLICTING_ROUTE,
    BEFORE_AVAILABILITY,
    CONFLICTING_PENDING,
}

internal sealed interface DehuState {
    data class Available(val window: DehuWindow) : DehuState

    data class PresumedRejection(val window: DehuWindow) : DehuState

    /** Only this state carries an official event timestamp; no clock tick can manufacture one. */
    data class Confirmed(val receipt: DehuReceipt) : DehuState

    data object NoAutomaticDeadline : DehuState

    data class Review(val issue: DehuIssue) : DehuState
}
