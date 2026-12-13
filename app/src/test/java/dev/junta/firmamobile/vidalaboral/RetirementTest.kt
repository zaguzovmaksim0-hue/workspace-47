package dev.junta.firmamobile.vidalaboral

import java.math.BigDecimal
import java.time.LocalDate
import java.time.Period
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RetirementTest {
    private val event = LocalDate.parse("2026-11-30")
    private val older = LocalDate.parse("1955-01-15")

    private fun pension(
        days: Long,
        asOf: LocalDate = event,
        birth: LocalDate = older,
    ): RetirementProjection {
        val span = row(asOf.minusDays(days - 1).toString(), schedule = Schedule.PART_TIME)
        return VidaLaboral(listOf(span, span)).retirement(asOf, birth)
    }

    @Test
    fun serviceAndAgeAreIndependentAtExactDayThresholds() {
        val birthday = event.minusYears(65)
        val early = pension(13_961, event, birthday)
        assertEquals(Period.of(66, 10, 0), early.requiredAge)
        assertFalse(early.ageMet)
        assertTrue(pension(13_962, event, birthday).ageMet)
        assertFalse(pension(13_962, event, birthday.plusDays(1)).ageMet)
        assertTrue(pension(13_961, event, event.minusMonths(802)).ageMet)
        val next = event.plusYears(1)
        assertEquals(Period.ofYears(67), pension(14_052, next).requiredAge)
        assertEquals(Period.ofYears(65), pension(14_053, next).requiredAge)
        assertFalse(pension(14_052, next, next.minusMonths(803)).ageMet)
        assertTrue(pension(14_052, next, next.minusYears(67)).ageMet)
    }

    @Test
    fun fullMonthsAndDifferentPercentageScalesDoNotRoundPartialMonthsUp() {
        assertNull(pension(5_474).servicePercent)
        assertEquals(BigDecimal("50.00"), pension(5_475).servicePercent)
        assertEquals(BigDecimal("50.00"), pension(5_505).servicePercent)
        assertEquals(BigDecimal("50.21"), pension(5_506).servicePercent)
        assertEquals(BigDecimal("60.29"), pension(6_966).servicePercent)
        assertEquals(BigDecimal("60.48"), pension(6_996).servicePercent)
        assertEquals(BigDecimal("99.81"), pension(13_322).servicePercent)
        assertEquals(BigDecimal("100.00"), pension(13_323).servicePercent)
        val next = event.plusYears(1)
        assertEquals(BigDecimal("97.12"), pension(13_019, next).servicePercent)
        assertEquals(BigDecimal("98.92"), pension(13_323, next).servicePercent)
        assertEquals(BigDecimal("99.82"), pension(13_504, next).servicePercent)
        assertEquals(BigDecimal("100.00"), pension(13_505, next).servicePercent)
        assertEquals(BigDecimal("100.00"), pension(17_000, next).servicePercent)
    }

    @Test
    fun seededCompleteMonthBoundariesAgainstIndependentRationalOracle() {
        val random = Random(18357L)
        repeat(320) {
            val days = random.nextInt(17880).toLong()
            val asOf = event.plusYears(random.nextInt(3).toLong())
            val today = pension(days, asOf)
            val tomorrow = pension(days + 1, asOf)
            assertEquals((days * 12 / 365).toInt(), today.completeMonths)
            val rate = today.servicePercent
            if (rate != null) {
                assertTrue(rate <= BigDecimal("100.00"))
                assertTrue(requireNotNull(tomorrow.servicePercent) >= rate)
            }
        }
    }

    @Test
    fun fifteenYearsAloneDoNotSatisfyTheRollingTwoYearRequirement() {
        val early = row("1980-02-01", "1996-03-27")
        val short = row(event.minusDays(728).toString())
        val left = event.plusDays(1).minusYears(15)
        val outside = row(left.minusDays(1).toString(), left.minusDays(1).toString())
        val without = VidaLaboral(listOf(early, short, outside)).retirement(event, older)
        assertTrue(without.generalMet)
        assertFalse(without.specificMet)
        assertFalse(without.thresholdsMet)
        val included = outside.copy(baja = left)
        val history = VidaLaboral(listOf(early, short, included))
        assertTrue(history.retirement(event, older).thresholdsMet)
        assertTrue(VidaLaboral(listOf(early)).retirement(event, older, early.baja!!).thresholdsMet)
        assertTrue(pension(5_475).generalMet)
        assertFalse(pension(5_474).generalMet)
    }

    @Test
    fun fixedDiscontinuousUsesOneAndAHalfOnlyForRetirementCappedPerCalendarYear() {
        val leap = row("2024-01-01", "2024-12-31", schedule = Schedule.FIXED_DISCONTINUOUS)
        val winter = row("2025-12-30", "2026-01-02", schedule = Schedule.FIXED_DISCONTINUOUS)
        val uncredited = row("2000-01-01", "2023-12-31", credit = employeeCredit.copy(retirement = false))
        val history = VidaLaboral(listOf(leap, winter, winter, uncredited))
        assertEquals(0, history.retirement(event, older).totalDays.compareTo(BigDecimal("372")))
        val oneDay = winter.copy(baja = winter.alta)
        val partial = VidaLaboral(listOf(oneDay)).retirement(event, older)
        assertEquals(0, partial.totalDays.compareTo(BigDecimal("1.5")))
        assertEquals(1, VidaLaboral(listOf(oneDay)).summary(event).netDays)
        assertEquals(0, partial.completeMonths)
    }

    @Test
    fun calendarAgeUsesEndOfMonthAndRejectsOutOfScopeYears() {
        val leapBirth = LocalDate.parse("1964-02-29")
        val assessment = LocalDate.parse("2031-02-28")
        assertTrue(pension(730, assessment, leapBirth).ageMet)
        assertFalse(pension(730, assessment.minusDays(1), leapBirth).ageMet)
        assertThrows(IllegalArgumentException::class.java) { pension(730, event.minusYears(1)) }
        assertThrows(IllegalArgumentException::class.java) {
            VidaLaboral(emptyList()).retirement(event, older, event.plusDays(1))
        }
    }
}
