package dev.junta.firmamobile.docintel

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Closed vocabulary, never a user string, procedure name, identifier, filename or copied PDF text. */
internal enum class ReminderLanguage(val summary: String) {
    ES("Plazo estimado: comprueba la fecha"),
    EN("Estimated deadline: check the date"),
    CA("Termini estimat: comprova la data"),
    EU("Epe orientagarria: egiaztatu data"),
    GL("Prazo estimado: comproba a data"),
}

/** RFC 5545 §§3.1 and 3.6.1. Pure bytes only; no implicit insertion, alert, attachment or remote action. */
internal object EstimatedReminder {
    private val stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

    fun encode(
        estimate: DeadlineResult.Estimate,
        language: ReminderLanguage,
        timestamp: Instant = Instant.now(),
        uid: UUID = UUID.randomUUID(),
    ): ByteArray {
        val date = estimate.date
        val lines = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Firma Mobile//Estimated deadline//EN",
            "BEGIN:VEVENT",
            "UID:$uid@firmamobile.invalid",
            "DTSTAMP:${stamp.format(timestamp)}",
            "DTSTART;VALUE=DATE:${date.format(DateTimeFormatter.BASIC_ISO_DATE)}",
            "DTEND;VALUE=DATE:${date.plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE)}",
            "SUMMARY:${language.summary}",
            "STATUS:TENTATIVE",
            "TRANSP:TRANSPARENT",
            "CLASS:PRIVATE",
            "END:VEVENT",
            "END:VCALENDAR",
        )
        return lines.joinToString(separator = "\r\n", postfix = "\r\n").toByteArray(Charsets.UTF_8)
    }
}
