package dev.junta.firmamobile.certificate.radar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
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
        assertFalse(assessment.isExpired)
        assertEquals(61L, assessment.daysRemaining)
        assertFalse(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
        assertNull(assessment.renewalUrl)
        assertEquals(LocalDate.of(2026, 7, 1), assessment.expiryDate)
        assertEquals(LocalDate.of(2026, 5, 2), assessment.renewalOpensOn)
    }

    @Test
    fun boundary60DaysOpensOnlineRenewalWindow() {
        val assessment = evaluateDaysOffset(60)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertFalse(assessment.isExpired)
        assertEquals(60L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
        assertEquals(
            "https://www.sede.fnmt.gob.es/certificados/persona-fisica/renovar",
            assessment.renewalUrl,
        )
    }

    @Test
    fun boundary59DaysIsOnlineRenewalOpen() {
        val assessment = evaluateDaysOffset(59)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertFalse(assessment.isExpired)
        assertEquals(59L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, assessment.renewalUrl)
    }

    @Test
    fun boundary30DaysIsOnlineRenewalOpenAndNotUrgent() {
        val assessment = evaluateDaysOffset(30)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertFalse(assessment.isExpired)
        assertEquals(30L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
    }

    @Test
    fun boundary7DaysIsOnlineRenewalOpenAndUrgent() {
        val assessment = evaluateDaysOffset(7)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertFalse(assessment.isExpired)
        assertEquals(7L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertTrue(assessment.isUrgent)
    }

    @Test
    fun boundary1DayIsOnlineRenewalOpenAndUrgent() {
        val assessment = evaluateDaysOffset(1)

        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertFalse(assessment.isExpired)
        assertEquals(1L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertTrue(assessment.isUrgent)
    }

    @Test
    fun sameDayBeforeNotAfter0900Vs1800IsStillValidAndOnlineRenewalOpen() {
        val now = ZonedDateTime.of(2026, 5, 1, 9, 0, 0, 0, madrid).toInstant()
        val notAfter = ZonedDateTime.of(2026, 5, 1, 18, 0, 0, 0, madrid).toInstant()

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = madrid)

        assertFalse(assessment.isExpired)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(0L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertTrue(assessment.isUrgent)
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, assessment.renewalUrl)
    }

    @Test
    fun exactNotAfterInstantIsInclusiveAndNotExpired() {
        val notAfter = ZonedDateTime.of(2026, 5, 1, 18, 0, 0, 0, madrid).toInstant()

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = notAfter, zoneId = madrid)

        assertFalse(assessment.isExpired)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, assessment.status)
        assertEquals(0L, assessment.daysRemaining)
        assertTrue(assessment.isOnlineRenewalAvailable)
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, assessment.renewalUrl)
    }

    @Test
    fun oneSecondAfterNotAfterOnSameDayIsExpiredAndRenewalUrlIsNull() {
        val notAfter = ZonedDateTime.of(2026, 5, 1, 18, 0, 0, 0, madrid).toInstant()
        val now = notAfter.plusSeconds(1)

        val assessment = FnmtRenewalWindowPolicy.evaluate(notAfter = notAfter, now = now, zoneId = madrid)

        assertTrue(assessment.isExpired)
        assertEquals(FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED, assessment.status)
        assertEquals(0L, assessment.daysRemaining)
        assertFalse(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
        assertNull(assessment.renewalUrl)
    }

    @Test
    fun boundaryMinus1DayIsExpiredAndPreservesNegativeDays() {
        val assessment = evaluateDaysOffset(-1)

        assertTrue(assessment.isExpired)
        assertEquals(FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED, assessment.status)
        assertEquals(-1L, assessment.daysRemaining)
        assertFalse(assessment.isOnlineRenewalAvailable)
        assertFalse(assessment.isUrgent)
        assertNull(assessment.renewalUrl)
    }

    @Test
    fun midnightBoundaryInMadridRespectsInclusiveNotAfterAndCalendarDayTransition() {
        val notAfterMidnight = ZonedDateTime.of(2026, 5, 2, 0, 0, 0, 0, madrid).toInstant()

        val oneSecondBefore = FnmtRenewalWindowPolicy.evaluate(
            notAfter = notAfterMidnight,
            now = notAfterMidnight.minusSeconds(1),
            zoneId = madrid,
        )
        assertFalse(oneSecondBefore.isExpired)
        assertEquals(1L, oneSecondBefore.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, oneSecondBefore.status)

        val exactMidnight = FnmtRenewalWindowPolicy.evaluate(
            notAfter = notAfterMidnight,
            now = notAfterMidnight,
            zoneId = madrid,
        )
        assertFalse(exactMidnight.isExpired)
        assertEquals(0L, exactMidnight.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, exactMidnight.status)

        val oneSecondAfter = FnmtRenewalWindowPolicy.evaluate(
            notAfter = notAfterMidnight,
            now = notAfterMidnight.plusSeconds(1),
            zoneId = madrid,
        )
        assertTrue(oneSecondAfter.isExpired)
        assertEquals(0L, oneSecondAfter.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED, oneSecondAfter.status)
        assertNull(oneSecondAfter.renewalUrl)
    }

    @Test
    fun springForwardDstTransitionPreservesInstantExpiryAndMadridCalendarDays() {
        // Europe/Madrid springs forward on 2026-03-29 (02:00 CET -> 03:00 CEST, 23h day).
        val now = ZonedDateTime.of(2026, 2, 1, 12, 0, 0, 0, madrid).toInstant()
        val sixtyDaysLater = ZonedDateTime.of(2026, 4, 2, 12, 0, 0, 0, madrid).toInstant()
        val sixtyOneDaysLater = ZonedDateTime.of(2026, 4, 3, 12, 0, 0, 0, madrid).toInstant()

        val at60 = FnmtRenewalWindowPolicy.evaluate(notAfter = sixtyDaysLater, now = now, zoneId = madrid)
        val at61 = FnmtRenewalWindowPolicy.evaluate(notAfter = sixtyOneDaysLater, now = now, zoneId = madrid)

        assertFalse(at60.isExpired)
        assertEquals(60L, at60.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, at60.status)

        assertFalse(at61.isExpired)
        assertEquals(61L, at61.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.HEALTHY, at61.status)
    }

    @Test
    fun fallBackDstTransitionUsesInstantComparisonNotWallClockOrder() {
        // Europe/Madrid falls back on 2026-10-25 (03:00 CEST -> 02:00 CET, 25h day).
        // 00:30Z = 02:30+02:00 (first 02:xx), 01:15Z = 02:15+01:00 (second 02:xx, 45 min later).
        val earlierInstant = Instant.parse("2026-10-25T00:30:00Z")
        val laterInstant = Instant.parse("2026-10-25T01:15:00Z")

        val stillValid = FnmtRenewalWindowPolicy.evaluate(
            notAfter = laterInstant,
            now = earlierInstant,
            zoneId = madrid,
        )
        assertFalse(stillValid.isExpired)
        assertEquals(0L, stillValid.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, stillValid.status)

        val alreadyExpired = FnmtRenewalWindowPolicy.evaluate(
            notAfter = earlierInstant,
            now = laterInstant,
            zoneId = madrid,
        )
        assertTrue(alreadyExpired.isExpired)
        assertEquals(0L, alreadyExpired.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.EXPIRED_ONLINE_RENEWAL_CLOSED, alreadyExpired.status)

        // 60 calendar days across fall-back DST (duration is 60d 1h).
        val sept1 = ZonedDateTime.of(2026, 9, 1, 12, 0, 0, 0, madrid).toInstant()
        val oct31 = ZonedDateTime.of(2026, 10, 31, 12, 0, 0, 0, madrid).toInstant()
        val acrossFallBack = FnmtRenewalWindowPolicy.evaluate(notAfter = oct31, now = sept1, zoneId = madrid)
        assertEquals(60L, acrossFallBack.daysRemaining)
        assertEquals(FnmtRenewalWindowStatus.ONLINE_RENEWAL_OPEN, acrossFallBack.status)
    }

    @Test
    fun taxWindowBoundariesForAllFourSeasonalIndicatorsAreApproximateAndExact() {
        assertTrue(SpanishTaxQuarterWindow.entries.all { it.isApproximateIndicator })
        assertTrue(
            FnmtRenewalWindowPolicy.TAX_CAMPAIGN_ADVISORY_DISCLAIMER.contains(
                "not an official statutory",
                ignoreCase = true,
            ),
        )

        // Approximate January campaign indicator: Jan 1..30
        assertEquals(
            SpanishTaxQuarterWindow.Q4_ANNUAL,
            FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 1, 1)),
        )
        assertEquals(
            SpanishTaxQuarterWindow.Q4_ANNUAL,
            FnmtRenewalWindowPolicy.taxWindowForDate(LocalDate.of(2026, 1, 30)),
        )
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
