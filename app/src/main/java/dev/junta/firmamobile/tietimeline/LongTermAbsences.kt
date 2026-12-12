package dev.junta.firmamobile.tietimeline

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Verified days outside Spain, [start, endExclusive). Do not guess border days from partial travel dates. */
internal data class Absence(val start: LocalDate, val endExclusive: LocalDate) {
    val days: Long get() = ChronoUnit.DAYS.between(start, endExclusive)
}

/** Coverage is inclusive. No records over a confirmed interval is different from a missing travel history. */
internal data class TravelHistory(val coverage: ClosedRange<LocalDate>, val absences: List<Absence>)

internal enum class AbsenceBasis { ORDINARY, ALL_DOCUMENTED_WORK, MIXED_SPECIAL_OR_UNKNOWN }
internal enum class CumulativeBand { BELOW, REVIEW, ABOVE }

internal data class ContinuitySnapshot(
    val totalDays: Long,
    val longestDays: Long,
    val overSixMonths: Boolean,
    val monthLimit: Int,
    val cumulative: CumulativeBand,
)

/** For long-term EU residence check both the Union and the separate Spain ground, not just the latest trip. */
internal enum class HeldAbsence {
    NATIONAL_OUTSIDE_UNION,
    EU_OUTSIDE_UNION,
    BLUE_DERIVED_EU_OUTSIDE_UNION,
    EU_OUTSIDE_SPAIN,
    SPECIAL_OR_UNCONFIRMED,
}

internal data class ReviewPoint(val completedDays: Long, val reviewOn: LocalDate, val reached: Boolean)

internal object LongTermAbsences {
    /**
     * RD 1155/2024 arts 176(a), 183.1–2: only the standard five-year Spain-based continuity test.
     * Not a test of immigration status, residence credit or eligibility. Blue Card mobility, study credit,
     * irregular departures, mixed travel, documented force majeure and cooperation cases require review.
     */
    fun fiveYearsBefore(
        application: LocalDate?,
        basis: AbsenceBasis,
        history: TravelHistory?,
    ): TimelineResult<ContinuitySnapshot> = when {
        application == null -> Unknown.MISSING_DATE
        !inRuleset(application) -> Unknown.OUTSIDE_RULESET
        basis == AbsenceBasis.MIXED_SPECIAL_OR_UNKNOWN -> Unknown.UNSUPPORTED_PROCEDURE
        history == null || !coversPeriod(history, application) -> Unknown.INCOMPLETE_HISTORY
        history.absences.size > MAX_IMPORTED_PERIODS -> Unknown.HISTORY_TOO_LARGE
        history.absences.any { !validInterval(it) } -> Unknown.INCONSISTENT_DATES
        else -> {
            val months = if (basis == AbsenceBasis.ALL_DOCUMENTED_WORK) WORK_MONTHS else STANDARD_MONTHS
            val periods = mergedWithin(history.absences, application.minusYears(LOOKBACK_YEARS), application)
            Estimate(snapshot(periods, months))
        }
    }

    /**
     * RD 1155/2024 art 201.1(c) and 201.2: ongoing uninterrupted absence of an existing holder.
     * The Blue Card extension includes the qualifying family members with long-term EU residence.
     * This flags a review date only: exceptions and a decision by the authority can matter.
     */
    fun review(
        ground: HeldAbsence,
        firstOutside: LocalDate?,
        asOf: LocalDate,
    ): TimelineResult<ReviewPoint> = when {
        firstOutside == null -> Unknown.MISSING_DATE
        !inRuleset(asOf) || firstOutside.year !in CIVIL_YEARS -> Unknown.OUTSIDE_RULESET
        firstOutside > asOf -> Unknown.INCONSISTENT_DATES
        else -> reviewAfter(ground, firstOutside, asOf)
    }

    private fun reviewAfter(
        ground: HeldAbsence,
        start: LocalDate,
        asOf: LocalDate,
    ): TimelineResult<ReviewPoint> {
        val on = when (ground) {
            HeldAbsence.NATIONAL_OUTSIDE_UNION, HeldAbsence.EU_OUTSIDE_UNION -> start.plusYears(1)
            HeldAbsence.BLUE_DERIVED_EU_OUTSIDE_UNION -> start.plusYears(BLUE_YEARS)
            HeldAbsence.EU_OUTSIDE_SPAIN -> start.plusYears(OUTSIDE_SPAIN_YEARS)
            HeldAbsence.SPECIAL_OR_UNCONFIRMED -> return Unknown.UNSUPPORTED_PROCEDURE
        }
        return Estimate(ReviewPoint(ChronoUnit.DAYS.between(start, asOf), on, asOf >= on))
    }

    private fun validInterval(trip: Absence) =
        trip.start.year in CIVIL_YEARS && trip.endExclusive.year in CIVIL_YEARS && trip.start < trip.endExclusive

    private fun coversPeriod(history: TravelHistory, date: LocalDate): Boolean =
        date.minusYears(LOOKBACK_YEARS) in history.coverage && date.minusDays(1) in history.coverage

    private fun mergedWithin(trips: List<Absence>, start: LocalDate, end: LocalDate): List<Absence> {
        val merged = mutableListOf<Absence>()
        trips.asSequence()
            .filter { it.endExclusive > start && it.start < end }
            .map { Absence(maxOf(it.start, start), minOf(it.endExclusive, end)) }
            .sortedBy { it.start }
            .forEach { trip ->
                val last = merged.lastOrNull()
                if (last == null || last.endExclusive < trip.start) {
                    merged.add(trip)
                } else {
                    merged[merged.lastIndex] = Absence(last.start, maxOf(last.endExclusive, trip.endExclusive))
                }
            }
        return merged
    }

    private fun snapshot(periods: List<Absence>, months: Int): ContinuitySnapshot {
        val total = periods.sumOf { it.days }
        // The statute says months, not 300/540 days. For disjoint trips use only conservative
        // lower and upper bounds. Near the threshold, never make up a day-to-month conversion.
        val band = when {
            total < months * SHORTEST_MONTH -> CumulativeBand.BELOW
            total > months * LONGEST_MONTH -> CumulativeBand.ABOVE
            else -> CumulativeBand.REVIEW
        }
        return ContinuitySnapshot(
            totalDays = total,
            longestDays = periods.maxOfOrNull { it.days } ?: 0L,
            overSixMonths = periods.any { it.endExclusive > it.start.plusMonths(CONSECUTIVE_MONTHS) },
            monthLimit = months,
            cumulative = band,
        )
    }

    private const val LAST_CIVIL_YEAR = 9_999
    private val CIVIL_YEARS = 1..LAST_CIVIL_YEAR
    private const val MAX_IMPORTED_PERIODS = 4_096
    private const val LOOKBACK_YEARS = 5L
    private const val CONSECUTIVE_MONTHS = 6L
    private const val STANDARD_MONTHS = 10
    private const val WORK_MONTHS = 18
    private const val SHORTEST_MONTH = 28L
    private const val LONGEST_MONTH = 31L
    private const val BLUE_YEARS = 2L
    private const val OUTSIDE_SPAIN_YEARS = 6L
}
