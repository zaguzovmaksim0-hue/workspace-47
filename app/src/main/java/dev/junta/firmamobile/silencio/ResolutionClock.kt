package dev.junta.firmamobile.silencio

import java.time.LocalDate
import java.time.temporal.ChronoUnit

private const val REPORT_CAP_MONTHS = 3L

internal sealed interface ClockOutcome {
    data class Uncertain(val issue: ReviewIssue) : ClockOutcome
    data class Open(val since: LocalDate) : ClockOutcome
    data class Measured(
        val nominal: LocalDate,
        val lastEvent: LocalDate,
        val correctionMissed: Boolean,
    ) : ClockOutcome
}

/**
 * Month-based LPAC estimates. Count actual elapsed calendar time for the union of confirmed
 * intervals [from, end) before rolling the resulting final day (art. 30.5). This does not
 * re-start the original maximum. Ambiguous changes after the nominal end require review.
 */
internal class ResolutionClock(
    private val start: LocalDate,
    private val months: Int,
    private val asOf: LocalDate,
) {
    fun applyChanges(timeline: VerifiedTimeline): ClockOutcome {
        val problem = checkChanges(timeline)
        return if (problem == null) measure(timeline) else ClockOutcome.Uncertain(problem)
    }

    private fun measure(timeline: VerifiedTimeline): ClockOutcome {
        val extension = timeline.extension
        val nominal = start.plusMonths((extension?.totalMonthsFromStart ?: months).toLong())
        val union = IntervalUnion(nominal, start)
        for (pause in timeline.periods) {
            val stop = union.include(pause, asOf)
            if (stop != null) return stop
        }
        return union.result(extension?.notified ?: start)
    }

    private fun checkChanges(timeline: VerifiedTimeline): ReviewIssue? = when {
        timeline.partyInterruption -> ReviewIssue.PARTY_INTERRUPTION
        timeline.periods.size > VerifiedTimeline.MAX_PERIODS -> ReviewIssue.TOO_MANY_PAUSES
        timeline.extension != null && !validExtension(timeline.extension) -> ReviewIssue.INVALID_EXTENSION
        timeline.periods.any { !validWindow(it) } -> ReviewIssue.PAUSE_CHRONOLOGY
        else -> null
    }

    // Out-of-scope: extensions granted after the nominal date relying on an earlier suspension.
    private fun validExtension(order: Extension): Boolean =
        order.notified in start..minOf(asOf, start.plusMonths(months.toLong())) &&
            order.totalMonthsFromStart in (months + 1)..(months * 2)

    private fun validWindow(pause: Suspension): Boolean {
        val end = pause.end
        return pause.from in start..asOf &&
            (end == null || end in pause.from..asOf) &&
            (pause !is Suspension.Correction || pause.grantedThrough >= pause.from)
    }
}

private class IntervalUnion(private var nominal: LocalDate, private var through: LocalDate) {
    private var missed = false

    fun include(pause: Suspension, asOf: LocalDate): ClockOutcome? {
        val effective = pause.effectiveEnd(asOf)
        return when {
            pause.from > nominal -> ClockOutcome.Uncertain(ReviewIssue.PAUSE_CHRONOLOGY)
            effective == null -> ClockOutcome.Open(pause.from)
            else -> {
                advance(pause, effective)
                null
            }
        }
    }

    private fun advance(pause: Suspension, effective: LocalDate) {
        val firstUncounted = maxOf(through, pause.from)
        if (effective > firstUncounted) nominal = nominal.plusDays(ChronoUnit.DAYS.between(firstUncounted, effective))
        through = maxOf(through, effective)
        if (pause is Suspension.Correction && pause.end != effective) missed = true
    }

    fun result(orderDate: LocalDate) = ClockOutcome.Measured(nominal, maxOf(through, orderDate), missed)

    private fun Suspension.effectiveEnd(asOf: LocalDate): LocalDate? = when (this) {
        is Suspension.Documented -> end
        is Suspension.Correction -> when {
            end != null -> minOf(end, grantedThrough)
            asOf > grantedThrough -> grantedThrough
            else -> null
        }
        is Suspension.Report -> {
            val cap = from.plusMonths(REPORT_CAP_MONTHS)
            val actual = end
            if (actual != null) minOf(actual, cap) else cap.takeIf { it <= asOf }
        }
    }
}
