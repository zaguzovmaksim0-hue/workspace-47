package dev.junta.firmamobile.tietimeline

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongTermAbsencesTest {
    private val asOf = date("2026-12-01")
    private val cover = asOf.minusYears(5)..asOf.minusDays(1)
    private val ordinary = AbsenceBasis.ORDINARY

    @Test
    fun datesAreClippedToFiveYearsThenUnitedBeforeCheckingEitherLimit() {
        val trips = listOf(
            away("2021-11-30", "2021-12-05"),
            away("2023-01-01", "2023-01-03"),
            away("2021-12-03", "2021-12-13"),
            away("2021-12-03", "2021-12-13"),
            away("2021-12-07", "2021-12-09"),
            away("2026-11-28", "2026-12-05"),
            away("2026-12-01", "2026-12-30"),
        )
        val expected = ContinuitySnapshot(17, 12, false, 10, CumulativeBand.BELOW)
        assertEquals(Estimate(expected), report(trips))
        assertEquals(Estimate(ContinuitySnapshot(0, 0, false, 10, CumulativeBand.BELOW)), report(emptyList()))
    }

    @Test
    fun sixCalendarMonthsAreInclusiveNotAHardCodedDayCount() {
        val longer = report(listOf(away("2024-03-01", "2024-09-01"))).value()
        assertEquals(184L, longer.longestDays)
        assertFalse(longer.overSixMonths)
        val shorter = report(
            listOf(
                away("2024-12-01", "2025-03-01"),
                away("2025-03-01", "2025-03-02"),
                away("2024-08-31", "2024-12-01"),
            ),
        ).value()
        assertEquals(183L, shorter.longestDays)
        assertTrue(shorter.overSixMonths)
        assertFalse(report(listOf(away("2023-08-31", "2024-02-29"))).value().overSixMonths)
    }

    @Test
    fun multiplePartialMonthsNearTheTotalLimitRequireReviewNotAnInventedThreeHundredDayRule() {
        val trips = listOf(away("2022-04-01", "2022-09-01"), away("2024-04-01", "2024-09-01"))
        val near = report(trips).value()
        assertEquals(306L, near.totalDays)
        assertEquals(CumulativeBand.REVIEW, near.cumulative)
        assertFalse(near.overSixMonths)
        val more = trips + away("2026-01-01", "2026-01-20")
        assertEquals(CumulativeBand.ABOVE, report(more).value().cumulative)
        val work = report(more, AbsenceBasis.ALL_DOCUMENTED_WORK).value()
        assertEquals(18, work.monthLimit)
        assertEquals(CumulativeBand.BELOW, work.cumulative)
        val extended = more + away("2023-01-01", "2023-06-01") + away("2025-01-01", "2025-06-01")
        assertEquals(CumulativeBand.ABOVE, report(extended, AbsenceBasis.ALL_DOCUMENTED_WORK).value().cumulative)
    }

    @Test
    fun missingCoverageContradictoryOrExceptionalTripsAreNotAcceptedAsZeroAbsence() {
        assertEquals(Unknown.INCOMPLETE_HISTORY, LongTermAbsences.fiveYearsBefore(asOf, ordinary, null))
        val short = TravelHistory(cover.start.plusDays(1)..cover.endInclusive, emptyList())
        assertEquals(Unknown.INCOMPLETE_HISTORY, LongTermAbsences.fiveYearsBefore(asOf, ordinary, short))
        val ended = TravelHistory(cover.start..cover.endInclusive.minusDays(1), emptyList())
        assertEquals(Unknown.INCOMPLETE_HISTORY, LongTermAbsences.fiveYearsBefore(asOf, ordinary, ended))
        assertEquals(Unknown.UNSUPPORTED_PROCEDURE, report(emptyList(), AbsenceBasis.MIXED_SPECIAL_OR_UNKNOWN))
        assertEquals(Unknown.INCONSISTENT_DATES, report(listOf(away("2026-05-01", "2026-04-30"))))
        assertEquals(Unknown.INCONSISTENT_DATES, report(listOf(away("2024-02-29", "2024-02-29"))))
    }

    @Test
    fun qualifyingAndAlreadyHoldingResidenceAreDifferentQuestions() {
        val leaving = date("2024-02-29")
        val year = date("2025-02-28")
        val twoYears = date("2026-02-28")
        val blue = HeldAbsence.BLUE_DERIVED_EU_OUTSIDE_UNION
        val national = HeldAbsence.NATIONAL_OUTSIDE_UNION
        val eu = HeldAbsence.EU_OUTSIDE_UNION
        val outsideSpain = HeldAbsence.EU_OUTSIDE_SPAIN
        listOf(national, eu).forEach {
            assertEquals(Estimate(ReviewPoint(730, year, true)), LongTermAbsences.review(it, leaving, twoYears))
        }
        assertEquals(
            Estimate(ReviewPoint(729, twoYears, false)),
            LongTermAbsences.review(blue, leaving, twoYears.minusDays(1)),
        )
        assertEquals(Estimate(ReviewPoint(730, twoYears, true)), LongTermAbsences.review(blue, leaving, twoYears))
        val sixYears = date("2030-02-28")
        assertEquals(
            Estimate(ReviewPoint(2_191, sixYears, true)),
            LongTermAbsences.review(outsideSpain, leaving, sixYears),
        )
        assertEquals(Unknown.MISSING_DATE, LongTermAbsences.review(national, null, asOf))
        assertEquals(Unknown.INCONSISTENT_DATES, LongTermAbsences.review(blue, asOf.plusDays(1), asOf))
        assertEquals(
            Unknown.UNSUPPORTED_PROCEDURE,
            LongTermAbsences.review(HeldAbsence.SPECIAL_OR_UNCONFIRMED, leaving, asOf),
        )
    }

    @Test
    fun invalidSentinelsAndOversizedImportsDoNotBecomeRealTravelOrUnlimitedHistory() {
        val national = HeldAbsence.NATIONAL_OUTSIDE_UNION
        assertEquals(Unknown.OUTSIDE_RULESET, LongTermAbsences.review(national, LocalDate.MIN, asOf))
        assertEquals(Unknown.INCONSISTENT_DATES, report(listOf(Absence(LocalDate.MIN, LocalDate.MAX))))
        val imported = List(4_097) { away("2024-01-01", "2024-02-01") }
        assertEquals(Unknown.HISTORY_TOO_LARGE, report(imported))
    }

    @Test
    fun leapDayLookbackRetainsFirstDateExcludesFilingDayAndDoesNotBridgeADayBackInSpain() {
        val filing = date("2028-02-29")
        val records = TravelHistory(
            date("2023-02-28")..date("2028-02-28"),
            listOf(
                away("2023-02-27", "2023-03-01"),
                away("2025-01-01", "2025-07-01"),
                away("2025-07-02", "2025-08-01"),
                away("2028-02-28", "2028-03-03"),
            ),
        )
        val target = LongTermAbsences.fiveYearsBefore(filing, ordinary, records).value()
        assertEquals(213L, target.totalDays)
        assertEquals(181L, target.longestDays)
        assertFalse(target.overSixMonths)
    }

    @Test
    fun seededOverlapAndDuplicatesAgreeWithAnIndependentDayByDayOracle() {
        val random = Random(0x51A7)
        repeat(512) {
            val trips = List(random.nextInt(0, 30)) {
                val first = cover.start.plusDays(random.nextLong(-90, 1_860))
                Absence(first, first.plusDays(random.nextLong(1, 200)))
            }
            val expected = dayOracle(trips)
            val actual = report((trips + trips).shuffled(random)).value()
            assertEquals(expected.first, actual.totalDays)
            assertEquals(expected.second, actual.longestDays)
            assertEquals(expected.third, actual.overSixMonths)
            assertEquals(report(trips), Estimate(actual))
        }
    }

    private fun dayOracle(trips: List<Absence>): Triple<Long, Long, Boolean> {
        var total = 0L
        var longest = 0L
        var run = 0L
        var exceeds = false
        var day = cover.start
        while (day < asOf) {
            if (trips.any { day >= it.start && day < it.endExclusive }) {
                run++
                total++
                longest = maxOf(longest, run)
                val end = day.plusDays(1)
                if (end.minusDays(run).plusMonths(6) < end) exceeds = true
            } else {
                run = 0L
            }
            day = day.plusDays(1)
        }
        return Triple(total, longest, exceeds)
    }

    private fun report(trips: List<Absence>, basis: AbsenceBasis = ordinary) =
        LongTermAbsences.fiveYearsBefore(asOf, basis, TravelHistory(cover, trips))

    private fun TimelineResult<ContinuitySnapshot>.value() = (this as Estimate).value
    private fun away(first: String, back: String) = Absence(date(first), date(back))
    private fun date(iso: String) = LocalDate.parse(iso)
}
