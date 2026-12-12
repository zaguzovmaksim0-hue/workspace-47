package dev.junta.firmamobile.tietimeline

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class TieDeadlinesTest {
    private val range = date("2025-01-01")..date("2034-12-31")
    private val office = WorkingCalendar.office(range, emptySet(), emptySet())
    private val registry = WorkingCalendar.registry(range, setOf(date("2026-06-10")))
    private val running = ProcessingClock.UNINTERRUPTED
    private val renewed = TieTrigger.EMPLOYEE_RENEWAL_NOTIFIED

    @Test
    fun tieIsOneMonthFromTheApplicableEventNotThirtyDaysOrAnAppointmentConfirmation() {
        val input = date("2026-01-31")
        val local = mutableSetOf(date("2026-03-02"))
        val both = WorkingCalendar.office(range, local, setOf(date("2026-03-03")))
        local.clear()
        val expected = TieRequest(date("2026-02-27"), date("2026-02-28"), date("2026-03-04"))
        val supported = listOf(
            TieTrigger.NON_LUCRATIVE_ENTRY,
            TieTrigger.INITIAL_EMPLOYMENT_SOCIAL_SECURITY_REGISTRATION,
            TieTrigger.INITIAL_SELF_EMPLOYMENT_SOCIAL_SECURITY_REGISTRATION,
            TieTrigger.NON_LUCRATIVE_RENEWAL_NOTIFIED,
            TieTrigger.EMPLOYEE_RENEWAL_NOTIFIED,
            TieTrigger.SELF_EMPLOYED_RENEWAL_NOTIFIED,
            TieTrigger.NATIONAL_LONG_TERM_GRANT_NOTIFIED,
            TieTrigger.EU_LONG_TERM_GRANT_NOTIFIED,
            TieTrigger.POST_STUDY_JOB_SEARCH_GRANT_NOTIFIED,
        )
        supported.forEach { assertEquals(Estimate(expected), TieDeadlines.requestBy(it, input, both)) }
    }

    @Test
    fun thirtyIsACautiousPlanningTargetAndNeverExtendsTheMonth() {
        val january = TieRequest(date("2026-01-30"), date("2026-02-01"), date("2026-02-02"))
        assertEquals(Estimate(january), TieDeadlines.requestBy(renewed, date("2026-01-01"), office))
        val leap = date("2028-02-29")
        val request = TieDeadlines.requestBy(renewed, date("2028-01-31"), office)
        assertEquals(Estimate(TieRequest(leap, leap, leap)), request)
    }

    @Test
    fun anElectronicOrUnconfirmedCalendarCannotProveADayAtAPoliceOffice() {
        val anchor = date("2026-01-31")
        val partial = WorkingCalendar.office(anchor..date("2026-02-28"), emptySet(), emptySet())
        listOf(registry, partial, null).forEach {
            assertEquals(Unknown.CALENDAR_NEEDED, TieDeadlines.requestBy(renewed, anchor, it))
        }
        assertEquals(Unknown.MISSING_DATE, TieDeadlines.requestBy(renewed, null, office))
        assertEquals(Unknown.OUTSIDE_RULESET, TieDeadlines.requestBy(renewed, LocalDate.MAX, office))
        val unknown = TieDeadlines.requestBy(TieTrigger.OTHER_OR_UNCONFIRMED, anchor, office)
        assertEquals(Unknown.UNSUPPORTED_PROCEDURE, unknown)
    }

    @Test
    fun registryEntryStartsAThreeMonthClockNotNinetyDaysAndNotOneDayExtra() {
        val start = date("2026-07-31")
        val closedMonday = WorkingCalendar.office(range, emptySet(), setOf(date("2026-11-02")))
        listOf(
            Procedure.EMPLOYEE_RENEWAL,
            Procedure.SELF_EMPLOYED_RENEWAL,
            Procedure.NON_LUCRATIVE_RENEWAL,
            Procedure.EU_LONG_TERM_APPLICATION,
            Procedure.NATIONAL_LONG_TERM_APPLICATION,
        ).forEach {
            assertEquals(
                Estimate(date("2026-11-03")),
                TieDeadlines.responseBy(it, start, running, closedMonday),
            )
            assertEquals(
                Estimate(date("2026-11-02")),
                TieDeadlines.responseBy(it, start, running, registry),
            )
        }
    }

    @Test
    fun postStudyAndPostResearchUseTwentyWorkingDaysFromTheDayAfterElectronicFiling() {
        val start = date("2026-06-01")
        listOf(Procedure.POST_STUDY_JOB_SEARCH, Procedure.POST_RESEARCH_JOB_SEARCH).forEach {
            assertEquals(Estimate(date("2026-06-30")), TieDeadlines.responseBy(it, start, running, registry))
            assertEquals(Unknown.CALENDAR_NEEDED, TieDeadlines.responseBy(it, start, running, office))
        }
    }

    @Test
    fun responseNeedsEffectiveReceiptAndVerifiedUninterruptedClockAndFullCalendar() {
        val route = Procedure.EMPLOYEE_RENEWAL
        val start = date("2026-06-01")
        listOf(ProcessingClock.SUSPENDED_OR_EXTENDED, ProcessingClock.UNCONFIRMED).forEach {
            assertEquals(Unknown.CLOCK_NEEDS_REVIEW, TieDeadlines.responseBy(route, start, it, office))
        }
        assertEquals(Unknown.MISSING_DATE, TieDeadlines.responseBy(route, null, running, office))
        assertEquals(Unknown.OUTSIDE_RULESET, TieDeadlines.responseBy(route, LocalDate.MIN, running, office))
        assertEquals(Unknown.CALENDAR_NEEDED, TieDeadlines.responseBy(route, start, running, null))
        val short = WorkingCalendar.registry(start..start.plusDays(5), emptySet())
        val study = Procedure.POST_STUDY_JOB_SEARCH
        assertEquals(Unknown.CALENDAR_NEEDED, TieDeadlines.responseBy(study, start, running, short))
        val closed = WorkingCalendar.registry(range, (1L..366L).map { start.plusDays(it) }.toSet())
        assertEquals(Unknown.CALENDAR_NEEDED, TieDeadlines.responseBy(study, start, running, closed))
        listOf(
            Procedure.NATIONAL_LONG_TERM_CARD_RENEWAL,
            Procedure.EU_LONG_TERM_CARD_RENEWAL,
            Procedure.OTHER_OR_UNCONFIRMED,
        ).forEach {
            assertEquals(Unknown.UNSUPPORTED_PROCEDURE, TieDeadlines.responseBy(it, start, running, registry))
        }
    }

    @Test
    fun corruptedBusinessDayQueriesDoNotOverflowOrWalkBeyondCoverage() {
        val limits = LocalDate.MIN..LocalDate.MAX
        val closed = WorkingCalendar.registry(limits, setOf(LocalDate.MIN, LocalDate.MAX))
        assertEquals(null, closed.workingDaysAfter(LocalDate.MAX, 20))
        assertEquals(null, closed.workingDaysAfter(date("2026-06-01"), 0))
        assertEquals(null, closed.onOrBefore(LocalDate.MIN))
        assertEquals(null, closed.onOrAfter(LocalDate.MAX))
        val missingFirstDay = WorkingCalendar.registry(date("2026-06-03")..range.endInclusive, emptySet())
        val route = Procedure.POST_STUDY_JOB_SEARCH
        val response = TieDeadlines.responseBy(route, date("2026-06-01"), running, missingFirstDay)
        assertEquals(Unknown.CALENDAR_NEEDED, response)
    }

    @Test
    fun seededHolidaysCannotCountTwiceOrShiftMonthAnniversaries() {
        val random = Random(0x0721)
        repeat(512) {
            val start = date("2026-01-01").plusDays(random.nextLong(2_500))
            val holidays = List(10) { start.plusDays(random.nextLong(1, 45)) }.toSet()
            val candidateDays = (1L..80L).map(start::plusDays).filter { it.dayOfWeek.value <= 5 && it !in holidays }
            val study = Procedure.POST_STUDY_JOB_SEARCH
            val online = WorkingCalendar.registry(range, holidays)
            assertEquals(Estimate(candidateDays[19]), TieDeadlines.responseBy(study, start, running, online))
            val both = WorkingCalendar.office(range, holidays, holidays)
            val nominal = start.plusMonths(1)
            val plan = candidateDays.last { it <= minOf(start.plusDays(30), nominal) }
            val due = candidateDays.first { it >= nominal }
            assertEquals(Estimate(TieRequest(plan, nominal, due)), TieDeadlines.requestBy(renewed, start, both))
        }
    }

    private fun date(iso: String) = LocalDate.parse(iso)
}
