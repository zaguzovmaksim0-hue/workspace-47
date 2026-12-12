package dev.junta.firmamobile.padronkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

class VolanteAgeTest {
    private val presentation = LocalDate.of(2026, 8, 31)
    private val madrid = VolantePurpose.MADRID_TSI_SOCIAL_SECURITY
    private val dni = VolantePurpose.FIRST_DNI_IN_SPAIN

    @Test
    fun noUniversalExpiryOrEquivalenceToCertificate() {
        val old = presentation.minusYears(2)
        val unknown = assessVolante(old, presentation)
        assertEquals(VolanteStatus.CHECK_REQUIREMENT, unknown.status)
        assertEquals(730L, unknown.ageInDays)
        assertNull(unknown.earliestIssue)
        val certificate = assessVolante(presentation, presentation, VolantePurpose.CERTIFICATE_ONLY)
        assertEquals(VolanteStatus.NEED_CERTIFICATE, certificate.status)
        assertNull(certificate.earliestIssue)
    }

    @Test
    fun madridOrdinaryCardIsAboutIssueDateNotLengthOfResidence() {
        val threshold = LocalDate.of(2026, 6, 2)
        for (days in listOf(0L, 1L, 89L, 90L, 91L)) {
            val result = assessVolante(presentation.minusDays(days), presentation, madrid)
            assertEquals(threshold, result.earliestIssue)
            assertEquals(days, result.ageInDays)
            val expected = if (days <= 90) VolanteStatus.WITHIN_WINDOW else VolanteStatus.OLDER_THAN_REQUESTED
            assertEquals(expected, result.status)
        }
        assertTrue(madrid.source.url.contains("comunidad.madrid"))
    }

    @Test
    fun calendarMonthsCanBeLongerOrShorterThanNinetyDays() {
        val longWindow = LocalDate.of(2026, 5, 31)
        assertEquals(VolanteStatus.WITHIN_WINDOW, assessVolante(longWindow, presentation, dni).status)
        assertEquals(VolanteStatus.OLDER_THAN_REQUESTED, assessVolante(longWindow, presentation, madrid).status)
        val feb = LocalDate.of(2026, 2, 1)
        val may = LocalDate.of(2026, 5, 2)
        assertEquals(VolanteStatus.OLDER_THAN_REQUESTED, assessVolante(feb, may, dni).status)
        assertEquals(VolanteStatus.WITHIN_WINDOW, assessVolante(feb, may, madrid).status)
    }

    @Test
    fun monthEndClampingIsNotTreatedAsGuaranteedAcceptance() {
        val feb = LocalDate.of(2026, 2, 28)
        val day90 = LocalDate.of(2026, 5, 29)
        assertEquals(VolanteStatus.WITHIN_WINDOW, assessVolante(feb, day90, madrid).status)
        assertEquals(VolanteStatus.CHECK_MONTH_END, assessVolante(feb, day90, dni).status)
        val leap = LocalDate.of(2028, 2, 29)
        val mayEnd = LocalDate.of(2028, 5, 31)
        assertEquals(VolanteStatus.CHECK_MONTH_END, assessVolante(leap, mayEnd, dni).status)
        assertNull(assessVolante(leap, mayEnd, dni).earliestIssue)
        assertEquals(VolanteStatus.WITHIN_WINDOW, assessVolante(leap, mayEnd.minusDays(2), dni).status)
        assertEquals(VolanteStatus.WITHIN_WINDOW, assessVolante(leap.plusDays(1), mayEnd, dni).status)
        assertEquals(VolanteStatus.OLDER_THAN_REQUESTED, assessVolante(leap.minusDays(1), mayEnd, dni).status)
    }

    @Test
    fun missingFutureAndUnrepresentableDatesCannotPass() {
        for (use in VolantePurpose.entries) {
            val future = assessVolante(presentation.plusDays(1), presentation, use)
            assertEquals(VolanteStatus.FUTURE_ISSUE, future.status)
            assertNull(future.ageInDays)
            assertEquals(VolanteStatus.MISSING_ISSUE, assessVolante(null, presentation, use).status)
            for (date in listOf(LocalDate.MIN, LocalDate.MAX)) {
                assertEquals(VolanteStatus.INVALID_DATE, assessVolante(date, date, use).status)
            }
        }
    }

    @Test
    fun seededCalendarBoundariesUseDatesWithoutClockOrTimeZone() {
        val random = Random(8012)
        repeat(2048) {
            val submitted = presentation.plusDays(random.nextLong(0, 10000))
            val age = random.nextLong(0, 160)
            val issued = submitted.minusDays(age)
            val madridResult = assessVolante(issued, submitted, madrid)
            assertEquals(ChronoUnit.DAYS.between(issued, submitted), madridResult.ageInDays)
            assertEquals(age <= 90, madridResult.status == VolanteStatus.WITHIN_WINDOW)
            val months = submitted.year * 12 + submitted.monthValue - issued.year * 12 - issued.monthValue
            val expected = when {
                months < 3 -> VolanteStatus.WITHIN_WINDOW
                months > 3 -> VolanteStatus.OLDER_THAN_REQUESTED
                issued.dayOfMonth >= submitted.dayOfMonth -> VolanteStatus.WITHIN_WINDOW
                issued.dayOfMonth == issued.lengthOfMonth() -> VolanteStatus.CHECK_MONTH_END
                else -> VolanteStatus.OLDER_THAN_REQUESTED
            }
            assertEquals(expected, assessVolante(issued, submitted, dni).status)
            assertEquals(VolanteStatus.CHECK_REQUIREMENT, assessVolante(issued, submitted).status)
        }
    }
}
