package dev.junta.firmamobile.recursos

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppealCalendarExportTest {
    private val uid = UUID(34, 1)
    private val createdAt = Instant.parse("2026-08-02T23:58:01.714Z")
    private val appeal = Appeal(
        AppealRoute.CONTENCIOSO,
        ActStage.ALZADA_DECIDED,
        AppealTrigger.EXPRESS_NOTICE,
        LocalDate.of(2026, 8, 2),
        Procedure.STANDARD_CONFIRMED,
    )
    private val coverage = LocalDate.of(2023, 1, 1)..LocalDate.of(2040, 12, 31)

    @Test
    fun renderPrivateAllDayEstimateOnAdjustedDateWithThreeIndependentReminders() {
        val court = FilingCalendar.court(coverage, setOf(LocalDate.of(2026, 11, 2)))
        val result = AppealDeadlines.calculate(appeal, court)
        val text = requireNotNull(AppealCalendarExport.render(result, createdAt, uid))
        val lines = text.split("\r\n")
        assertTrue(text.startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n"))
        assertTrue(text.endsWith("END:VEVENT\r\nEND:VCALENDAR\r\n"))
        assertTrue("UID:$uid" in lines)
        assertTrue("DTSTAMP:20260802T235801Z" in lines)
        assertTrue("DTSTART;VALUE=DATE:20261103" in lines)
        assertTrue("DTEND;VALUE=DATE:20261104" in lines)
        assertTrue("CLASS:PRIVATE" in lines)
        assertTrue(lines.single { it.startsWith("SUMMARY:") }.contains("orientativ"))
        assertEquals(3, lines.count { it == "BEGIN:VALARM" })
        assertEquals(3, lines.count { it == "END:VALARM" })
        assertEquals(3, lines.count { it == "ACTION:DISPLAY" })
        assertEquals(listOf("TRIGGER:-P7D", "TRIGGER:-P3D", "TRIGGER:-P1D"), lines.filter { it.startsWith("TRIGGER") })
    }

    @Test
    fun noCalendarForUncertainOrOpenEndedOutcomesOrInvalidTimestamps() {
        val outcomes = listOf(
            AppealDeadlines.calculate(appeal, null),
            AppealResult.OpenFrom(coverage.start),
            AppealResult.Review(ReviewReason.JUDICIAL_SILENCE),
        )
        for (result in outcomes) assertNull(AppealCalendarExport.render(result, createdAt, uid))
        val estimate = AppealDeadlines.calculate(appeal, FilingCalendar.court(coverage, emptySet()))
        for (stamp in listOf(Instant.MIN, Instant.MAX)) {
            assertNull(AppealCalendarExport.render(estimate, stamp, uid))
        }
    }

    @Test
    fun seededExportsStayBoundedAcrossRoutesAndLeapYearsWithoutAlarmsWhenDisabled() {
        val rng = Random(341)
        repeat(400) {
            val date = coverage.start.plusDays(rng.nextLong(4_900))
            val route = AppealRoute.entries.random(rng)
            val event = appeal.copy(route = route, date = date)
            val request = when (route) {
                AppealRoute.CONTENCIOSO -> event
                AppealRoute.ALZADA -> event.copy(stage = ActStage.OPEN_ADMINISTRATIVE_ROUTE)
                AppealRoute.REPOSICION -> event.copy(stage = ActStage.ENDS_ADMINISTRATIVE_ROUTE)
                AppealRoute.EXTRAORDINARY_REVIEW ->
                    event.copy(stage = ActStage.FIRM_ACT, trigger = AppealTrigger.FACT_ERROR_NOTICE)
            }
            val calendar = if (route == AppealRoute.CONTENCIOSO) FilingCalendar.court(coverage, emptySet())
            else FilingCalendar.registry(coverage, emptySet())
            val result = AppealDeadlines.calculate(request, calendar) as AppealResult.Estimate
            val due = result.due
            val text = requireNotNull(AppealCalendarExport.render(result, createdAt, uid, reminders = false))
            assertFalse(text.contains("VALARM"))
            val lines = text.split("\r\n")
            assertTrue(lines.all { it.toByteArray().size <= 75 && '\n' !in it && '\r' !in it })
            assertTrue("DTSTART;VALUE=DATE:${due.format(DateTimeFormatter.BASIC_ISO_DATE)}" in lines)
            assertTrue("DTEND;VALUE=DATE:${due.plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE)}" in lines)
        }
    }
}
