package dev.junta.firmamobile.aeatcalendar

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AeatIcsTest {
    private val start = LocalDate.of(2026, 1, 1)
    private val end = LocalDate.of(2026, 12, 31)
    private val scope = AeatScope.AEAT_GENERAL

    @Test
    fun allDayDatesHaveExclusiveEndsAndStablePublicEventKeys() {
        // No default time zone participates in date formatting; the fixture runs in three zones.
        val plans = linkedSetOf(
            AeatSelection(AeatSchedule.M349_MONTHLY),
            AeatSelection(AeatSchedule.M303_MONTHLY, AeatDebit.STANDARD),
            AeatSelection(AeatSchedule.M115_QUARTERLY),
            AeatSelection(AeatSchedule.RENTA_100, AeatDebit.RENTA_SECOND_ONLY),
        )
        val calendar = AeatCalendar(scope, plans, start, end)
        val bytes = calendar.toIcs()
        assertArrayEquals(bytes, AeatCalendar(scope, plans.reversed().toSet(), start, end).toIcs())
        plans.clear()
        assertArrayEquals(bytes, calendar.toIcs())
        val wire = bytes.decodeToString(throwOnInvalidSequence = true)
        assertTrue(wire.startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:"))
        assertTrue(wire.endsWith("END:VCALENDAR\r\n"))
        assertFalse(wire.replace("\r\n", "").any { it == '\r' || it == '\n' })
        assertTrue(wire.split("\r\n").all { it.toByteArray().size <= 75 })
        assertTrue(wire.contains("\r\n "))
        val events = parseEvents(wire)
        assertEquals(42, events.size)
        assertEquals(events.size, events.map { it.getValue("UID") }.toSet().size)
        val format = DateTimeFormatter.BASIC_ISO_DATE
        events.zip(calendar.deadlines).forEach { (fields, due) ->
            assertEquals(
                setOf("UID", "DTSTAMP", "DTSTART;VALUE=DATE", "DTEND;VALUE=DATE", "SUMMARY",
                    "DESCRIPTION", "TRANSP", "CLASS"),
                fields.keys,
            )
            assertEquals("20261212T110000Z", fields["DTSTAMP"])
            assertEquals(format.format(due.date), fields["DTSTART;VALUE=DATE"])
            assertEquals(format.format(due.date.plusDays(1)), fields["DTEND;VALUE=DATE"])
            assertEquals("TRANSPARENT", fields["TRANSP"])
            assertEquals("PRIVATE", fields["CLASS"])
            assertTrue(fields.getValue("SUMMARY").contains(due.schedule.form))
            assertTrue(fields.getValue("SUMMARY").contains(due.periodLabel))
            assertTrue(fields.getValue("DESCRIPTION").contains("festivos"))
        }
        val sept = events.filter { it["DTSTART;VALUE=DATE"] == "20260921" }
        assertEquals(2, sept.size)
        assertTrue(sept.first().getValue("SUMMARY").contains("2026-07"))
        assertTrue(sept.last().getValue("SUMMARY").contains("2026-08"))
        val twice = events.filter { it["DTSTART;VALUE=DATE"] == "20260630" && "100" in it.getValue("SUMMARY") }
        assertEquals(2, twice.size)
        assertTrue(twice.any { "solo el segundo plazo" in it.getValue("SUMMARY") })
        assertTrue(twice.any { "presentación" in it.getValue("SUMMARY") })
    }

    @Test
    fun overlappingExportsKeepKeysWhileMonthlyAndQuarterlyRemainDistinct() {
        val day = LocalDate.of(2026, 1, 30)
        fun first(schedule: AeatSchedule, full: Boolean) = parseEvents(
            AeatCalendar(scope, setOf(AeatSelection(schedule)), if (full) start else day, if (full) end else day)
                .toIcs().decodeToString(),
        ).first().getValue("UID")
        assertEquals(first(AeatSchedule.M303_MONTHLY, true), first(AeatSchedule.M303_MONTHLY, false))
        assertFalse(first(AeatSchedule.M303_MONTHLY, false) == first(AeatSchedule.M303_QUARTERLY, false))
    }

    @Test
    fun aFilingWithDebitIsNotDescribedAsAChargeAndAnEmptyIntervalCannotProduceAnInvalidFile() {
        val plans = setOf(AeatSelection(AeatSchedule.RENTA_100, AeatDebit.STANDARD))
        val debit = LocalDate.of(2026, 6, 25)
        val fields = parseEvents(AeatCalendar(scope, plans, debit, debit).toIcs().decodeToString()).single()
        assertTrue(fields.getValue("SUMMARY").contains("domiciliar"))
        assertTrue(fields.getValue("DESCRIPTION").contains("no es la fecha de cargo"))
        assertThrows(IllegalStateException::class.java) { AeatCalendar(scope, plans, start, start).toIcs() }
    }

    @Test
    fun informationReturnsNeverSuggestPaymentAndRentaIdentifiesTheOnlineCampaign() {
        val info = listOf(AeatSchedule.M349_MONTHLY, AeatSchedule.M390, AeatSchedule.M180, AeatSchedule.M190)
        val events = AeatCalendar(scope, info.map { AeatSelection(it) }.toSet(), start, end)
        val wire = events.toIcs().decodeToString()
        assertFalse(wire.contains("domicili", ignoreCase = true))
        val renta = AeatCalendar(scope, setOf(AeatSelection(AeatSchedule.RENTA_100)), start, end)
        val description = parseEvents(renta.toIcs().decodeToString()).single().getValue("DESCRIPTION")
        assertTrue(description.contains("08/04/2026"))
        assertTrue(description.contains("Internet"))
    }

    @Test
    fun textEscapesDelimitersAndNewlinesBeforeFoldingWithoutAllowingPropertyInjection() {
        val hostile = "a\\b,c;d:e\r\nEND:VEVENT\nX-TEST:1\re"
        assertEquals("a\\\\b\\,c\\;d:e\\nEND:VEVENT\\nX-TEST:1\\ne", IcsText.escape(hostile))
        assertThrows(IllegalArgumentException::class.java) { IcsText.fold(hostile) }
        assertThrows(IllegalArgumentException::class.java) { IcsText.fold("a\rb") }
        assertThrows(IllegalArgumentException::class.java) { IcsText.fold("a\nb") }
    }

    @Test
    fun foldingCountsUtf8OctetsAndContinuationSpaceNotUtf16CodeUnits() {
        val random = Random(5545)
        val tokens = listOf("x", " ", "ñ", "€", "📅", "а", "e\u0301", "𐍈", "\\,", "\\;")
        assertEquals("a".repeat(75), IcsText.fold("a".repeat(75)))
        assertEquals("a".repeat(74) + "\r\n ñ", IcsText.fold("a".repeat(74) + "ñ"))
        repeat(768) {
            val source = buildString {
                append("DESCRIPTION:")
                repeat(random.nextInt(400)) { append(tokens.random(random)) }
            }
            val wire = IcsText.fold(source)
            assertEquals(source, wire.replace("\r\n ", ""))
            val lines = wire.split("\r\n")
            assertTrue(lines.drop(1).all { it.startsWith(" ") })
            for (line in lines) {
                assertTrue(line.toByteArray().size in 1..75)
                assertEquals(line, line.toByteArray().decodeToString(throwOnInvalidSequence = true))
            }
        }
    }

    // Independent reader: reject duplicate properties and unrecognized lines in each VEVENT.
    private fun parseEvents(wire: String): List<Map<String, String>> = wire.replace("\r\n ", "")
        .split("BEGIN:VEVENT\r\n").drop(1).map { block ->
            assertTrue(block.contains("\r\nEND:VEVENT\r\n"))
            val fields = block.substringBefore("\r\nEND:VEVENT\r\n").split("\r\n")
            assertTrue(fields.all { ':' in it })
            val result = fields.associate { it.substringBefore(':') to it.substringAfter(':') }
            assertEquals(fields.size, result.size)
            result
        }
}
