package dev.junta.firmamobile.recursos

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** RFC 5545 text only. Caller supplies a random event UUID, never a person or case identifier. */
internal object AppealCalendarExport {
    private const val FIRST_YEAR = 1
    private const val LAST_YEAR = 9999
    private val validInstants = Instant.parse("0001-01-01T00:00:00Z")..Instant.parse("9999-12-31T23:59:59.999999999Z")
    private val timestamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)
    private const val WEEK_AHEAD = 7
    private const val THREE_DAYS_AHEAD = 3
    private val remindersBefore = listOf(WEEK_AHEAD, THREE_DAYS_AHEAD, 1)

    fun render(
        result: AppealResult,
        createdAt: Instant,
        uid: UUID,
        reminders: Boolean = true,
    ): String? {
        if (result !is AppealResult.Estimate || createdAt !in validInstants ||
            result.due.year !in FIRST_YEAR until LAST_YEAR
        ) {
            return null
        }
        val lines = buildList {
            add("BEGIN:VCALENDAR")
            add("VERSION:2.0")
            add("PRODID:-//Firma Mobile//Recursos//ES")
            add("BEGIN:VEVENT")
            add("UID:$uid")
            add("DTSTAMP:${timestamp.format(createdAt)}")
            add("DTSTART;VALUE=DATE:${result.due.format(DateTimeFormatter.BASIC_ISO_DATE)}")
            add("DTEND;VALUE=DATE:${result.due.plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE)}")
            add("CLASS:PRIVATE")
            add("TRANSP:TRANSPARENT")
            add("SUMMARY:Fecha orientativa · ${result.route.title()}")
            add("DESCRIPTION:Comprueba el plazo en la notificación y el calendario.")
            if (reminders) remindersBefore.forEach { addAlarm(it) }
            add("END:VEVENT")
            add("END:VCALENDAR")
        }
        return lines.joinToString(separator = "\r\n", postfix = "\r\n")
    }

    private fun MutableList<String>.addAlarm(days: Int) {
        add("BEGIN:VALARM")
        add("ACTION:DISPLAY")
        add("TRIGGER:-P${days}D")
        add("DESCRIPTION:Revisa el plazo orientativo del recurso.")
        add("END:VALARM")
    }

    private fun AppealRoute.title(): String = when (this) {
        AppealRoute.ALZADA -> "Recurso de alzada"
        AppealRoute.REPOSICION -> "Recurso de reposición"
        AppealRoute.EXTRAORDINARY_REVIEW -> "Recurso extraordinario de revisión"
        AppealRoute.CONTENCIOSO -> "Recurso contencioso-administrativo"
    }
}
