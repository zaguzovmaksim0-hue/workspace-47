package dev.junta.firmamobile.alquilerlau

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RenewalsTest {
    @Test fun defaultTermAndPartyNoticeDeadlinesStartFromAvailability() {
        val lease = home("2024-01-01", null).copy(availableOn = day("2024-03-31"))
        val timeline = requireNotNull(lease.renewals())
        assertEquals(day("2029-03-31"), timeline.minimumUntil)
        assertEquals(day("2029-03-31"), timeline.ordinaryExpiry)
        assertEquals(day("2032-03-31"), timeline.latestTacitExpiry)
        assertEquals(8, timeline.notices.size)
        assertEquals(
            Notice(day("2025-03-31"), Phase.MANDATORY, day("2025-03-01"), null),
            timeline.notices.first(),
        )
        assertEquals(
            Notice(day("2029-03-31"), Phase.ORDINARY_END, day("2029-01-31"), day("2028-11-30")),
            timeline.notices[4],
        )
        assertEquals(
            Notice(day("2030-03-31"), Phase.TACIT, day("2030-02-28"), null),
            timeline.notices[5],
        )
    }

    @Test fun longOriginalTermAndWholeAnnualRenewalsAreNotSilentlyShortened() {
        val company = requireNotNull(home(months = 18, landlord = Landlord.COMPANY).renewals())
        assertEquals(day("2031-01-01"), company.minimumUntil)
        assertEquals(day("2031-07-01"), company.ordinaryExpiry)
        assertEquals(day("2034-07-01"), company.latestTacitExpiry)
        val longer = requireNotNull(home(months = 96).renewals())
        assertEquals(day("2032-01-01"), longer.ordinaryExpiry)
        assertEquals(4, longer.notices.size)
        assertEquals(Phase.ORDINARY_END, longer.notices.first().phase)
    }

    @Test fun leapDayAnniversariesRecoverAfterShorterMonths() {
        val lease = home("2024-02-29").copy(availableOn = day("2024-02-01"))
        val timeline = requireNotNull(lease.renewals())
        assertEquals(day("2025-02-28"), timeline.notices.first().expiresOn)
        assertEquals(day("2028-02-29"), timeline.notices[3].expiresOn)
        assertEquals(day("2032-02-29"), timeline.latestTacitExpiry)
    }

    @Test fun sixMonthsAndThirtyDaysAreIndependentAndNoticeMayPrecedeSixMonths() {
        val lease = home()
        val valid = lease.withdrawal(request("2024-07-01", "2024-06-01"))
        assertEquals(ExitStatus.MEETS_CONDITIONS, valid.status)
        assertEquals(day("2024-07-01"), valid.earliestExit)
        assertEquals(day("2024-06-01"), valid.noticeBy)
        assertEquals(BigDecimal("450.00"), valid.estimatedCompensation)
        val tooEarly = lease.withdrawal(request("2024-06-30", "2024-05-01"))
        assertEquals(ExitStatus.BEFORE_MINIMUM, tooEarly.status)
        assertNull(tooEarly.estimatedCompensation)
        val late = lease.withdrawal(request("2024-07-01", "2024-06-02"))
        assertEquals(ExitStatus.SHORT_NOTICE, late.status)
        assertNull(late.estimatedCompensation)
        assertEquals(day("2024-07-02"), late.earliestExit)
    }

    @Test fun standardClauseUsesCurrentRentAndOnlyUnservedActiveTerm() {
        val early = request("2024-07-01", "2024-06-01").copy(currentRent = BigDecimal("950.01"))
        assertEquals(BigDecimal("475.01"), home().withdrawal(early).estimatedCompensation)
        assertEquals(BigDecimal("1425.02"), home(months = 24).withdrawal(early).estimatedCompensation)
        assertEquals(BigDecimal("0.00"), home().withdrawal(early.copy(standardClause = false)).estimatedCompensation)
        val renewed = request("2025-10-01", "2025-08-01")
        assertEquals(BigDecimal("225.00"), home().withdrawal(renewed).estimatedCompensation)
        val boundary = home().withdrawal(request("2025-01-01", "2024-11-01"))
        assertEquals(ExitStatus.NON_RENEWAL, boundary.status)
        assertNull(boundary.estimatedCompensation)
    }

    @Test fun partialContractMonthUsesActualDaysAndRoundsOnlyOnce() {
        val lease = home("2024-01-31")
        val partial = lease.withdrawal(request("2025-01-16", "2024-12-01"))
        assertEquals(BigDecimal("36.29"), partial.estimatedCompensation)
        val leapMonth = home("2023-08-31", 7).withdrawal(request("2024-02-29", "2024-01-01"))
        assertEquals(BigDecimal("75.00"), leapMonth.estimatedCompensation)
    }

    @Test fun reformRemovesCompensationAndShortensNoticeForVerifiedTemporaryHousing() {
        val regular = home("2026-10-08")
        val exit = regular.withdrawal(request("2027-04-08", "2027-03-09"))
        assertEquals(BigDecimal("0.00"), exit.estimatedCompensation)
        assertTrue(exit.clauseDisplaced)
        val temp = regular.copy(use = Use.TEMPORARY_HOME)
        val short = temp.withdrawal(request("2026-11-08", "2026-10-30"))
        assertEquals(ExitStatus.SHORT_NOTICE, short.status)
        val qualified = temp.withdrawal(request("2026-11-08", "2026-10-29"))
        assertEquals(day("2026-11-08"), qualified.earliestExit)
        assertEquals(BigDecimal("0.00"), qualified.estimatedCompensation)
        assertEquals(ExitStatus.REVIEW, temp.copy(use = Use.NON_RESIDENTIAL).withdrawal(
            request("2026-11-08", "2026-10-29"),
        ).status)
    }

    @Test fun noProjectionOfEarlyExitBeyondKnownScheduleOrForInvalidDates() {
        assertEquals(ExitStatus.REVIEW, home().withdrawal(request("2033-01-01", "2032-11-01")).status)
        assertThrows(IllegalArgumentException::class.java) {
            home().withdrawal(request("2024-07-01", "2023-11-01"))
        }
        assertThrows(IllegalArgumentException::class.java) { request("2024-06-30", "2024-07-01") }
        assertThrows(IllegalArgumentException::class.java) {
            request("2024-07-01", "2024-06-01").copy(currentRent = BigDecimal("-1"))
        }
    }

    @Test fun seededSchedulesAreOrderedWithNoShortenedInitialTermsOrExtraTacitYears() {
        val random = Random(5611)
        repeat(400) {
            val first = LocalDate.of(2020, 1, 1).plusDays(random.nextLong(1_800))
            val length = random.nextInt(1, 125)
            val who = if (random.nextBoolean()) Landlord.COMPANY else Landlord.PERSON
            val lease = home(months = length, landlord = who).copy(signedOn = first)
            val timeline = requireNotNull(lease.renewals())
            assertEquals(first.plusMonths(length.toLong()), timeline.notices.first().expiresOn)
            assertTrue(timeline.notices.zipWithNext().all { (left, right) -> left.expiresOn < right.expiresOn })
            assertTrue(timeline.ordinaryExpiry >= timeline.minimumUntil)
            assertEquals(3, timeline.notices.count { it.phase == Phase.TACIT })
            assertEquals(1, timeline.notices.count { it.landlordBy != null })
            timeline.notices.filter { it.phase == Phase.MANDATORY }.forEach {
                assertEquals(30L, ChronoUnit.DAYS.between(it.tenantBy, it.expiresOn))
                assertTrue(it.expiresOn < timeline.minimumUntil)
            }
        }
    }

    private fun request(exit: String, notice: String) =
        Withdrawal(day(exit), day(notice), BigDecimal("900.00"), standardClause = true)

    @Test fun seededCompensationUsesActualUnservedMonthsNotMinimumRenewalYears() {
        val random = Random(5612)
        repeat(200) {
            val length = random.nextInt(7, 100)
            val afterMonths = random.nextInt(6, length)
            val lease = home("2024-01-31", length)
            val leaving = lease.startsOn.plusMonths(afterMonths.toLong())
            val rentCents = random.nextLong(100, 300_000)
            val request = Withdrawal(leaving, leaving.minusDays(30), BigDecimal.valueOf(rentCents, 2), true)
            val cents = (rentCents * (length - afterMonths) + 6) / 12
            assertEquals(BigDecimal.valueOf(cents, 2), lease.withdrawal(request).estimatedCompensation)
        }
    }
}
