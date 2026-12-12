package dev.junta.firmamobile.habiles

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Ley39DeadlineTest {
    private val none = mapOf(2026 to emptySet<LocalDate>(), 2027 to emptySet())
    private val madrid = AgePlace(AgeArea.MADRID, none)
    private val ordinary = DeadlineCalendar.Ordinary(madrid, madrid)

    @Test
    fun countingStartsTheNextDayEvenIfNoticeIsOnAWeekend() {
        val days = due("2026-01-03", 2)
        assertEquals(date("2026-01-04"), days.startsOn)
        assertEquals(date("2026-01-07"), days.lastDay)
        assertEquals(days.lastDay, days.unadjusted)
    }

    @Test
    fun calendarDaysIncludeHolidaysInsideButExtendAFinalClosureAcrossSeveralDays() {
        assertEquals(date("2026-12-09"), due("2026-12-04", 1, DeadlineUnit.CALENDAR_DAYS).lastDay)
        val days = due("2026-12-04", 6, DeadlineUnit.CALENDAR_DAYS)
        assertEquals(date("2026-12-10"), days.lastDay)
        assertEquals(days.lastDay, days.unadjusted)
        assertEquals(date("2026-12-16"), due("2026-12-04", 6).lastDay)
    }

    @Test
    fun monthsKeepTheNoticeDayInsteadOfTheDayAfterOrChainingClippedMonths() {
        val one = due("2026-01-31", 1, DeadlineUnit.MONTHS)
        assertEquals(date("2026-02-01"), one.startsOn)
        assertEquals(date("2026-02-28"), one.unadjusted)
        assertEquals(date("2026-03-02"), one.lastDay)
        assertEquals(date("2026-03-31"), due("2026-01-31", 2, DeadlineUnit.MONTHS).lastDay)
        assertEquals(date("2026-04-30"), due("2026-03-31", 1, DeadlineUnit.MONTHS).lastDay)
        assertEquals(date("2027-01-07"), due("2026-01-06", 1, DeadlineUnit.YEARS).lastDay)
    }

    @Test
    fun bothRegionalCalendarsCountInEitherOrderIncludingDifferentEasterExceptions() {
        val valencia = AgePlace(AgeArea.VALENCIAN_COMMUNITY, none)
        assertEquals(date("2026-04-06"), due("2026-04-01", 1).lastDay)
        for (places in listOf(madrid to valencia, valencia to madrid)) {
            val pair = DeadlineCalendar.Ordinary(places.first, places.second)
            assertEquals(date("2026-04-07"), due("2026-04-01", 1, calendar = pair).lastDay)
            assertEquals(date("2026-03-20"), due("2026-03-18", 1, calendar = pair).lastDay)
        }
    }

    @Test
    fun bothMunicipalCalendarsCountWithoutDoubleSubtractionAndAreSnapshotted() {
        val closures = mutableSetOf(date("2026-01-07"), date("2026-01-08"))
        val byYear = mutableMapOf(2026 to closures)
        val home = AgePlace(AgeArea.ANDALUSIA, byYear)
        val agency = AgePlace(AgeArea.ANDALUSIA, mapOf(2026 to setOf(date("2026-01-08"), date("2026-01-09"))))
        closures.clear()
        byYear.clear()
        val calendar = DeadlineCalendar.Ordinary(home, agency)
        assertEquals(date("2026-01-12"), due("2026-01-05", 1, calendar = calendar).lastDay)
        assertEquals(date("2026-01-12"), due("2026-01-05", 2, DeadlineUnit.CALENDAR_DAYS, calendar).lastDay)
    }

    @Test
    fun missingMunicipalYearsStayExplicitEvenIfOtherYearsAreConfirmed() {
        val home = AgePlace(AgeArea.MADRID, mapOf(2027 to emptySet()))
        val agency = AgePlace(AgeArea.ANDALUSIA, mapOf(2026 to emptySet()))
        val calendar = DeadlineCalendar.Ordinary(home, agency)
        val result = calculateDeadline(date("2026-12-30"), 2, calendar) as Deadline.Projection
        assertEquals(date("2027-01-04"), result.earliestByKnownCalendar.lastDay)
        assertEquals(setOf(2026), result.checkResidenceYears)
        assertEquals(setOf(2027), result.checkOfficeYears)
        val atEnd = calculateDeadline(date("2026-12-30"), 5, calendar, DeadlineUnit.CALENDAR_DAYS)
        assertEquals(emptySet<Int>(), (atEnd as Deadline.Projection).checkResidenceYears)
        assertEquals(setOf(2027), atEnd.checkOfficeYears)
    }

    @Test
    fun registryUsesOnlyItsDeclaredCalendarAndRejectsMissingCoverage() {
        val closures = "01-01 01-06 04-03 05-01 10-12 12-08 12-25 09-21"
            .split(" ").map { date("2026-$it") }.toSet()
        val registry = DeadlineCalendar.ElectronicRegistry(mapOf(2026 to closures))
        assertEquals(date("2026-09-22"), due("2026-09-18", 1, calendar = registry).lastDay)
        assertEquals(date("2026-12-07"), due("2026-12-04", 1, calendar = registry).lastDay)
        assertEquals(
            Deadline.Unknown(DeadlineProblem.REGISTRY_CALENDAR_MISSING),
            calculateDeadline(date("2026-12-31"), 1, registry),
        )
        assertThrows(IllegalArgumentException::class.java) { DeadlineCalendar.ElectronicRegistry(none) }
    }

    @Test
    fun noOverflowNoGuessesForOutOfEditionAndNonPositiveTerms() {
        for (unit in DeadlineUnit.entries) {
            for (event in listOf(LocalDate.MAX, LocalDate.MIN, date("2027-12-31"), date("2025-01-01"))) {
                assertEquals(
                    Deadline.Unknown(DeadlineProblem.OUTSIDE_EDITION),
                    calculateDeadline(event, 1, ordinary, unit),
                )
            }
            for (bad in listOf(Int.MIN_VALUE, -1, 0)) {
                assertEquals(
                    Deadline.Unknown(DeadlineProblem.INVALID_AMOUNT),
                    calculateDeadline(date("2026-01-01"), bad, ordinary, unit),
                )
            }
            assertTrue(calculateDeadline(date("2026-01-02"), Int.MAX_VALUE, ordinary, unit) is Deadline.Unknown)
        }
        assertEquals(date("2026-01-02"), due("2025-12-31", 1).lastDay)
        assertEquals(date("2027-12-31"), due("2027-12-30", 1).lastDay)
    }

    @Test
    fun wrongMunicipalYearIsNotSilentlyIgnored() {
        assertThrows(IllegalArgumentException::class.java) {
            AgePlace(AgeArea.ARAGON, mapOf(2026 to setOf(date("2027-01-01"))))
        }
    }

    private fun due(
        event: String,
        length: Int,
        unit: DeadlineUnit = DeadlineUnit.WORKING_DAYS,
        calendar: DeadlineCalendar = ordinary,
    ): DeadlineDates = (calculateDeadline(date(event), length, calendar, unit) as Deadline.Calculated).dates
}

internal fun date(value: String): LocalDate = LocalDate.parse(value)
