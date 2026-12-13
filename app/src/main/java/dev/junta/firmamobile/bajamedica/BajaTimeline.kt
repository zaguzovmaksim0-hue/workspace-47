package dev.junta.firmamobile.bajamedica

import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class Relation { CONFIRMED_SAME_OR_SIMILAR, DIFFERENT, UNKNOWN }

/**
 * Ordinary medical discharge only. Supply cumulative IT days already credited, not elapsed time.
 * A recognized relapse (including any required INSS authorization) is an input, never a diagnosis.
 */
class PriorLeave(val effectiveDischarge: LocalDate, val accumulatedDays: Int, val relation: Relation) {
    init {
        require(accumulatedDays in 1..LAST_IT_DAY)
    }

    internal fun withinWindow(from: LocalDate): Boolean =
        ChronoUnit.DAYS.between(effectiveDischarge, from) in 1L..RELAPSE_DAYS
}

/** LGSS arts. 169.2, 170 and 174.3. Exhausted rights use a separate INSS resolution clock. */
internal fun Baja.historyIssue(): Review? {
    val prior = previous ?: return null
    return when {
        cause == Cause.SECONDARY_MENSTRUATION || prior.relation == Relation.DIFFERENT -> null
        prior.accumulatedDays == LAST_IT_DAY -> Review.PERMANENT_ASSESSMENT
        prior.withinWindow(from) && prior.relation == Relation.UNKNOWN -> Review.RELAPSE
        else -> null
    }
}

internal fun Baja.previousDays(): Int {
    val prior = previous ?: return 0
    val carries = cause != Cause.SECONDARY_MENSTRUATION &&
        prior.relation == Relation.CONFIRMED_SAME_OR_SIMILAR && prior.withinWindow(from)
    return if (carries) prior.accumulatedDays else 0
}

/**
 * Conditional dates assuming uninterrupted continuation. Day 365: INSS controls further discharge;
 * day 545: end of IT, then assessment within 90 days. Day 730 is only the outer limit for delayed
 * assessment including prolonged economic effects, NOT another period of regular IT entitlement.
 * Already-passed dates cannot be reconstructed solely from the count and are left null.
 */
class Milestones internal constructor(start: LocalDate, used: Int) {
    val review365: LocalDate? = if (used >= INSS_REVIEW) null else start.plusDays(INSS_REVIEW - used - 1L)
    val lastIt545: LocalDate = start.plusDays(LAST_IT_DAY - used - 1L)
    val assessmentReview: LocalDate = lastIt545.plusDays(ASSESSMENT_DAYS)
    val outerLimit730: LocalDate = start.plusDays(OUTER_LIMIT - used - 1L)
}

internal const val LAST_SAFE_YEAR = 9996
internal const val INSS_REVIEW = 365
internal const val LAST_IT_DAY = 545
private const val RELAPSE_DAYS = 180L
private const val ASSESSMENT_DAYS = 90L
private const val OUTER_LIMIT = 730
