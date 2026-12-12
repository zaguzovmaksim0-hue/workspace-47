package dev.junta.firmamobile.silencio

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal fun date(day: String): LocalDate = LocalDate.parse(day)

// Synthetic calendar: weekends and exactly the non-working dates specified per test.
internal fun calendar(vararg closed: String): SilenceCalendar = SilenceCalendar(
    date("2024-01-01"),
    date("2030-12-31"),
    closed.map(::date).toSet(),
)

internal fun ordinary(day: String = "2026-01-31") = SilenceFile(
    SilenceRule.CHECKED_ORDINARY,
    StartEvidence.RegistryEntry(date(day)),
    ResolutionTerm.NoSpecificTerm,
    VerifiedTimeline(),
    NoticeCheck.NoneAfterReview,
)

internal fun SilenceFile.estimate(
    asOf: String = "2026-12-01",
    dates: SilenceCalendar? = calendar(),
): SilenceEstimate = assessSilence(this, date(asOf), dates)

internal fun SilenceEstimate.issue(): ReviewIssue = (this as SilenceEstimate.Review).issue

internal class SilenceReviewTest {
    @Test
    fun endOfMonthIsNotNinetyDaysAndTheFinalDayIsNotOver() {
        val item = ordinary()
        val due = date("2026-04-30")
        assertEquals(SilenceEstimate.Pending(due), item.estimate("2026-04-30"))
        val possible = item.estimate("2026-05-01") as SilenceEstimate.Possible
        assertEquals(due, possible.due)
        assertEquals(SilenceEffect.POSITIVE, possible.effect)
    }

    @Test
    fun noAutomaticAssumptionsForUnconfirmedFacts() {
        val item = ordinary()
        assertEquals(ReviewIssue.MISSING_TERM, item.copy(term = ResolutionTerm.Unchecked).estimate().issue())
        assertEquals(ReviewIssue.MISSING_TIMELINE, item.copy(timeline = null).estimate().issue())
        assertEquals(ReviewIssue.MISSING_START, item.copy(start = null).estimate().issue())
        assertEquals(ReviewIssue.MISSING_CALENDAR, item.estimate(dates = null).issue())
        assertEquals(ReviewIssue.UNSUPPORTED, item.copy(rule = SilenceRule.UNVERIFIED).estimate().issue())
        assertEquals(ReviewIssue.UNVERIFIED_NOTICE, item.copy(notice = NoticeCheck.Unchecked).estimate().issue())
    }

    @Test
    fun certificateCountsFifteenWorkingDaysFromEachDistinctTrigger() {
        val dates = calendar("2026-05-01", "2026-05-04")
        val item = ordinary().copy(certificateEntry = date("2026-05-11"))
        val result = item.estimate("2026-05-27", dates) as SilenceEstimate.Possible
        val windows = checkNotNull(result.certificates)
        assertEquals(date("2026-05-25"), windows.automatic)
        assertEquals(date("2026-06-01"), windows.requested)
        val noRequest = ordinary().estimate("2026-05-25", dates) as SilenceEstimate.Possible
        assertNull(noRequest.certificates?.requested)
    }
}
