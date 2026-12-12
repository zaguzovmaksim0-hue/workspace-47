package dev.junta.firmamobile.aeatcalendar

import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT)
    .withZone(ZoneOffset.UTC)
    .format(AeatCalendar2026.revisedAt)

/**
 * Explicit, in-memory RFC 5545 export only. No METHOD, attendees, alarms, subscriptions or personal
 * identifiers. The mandatory UID names a public deadline, not a person, device or export operation.
 * DATE values are floating civil days; DTSTAMP is the UTC dataset revision, not the device clock.
 */
internal fun AeatCalendar.toIcs(): ByteArray {
    check(deadlines.isNotEmpty()) { "No deadlines to export" }
    return buildString {
        line("BEGIN:VCALENDAR")
        line("VERSION:2.0")
        line("PRODID:-//Firma Mobile//Calendario fiscal ${AeatCalendar2026.YEAR}//ES")
        deadlines.forEach { event(it) }
        line("END:VCALENDAR")
    }.toByteArray(Charsets.UTF_8)
}

private fun StringBuilder.event(due: AeatDeadline) {
    val day = DateTimeFormatter.BASIC_ISO_DATE
    val key = "${due.schedule.form}-${due.schedule.frequency}-${due.periodEnd}-${due.closing}"
    line("BEGIN:VEVENT")
    line("UID:aeat-$key@firmamobile.invalid")
    line("DTSTAMP:$stamp")
    line("DTSTART;VALUE=DATE:${day.format(due.date)}")
    line("DTEND;VALUE=DATE:${day.format(due.date.plusDays(1))}")
    line("TRANSP:TRANSPARENT")
    line("CLASS:PRIVATE")
    line("SUMMARY:" + IcsText.escape(due.summary()))
    line("DESCRIPTION:" + IcsText.escape(due.description()))
    line("END:VEVENT")
}

private fun AeatDeadline.summary(): String {
    val model = if (schedule == AeatSchedule.RENTA_100) "Renta 100" else "Modelo ${schedule.form}"
    val action = when (closing) {
        AeatClosing.FILING -> "fin del plazo general de presentación"
        AeatClosing.DIRECT_DEBIT -> if (schedule == AeatSchedule.RENTA_100) {
            "fin para domiciliar el total o el primer plazo"
        } else {
            "fin para domiciliar"
        }
        AeatClosing.RENTA_SECOND_ONLY -> "fin para domiciliar solo el segundo plazo"
    }
    return "AEAT · $model · $periodLabel: $action"
}

private fun AeatDeadline.description(): String {
    val campaign = if (schedule == AeatSchedule.RENTA_100) {
        val date = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT).format(AeatCalendar2026.rentaOnlineStart)
        "Renta por Internet desde el $date. "
    } else {
        ""
    }
    val detail = when {
        !schedule.acceptsDebit -> "Declaración informativa o resumen anual."
        closing == AeatClosing.FILING -> "Para domiciliar, el plazo puede terminar antes."
        else -> "Plazo para presentar con domiciliación; no es la fecha de cargo."
    }
    return "Calendario estatal AEAT ${AeatCalendar2026.YEAR}, versión ${AeatCalendar2026.VERSION}. " +
        "Comprueba si te corresponde y revisa los festivos locales o autonómicos.\n$campaign$detail"
}

private fun StringBuilder.line(value: String) {
    append(IcsText.fold(value)).append("\r\n")
}

/** TEXT escaping (§3.3.11) must precede content-line folding (§3.1). */
internal object IcsText {
    private const val MAX_OCTETS = 75
    private const val UTF8_MASK = 0xC0
    private const val UTF8_CONTINUATION = 0x80

    fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace(";", "\\;")
        .replace(",", "\\,")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace("\n", "\\n")

    fun fold(line: String): String = buildString {
        require('\r' !in line && '\n' !in line)
        val bytes = line.toByteArray(Charsets.UTF_8)
        var start = 0
        var room = MAX_OCTETS
        while (bytes.size - start > room) {
            var end = start + room
            while ((bytes[end].toInt() and UTF8_MASK) == UTF8_CONTINUATION) end--
            append(String(bytes, start, end - start, Charsets.UTF_8))
            append("\r\n ")
            start = end
            room = MAX_OCTETS - 1
        }
        append(String(bytes, start, bytes.size - start, Charsets.UTF_8))
    }
}
