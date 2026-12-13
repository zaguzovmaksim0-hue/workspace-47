package dev.junta.firmamobile.vidalaboral

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarenciaTest {
    private val event = LocalDate.parse("2026-03-01")
    private val adult = LocalDate.parse("1990-06-03")
    private val regime = 111

    @Test
    fun partTimeRuleChangesOnClaimDateNotOnHireDate() {
        val past = row("2020-01-01", "2020-06-28", schedule = Schedule.PART_TIME)
        val history = VidaLaboral(listOf(past))
        val before = history.benefits(LocalDate.parse("2023-09-30"), adult, regime)
        val after = history.benefits(LocalDate.parse("2023-10-01"), adult, regime)
        assertNull(before.itCommon.satisfied)
        assertNull(before.birthCare.satisfied)
        assertEquals(DayRequirement(180, 180, 5), after.itCommon)
        assertEquals(true, after.birthCare.satisfied)
        assertEquals(180, before.paro.days)
        assertEquals(180, after.paro.days)
    }

    @Test
    fun paroOnlyUsesUnspentDaysAndItsOwnSixYearWindow() {
        val first = event.minusYears(6)
        val eligible = row(first.minusDays(1).toString(), first.plusDays(358).toString(), schedule = Schedule.PART_TIME)
        val used = row("2022-01-01", "2024-01-01", credit = employeeCredit.copy(unusedParo = false))
        val rows = listOf(eligible, eligible.copy(employerKey = 2), used, row(event.toString()))
        val before = VidaLaboral(rows).benefits(event, adult, regime)
        assertEquals(DayRequirement(359, 360, 6), before.paro)
        assertFalse(before.paro.satisfied)
        val last = row(event.minusDays(1).toString())
        val after = VidaLaboral(rows + last).benefits(event, adult, regime)
        assertTrue(after.paro.satisfied)
        assertEquals(360, after.paro.days)
        val moved = VidaLaboral(rows + last).benefits(event, adult, regime, paroAnchor = event.minusDays(1))
        assertEquals(360, moved.paro.days)
    }

    @Test
    fun temporaryDisabilityChecksTheCoveredRegimeAndActualDaysOfAlta() {
        val first = event.minusYears(5)
        val old = row(first.minusDays(3).toString(), first.toString())
        val other = row("2023-01-01", "2025-12-31", regime = 2)
        val seasonal = row("2024-01-01", "2024-06-26", schedule = Schedule.FIXED_DISCONTINUOUS)
        val history = VidaLaboral(listOf(old, other, seasonal))
        val result = history.benefits(event, adult, regime)
        assertEquals(DayRequirement(179, 180, 5), result.itCommon)
        assertEquals(false, result.itCommon.satisfied)
        assertEquals(true, history.benefits(event, adult, 2).itCommon.satisfied)
        assertEquals(NoMinimum, result.itAccidentOrOccupational)
        assertEquals(NoMinimum, result.itExemptSpecialCases)
        assertEquals(EitherPeriod(DayRequirement(182, 180, 7), DayRequirement(182, 360)), result.itWeek39)
        val seasonalOnly = VidaLaboral(listOf(seasonal)).benefits(event, adult, regime)
        assertEquals(false, seasonalOnly.itWeek39.satisfied)
    }

    @Test
    fun ageBandsAndAlternativeLifetimeRequirementForBirth() {
        val past = row("2018-01-01", "2018-06-29")
        val history = VidaLaboral(listOf(past))
        val youngest = history.benefits(event, event.minusYears(21).plusDays(1), regime)
        assertEquals(NoMinimum, youngest.birthCare)
        val at21 = VidaLaboral(emptyList()).benefits(event, event.minusYears(21), regime)
        assertEquals(false, at21.birthCare.satisfied)
        val young = history.benefits(event, event.minusYears(26).plusDays(1), regime)
        assertEquals(EitherPeriod(DayRequirement(0, 90, 7), DayRequirement(180, 180)), young.birthCare)
        assertEquals(true, young.birthCare.satisfied)
        val older = history.benefits(event, event.minusYears(26), regime)
        assertEquals(EitherPeriod(DayRequirement(0, 180, 7), DayRequirement(180, 360)), older.birthCare)
        assertEquals(false, older.birthCare.satisfied)
        val full = VidaLaboral(listOf(past.copy(baja = LocalDate.parse("2018-12-26"))))
        assertEquals(true, full.benefits(event, adult, regime).birthCare.satisfied)
    }

    @Test
    fun birthCanUseDifferentDatesForAgeAndContributionCutoff() {
        val leave = event.minusDays(5)
        val first = event.minusYears(7)
        val history = VidaLaboral(listOf(row(first.minusDays(5).toString(), first.plusDays(89).toString())))
        val result = history.benefits(event, event.minusYears(26), regime, BirthDates(leave, event))
        assertEquals(EitherPeriod(DayRequirement(90, 90, 7), DayRequirement(95, 180)), result.birthCare)
        assertEquals(true, result.birthCare.satisfied)
        assertEquals(false, result.itWeek39.satisfied)
    }

    @Test
    fun unsupportedFutureAnchorsAndImpossibleDatesCannotGrantCredit() {
        val history = VidaLaboral(emptyList())
        assertThrows(IllegalArgumentException::class.java) { history.benefits(event, event.plusDays(1), regime) }
        assertThrows(IllegalArgumentException::class.java) {
            VidaLaboral(listOf(row("1975-01-01"))).benefits(event, adult, regime)
        }
        assertThrows(IllegalArgumentException::class.java) {
            history.benefits(event, adult, regime, paroAnchor = event.plusDays(1))
        }
    }
}
