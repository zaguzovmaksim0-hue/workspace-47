package dev.junta.firmamobile.tietimeline

import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class FilingWindowTest {
    @Test
    fun octoberEndIsNotSixtyOrNinetyDaysForAnEmployee() {
        val expiry = date("2026-10-31")
        val result = ResidenceTimeline.filingWindow(Procedure.EMPLOYEE_RENEWAL, expiry)
        val window = FilingWindow(date("2026-08-31"), expiry, date("2027-01-31"))
        assertEquals(Estimate(window), result)
        assertEquals(WindowPhase.BEFORE_OPENING, window.phase(date("2026-08-30")))
        assertEquals(WindowPhase.BEFORE_EXPIRY, window.phase(date("2026-08-31")))
        assertEquals(WindowPhase.EXPIRY_DAY, window.phase(expiry))
        assertEquals(WindowPhase.LATE_REVIEW, window.phase(date("2026-11-01")))
        assertEquals(WindowPhase.LATE_REVIEW, window.phase(date("2027-01-31")))
        // The stated three months end on a Sunday. Never infer that the office MUST refuse the filing.
        assertEquals(WindowPhase.PAST_NOMINAL_WINDOW, window.phase(date("2027-02-01")))
    }

    @Test
    fun transitionsToJobSearchAreNotOrdinaryRenewals() {
        val expiry = date("2026-10-31")
        listOf(Procedure.POST_STUDY_JOB_SEARCH, Procedure.POST_RESEARCH_JOB_SEARCH).forEach {
            assertEquals(
                Estimate(FilingWindow(date("2026-09-01"), expiry, date("2027-01-29"))),
                ResidenceTimeline.filingWindow(it, expiry),
            )
        }
    }

    @Test
    fun printedCardDateIsNotLossOfLongTermResidenceOrARestrictionOnEarlierAcquisition() {
        listOf(Procedure.NATIONAL_LONG_TERM_CARD_RENEWAL, Procedure.EU_LONG_TERM_CARD_RENEWAL).forEach {
            val expiry = date("2028-04-30")
            assertEquals(
                Estimate(FilingWindow(date("2028-02-29"), expiry, date("2028-07-30"))),
                ResidenceTimeline.filingWindow(it, expiry),
            )
        }
        listOf(Procedure.NATIONAL_LONG_TERM_APPLICATION, Procedure.EU_LONG_TERM_APPLICATION).forEach {
            assertEquals(Unknown.EARLY_APPLICATION_POSSIBLE, ResidenceTimeline.filingWindow(it, date("2026-12-31")))
        }
    }

    @Test
    fun incompleteTransitionalOrSpecialCasesDoNotReceiveAnOrdinaryWindow() {
        val employee = Procedure.EMPLOYEE_RENEWAL
        assertEquals(Unknown.MISSING_DATE, ResidenceTimeline.filingWindow(employee, null))
        assertEquals(Unknown.OUTSIDE_RULESET, ResidenceTimeline.filingWindow(employee, LocalDate.MAX))
        assertEquals(Unknown.OUTSIDE_RULESET, ResidenceTimeline.filingWindow(employee, date("2025-07-19")))
        assertEquals(
            Unknown.UNSUPPORTED_PROCEDURE,
            ResidenceTimeline.filingWindow(Procedure.OTHER_OR_UNCONFIRMED, date("2026-10-01")),
        )
    }

    @Test
    fun seededRenewalsClampEachEndpointIndependentlyAndNeverMovePrintedExpiry() {
        val random = Random(0x7107)
        val renewals = listOf(
            Procedure.NON_LUCRATIVE_RENEWAL,
            Procedure.EMPLOYEE_RENEWAL,
            Procedure.SELF_EMPLOYED_RENEWAL,
            Procedure.NATIONAL_LONG_TERM_CARD_RENEWAL,
            Procedure.EU_LONG_TERM_CARD_RENEWAL,
        )
        repeat(1_024) {
            val month = YearMonth.of(random.nextInt(2026, 2042), random.nextInt(1, 13))
            val expiry = month.atDay(random.nextInt(1, month.lengthOfMonth() + 1))
            fun clamped(m: YearMonth) = m.atDay(minOf(m.lengthOfMonth(), expiry.dayOfMonth))
            val expected = FilingWindow(clamped(month.minusMonths(2)), expiry, clamped(month.plusMonths(3)))
            assertEquals(Estimate(expected), ResidenceTimeline.filingWindow(renewals.random(random), expiry))
            val search = ResidenceTimeline.filingWindow(Procedure.POST_STUDY_JOB_SEARCH, expiry)
            assertEquals(Estimate(FilingWindow(expiry.minusDays(60), expiry, expiry.plusDays(90))), search)
        }
    }

    private fun date(iso: String) = LocalDate.parse(iso)
}
