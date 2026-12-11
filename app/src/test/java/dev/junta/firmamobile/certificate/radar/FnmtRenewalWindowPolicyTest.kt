package dev.junta.firmamobile.certificate.radar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FnmtRenewalWindowPolicyTest {
    private val madrid: ZoneId = FnmtRenewalWindowPolicy.SPAIN_ZONE_ID
    private val baseNow: Instant = Instant.parse("2026-05-01T10:00:00Z") // 2026-05-01 12:00 Europe/Madrid

    @Test
    fun boundary61DaysIsHealthyAndRenewalNotYetOpen() {
        val assessment = evaluateDaysOffset(61)

        assertEquals(FnmtRenewalWindowStatus.HEALTHY, assessment.status)
        assertEquals(61L, assessment.daysRemaining)
        assertFalse(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, assessment.renewalUrl)
        assertEquals(LocalDate.of(2026, 7, 1), assessment.expiryDate)
        assertEquals(LocalDate.of(2026, 5, 2), assessment.renewalOpensOn)
    }

    @Test
    fun boundary60DaysOpensOnlineRenewalWindow() {
        val assessment = evaluateDaysOffset(60)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(60L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
        assertEquals(
            "https://www.sede.fnmt.gob.es/certificados/persona-fisica/renovar",
            assessment.renewalUrl,
        )
    }

    @Test
    fun boundary30DaysIsOnlineRenewalOpenAndNotUrgent() {
        val assessment = evaluateDaysOffset(30)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(30L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
    }

    @Test
    fun boundary7DaysIsOnlineRenewalOpenAndUrgent() {
        val assessment = evaluateDaysOffset(7)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(7L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertTrue(assessment.isUrgent)
    }

    @Test
    fun boundary1DayIsLastDayForOnlineRenewal() {
        val assessment = evaluateDaysOffset(1)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(1L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertTrue(assessment.isUrgent)
    }

    @Test
    fun boundary0DaysRequiresOfficeVisit() {
        val assessment = evaluateDaysOffset(0)

        assertEquals(FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED, assessment.status)
        assertEquals(0L, assessment.daysRemaining)
        assertFalse(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
    }

    @Test
    fun boundaryMinus1DayRequiresOfficeVisitAndPreservesNegativeDays() {
        val assessment = evaluateDaysOffset(-1)

        assertEquals(FnmtRenewalWindowStatus.EXPIRED_OFFICE_VISIT_REQUIRED, assessment.status)
        assertEquals(-1L, assessment.daysRemaining)
        assertFalse(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
    }

    @Test
    fun taxWindowBoundariesForAllFourSpanishQuartersAreExact() {
        // Q4 Annual: Jan 1..30
        assertEquals(SpanishTaxQuarterWindow.Q4_ANNUAL, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 1, 1)))
        assertEquals(SpanishTaxQuarterWindow.Q4_ANNUAL, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 1, 30)))
        assertNull(FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 1, 31)))

        // Q1: Apr 1..20
        assertNull(FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 3, 31)))
        assertEquals(SpanishTaxQuarterWindow.Q1, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 4, 1)))
        assertEquals(SpanishTaxQuarterWindow.Q1, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 4, 20)))
        assertNull(FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 4, 21)))

        // Q2: Jul 1..20
        assertNull(FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 6, 30)))
        assertEquals(SpanishTaxQuarterWindow.Q2, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 7, 1)))
        assertEquals(SpanishTaxQuarterWindow.Q2, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 7, 20)))
        assertNull(FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 7, 21)))

        // Q3: Oct 1..20
        assertNull(FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 9, 30)))
        assertEquals(SpanishTaxQuarterWindow.Q3, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 10, 1)))
        assertEquals(SpanishTaxQuarterWindow.Q3, FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 10, 20)))
        assertNull(FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 10, 21)))
    }

    @Test
    fun crossYearRenewalWindowFromDec11ToJan15FlagsQ4AnnualOverlap() {
        val now = Instant.parse("2026-12-11T10:00:00Z")
        val notAfter = Instant.parse("2027-01-15T10:00:00Z")

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = madrid)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(35L, assessment.daysRemaining)
        assertTrue(assessment.overlapsTaxWindow)
        assertEquals(listOf(SpanishTaxQuarterWindow.Q4_ANNUAL), assessment.overlappingTaxWindows)
    }

    @Test
    fun renewalWindowSpanningFullJanuaryTaxPeriodFlagsQ4AnnualOverlap() {
        val now = Instant.parse("2026-12-11T10:00:00Z")
        val notAfter = Instant.parse("2027-02-05T10:00:00Z")

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = madrid)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(56L, assessment.daysRemaining)
        assertTrue(assessment.overlapsTaxWindow)
        assertEquals(listOf(SpanishTaxQuarterWindow.Q4_ANNUAL), assessment.overlappingTaxWindows)
    }

    @Test
    fun renewalWindowBetweenTaxQuartersHasNoOverlap() {
        val now = Instant.parse("2026-05-01T10:00:00Z")
        val notAfter = Instant.parse("2026-06-15T10:00:00Z")

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = madrid)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(45L, assessment.daysRemaining)
        assertFalse(assessment.overlapsTaxWindow)
        assertTrue(assessment.overlappingTaxWindows.isEmpty())
    }

    @Test
    fun healthyCertificateDoesNotFalselyFlagInterveningTaxQuarters() {
        val now = Instant.parse("2026-02-01T10:00:00Z")
        val notAfter = Instant.parse("2026-05-15T10:00:00Z")

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = madrid)

        assertEquals(FnmtRenewalWindowStatus.HEALTHY, assessment.status)
        assertFalse(assessment.overlapsTaxWindow)
        assertTrue(assessment.overlappingTaxWindows.isEmpty())
    }

    @Test
    fun healthyCertificateExpiringInsideQ1FlagsQ1Overlap() {
        val now = Instant.parse("2026-01-15T10:00:00Z")
        val notAfter = Instant.parse("2026-04-15T10:00:00Z")

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = madrid)

        assertEquals(FnmtRenewalWindowStatus.HEALTHY, assessment.status)
        assertTrue(assessment.overlapsTaxWindow)
        assertEquals(listOf(SpanishTaxQuarterWindow.Q1), assessment.overlappingTaxWindows)
    }

    @Test
    fun timezoneBoundaryRespectsMadridDateOverUtcDate() {
        // 2026-05-01T22:30:00Z is 2026-05-02 00:30 in Europe/Madrid.
        // 2026-07-01T21:00:00Z is 2026-07-01 23:00 in Europe/Madrid (60 days later in Madrid, 61 in UTC).
        val now = Instant.parse("2026-05-01T22:30:00Z")
        val notAfter = Instant.parse("2026-07-01T21:00:00Z")

        val madridResult = FnmtRenewalWindowPolicy.evaluate(notAfter, now, madrid)
        val utcResult = FnmtRenewalWindowPolicy.evaluate(notAfter, now, ZoneId.of("UTC"))

        assertEquals(60L, madridResult.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, madridResult.status)

        assertEquals(61L, utcResult.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.HEALTHY, utcResult.status)
    }

    private fun evaluateDaysOffset(days: Long): FnmtRenewalAssessment {
        val notAfter = baseNow.atZone(madrid).plusDays(days).toInstant()
        return FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = baseNow, zoneId = madrid)
    }
}
