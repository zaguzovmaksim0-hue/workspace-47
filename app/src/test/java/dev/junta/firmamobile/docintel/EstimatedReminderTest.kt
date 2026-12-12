package dev.junta.firmamobile.docintel

import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EstimatedReminderTest {
    private val value = DeadlineResult.Estimate(
        LocalDate.of(2026, 12, 31),
        ConfirmedTrigger(TermAnchor.NOTIFICATION, LocalDate.of(2026, 12, 29)),
        JuntaCalendar.Counter(AndalusianCity.MALAGA, AndalusianCity.CADIZ),
        TermUnit.CALENDAR_DAYS, 2,
    )

    @Test fun allDayDatesAreFloatingAndExclusiveAndNeverExportCaseOrContactInformation() {
        val stamp = Instant.parse("2026-12-30T11:04:56.456Z")
        val uid = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val titles = ReminderLanguage.entries.map { language ->
            val content = EstimatedReminder.encode(value, language, stamp, uid).toString(Charsets.UTF_8)
            assertTrue(content.startsWith("BEGIN:VCALENDAR\r\n"))
            assertTrue(content.endsWith("END:VCALENDAR\r\n"))
            assertFalse(content.replace("\r\n", "").contains('\n'))
            val lines = content.split("\r\n")
            assertTrue(lines.all { it.toByteArray().size <= 75 })
            assertTrue("DTSTART;VALUE=DATE:20261231" in lines)
            assertTrue("DTEND;VALUE=DATE:20270101" in lines)
            assertTrue("DTSTAMP:20261230T110456Z" in lines)
            assertTrue("STATUS:TENTATIVE" in lines)
            assertTrue("CLASS:PRIVATE" in lines)
            assertEquals(1, lines.count { it.startsWith("UID:$uid") })
            assertTrue(listOf("MALAGA", "CADIZ", "20261229", "LOCATION", "DESCRIPTION", "URL", "ATTENDEE",
                "VALARM", "ATTACH", "ORGANIZER").none { content.contains(it, ignoreCase = true) })
            lines.single { it.startsWith("SUMMARY:") }
        }
        assertEquals(ReminderLanguage.entries.size, titles.distinct().size)
    }

    @Test fun separateExportsDoNotShareAnIdentifier() {
        fun id() = EstimatedReminder.encode(value, ReminderLanguage.ES).toString(Charsets.UTF_8)
            .lineSequence().single { it.startsWith("UID:") }
        assertFalse(id() == id())
    }
}
