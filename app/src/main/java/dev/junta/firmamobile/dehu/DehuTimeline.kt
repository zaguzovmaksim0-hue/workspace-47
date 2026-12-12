package dev.junta.firmamobile.dehu

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate

/**
 * Offline reminder only; neither prediction is evidence of service or a deadline to reply.
 * No access to the portal, no automatic acceptance/rejection, and no identifiers or content.
 *
 * Ley 39/2015 arts. 41–43: https://www.boe.es/buscar/act.php?id=BOE-A-2015-10565#a43
 * RD 203/2021 arts. 42, 44: https://www.boe.es/buscar/act.php?id=BOE-A-2021-5032#a42
 */
internal object DehuTimeline {
    /** [pendingAt] is an official pending timestamp, not a generic unread indicator. */
    fun evaluate(
        notice: DehuNotice,
        asOf: Instant,
        receipts: List<DehuReceipt> = emptyList(),
        pendingAt: Instant? = null,
    ): DehuState {
        val first = receipts.minByOrNull { it.at }
        val start = notice.firstAvailableAt
        return when {
            receipts.any { it.at > asOf } || (pendingAt != null && pendingAt > asOf) ->
                DehuState.Review(DehuIssue.FUTURE_TIMESTAMP)
            start != null && pendingAt != null && pendingAt < start ->
                DehuState.Review(DehuIssue.BEFORE_AVAILABILITY)
            first == null -> checkPending(withoutReceipt(notice, asOf), pendingAt)
            receipts.any { it.at == first.at && it.outcome != first.outcome } ->
                DehuState.Review(DehuIssue.CONFLICTING_RECEIPTS)
            else -> resolveFirst(notice, first, pendingAt)
        }
    }

    // The first formal event across channels controls, even if another copy remains visible.
    private fun resolveFirst(notice: DehuNotice, first: DehuReceipt, pendingAt: Instant?): DehuState {
        val start = notice.firstAvailableAt
        val postal = first.outcome == DehuOutcome.POSTAL_DELIVERY || first.outcome == DehuOutcome.EXPIRED_TEU
        return when {
            notice.route == DehuRoute.COMMUNICATION -> DehuState.Review(DehuIssue.CONFLICTING_ROUTE)
            !postal && start != null && first.at < start -> DehuState.Review(DehuIssue.BEFORE_AVAILABILITY)
            pendingAt != null && pendingAt >= first.at -> DehuState.Review(DehuIssue.CONFLICTING_PENDING)
            first.outcome == DehuOutcome.EXPIRED -> recordedExpiry(notice, first)
            else -> DehuState.Confirmed(first)
        }
    }

    private fun recordedExpiry(notice: DehuNotice, receipt: DehuReceipt): DehuState {
        val prediction = withoutReceipt(notice, receipt.at)
        return when {
            prediction == DehuState.NoAutomaticDeadline -> DehuState.Review(DehuIssue.CONFLICTING_ROUTE)
            prediction is DehuState.Available -> DehuState.Review(DehuIssue.CONFLICTING_DATE)
            prediction is DehuState.Review && prediction.issue in invalidDates -> prediction
            else -> DehuState.Confirmed(receipt)
        }
    }

    private fun checkPending(state: DehuState, pendingAt: Instant?): DehuState {
        return if (state is DehuState.PresumedRejection && pendingAt != null && pendingAt >= state.window.expiresAt) {
            DehuState.Review(DehuIssue.CONFLICTING_PENDING)
        } else {
            state
        }
    }

    private fun withoutReceipt(notice: DehuNotice, asOf: Instant): DehuState = when (notice.route) {
        DehuRoute.COMMUNICATION, DehuRoute.POSTAL_COPY, DehuRoute.NOT_CHOSEN -> DehuState.NoAutomaticDeadline
        DehuRoute.UNKNOWN -> DehuState.Review(DehuIssue.UNKNOWN_ROUTE)
        DehuRoute.MANDATORY, DehuRoute.EXPRESSLY_CHOSEN -> estimate(notice, asOf)
    }

    private fun estimate(notice: DehuNotice, asOf: Instant): DehuState {
        val start = notice.firstAvailableAt
        val clock = notice.issuerClock
        return when {
            start == null -> DehuState.Review(DehuIssue.UNKNOWN_AVAILABILITY)
            start > asOf -> DehuState.Review(DehuIssue.FUTURE_TIMESTAMP)
            clock == null -> DehuState.Review(DehuIssue.UNKNOWN_CLOCK)
            notice.unresolvedIncident -> DehuState.Review(DehuIssue.CHECK_EXTENSION)
            else -> calculateWindow(start, clock, notice.issuerLastDay, asOf)
        }
    }

    // TEAC RG 00/08341/2021, FJ 6–7: first deposit, then ten complete calendar days even
    // across weekends. DEHú Manual de usuario p. 35: expiry at midnight AFTER the last day.
    private fun calculateWindow(
        start: Instant,
        clock: DehuClock,
        issuerLastDay: LocalDate?,
        asOf: Instant,
    ): DehuState = try {
        val tenthDay = start.atZone(clock.zone).toLocalDate().plusDays(NATURAL_DAYS)
        val basis = if (issuerLastDay == null) DehuBasis.TEN_CALENDAR_DAYS else DehuBasis.ISSUER_DATE
        val window = DehuWindow(issuerLastDay ?: tenthDay, clock, basis)
        when {
            window.lastDay < tenthDay -> DehuState.Review(DehuIssue.CONFLICTING_DATE)
            asOf < window.expiresAt -> DehuState.Available(window)
            else -> DehuState.PresumedRejection(window)
        }
    } catch (_: DateTimeException) {
        DehuState.Review(DehuIssue.OUT_OF_RANGE)
    }

    private val invalidDates = setOf(DehuIssue.CONFLICTING_DATE, DehuIssue.OUT_OF_RANGE)
    private const val NATURAL_DAYS = 10L
}
