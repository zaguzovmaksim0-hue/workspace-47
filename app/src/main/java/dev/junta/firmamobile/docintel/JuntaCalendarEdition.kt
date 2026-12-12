package dev.junta.firmamobile.docintel

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Administrative, not merely labour, calendar. Reviewed 2026-12-12.
 * Law: https://www.boe.es/buscar/act.php?id=BOE-A-2015-10565#a30 (arts. 30.2–7 and 31.3).
 * Junta: https://www.juntadeandalucia.es/boja/2025/187/26 and /boja/2026/184/62, sections 1, 2 and 4.
 * Local: https://www.juntadeandalucia.es/boja/2025/197/28 and /boja/2026/210/25.html.
 * BOJA 2026/32/52 changes Guarromán only. Never borrow these dates for other offices or years.
 */
internal object JuntaCalendarEdition {
    const val VERSION = "BOE-A-2015-10565:30,31.3;BOJA:2025/187/26,197/28;2026/32/52,184/62,210/25"
    private const val FIRST_YEAR = 2026
    private const val LAST_YEAR = 2027

    private val region = days(
        "01-01 01-06 02-28 04-02 04-03 05-01 08-15 10-12 11-02 12-07 12-08 12-25",
        "01-01 01-06 03-01 03-25 03-26 05-01 08-16 10-12 11-01 12-06 12-08 12-25",
    )
    private val cities = mapOf(
        AndalusianCity.CADIZ to days("02-16 10-07", "02-08 10-07"),
        AndalusianCity.JEREZ_DE_LA_FRONTERA to days("05-11 09-24", "04-26 09-24"),
        AndalusianCity.MALAGA to days("08-19 09-08", "08-19 09-08"),
        AndalusianCity.SEVILLA to days("04-22 06-04", "04-14 05-27"),
    )

    fun covers(date: LocalDate): Boolean = date.year in FIRST_YEAR..LAST_YEAR

    fun isWorking(date: LocalDate, calendar: JuntaCalendar): Boolean {
        require(covers(date))
        val ordinary = date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY && date !in region
        return ordinary && when (calendar) {
            JuntaCalendar.SingleElectronicRegistry -> true
            is JuntaCalendar.Counter ->
                date !in cities.getValue(calendar.residence) && date !in cities.getValue(calendar.authority)
        }
    }

    private fun days(first: String, last: String): Set<LocalDate> =
        first.split(" ").map { LocalDate.parse("$FIRST_YEAR-$it") }.toSet() +
            last.split(" ").map { LocalDate.parse("$LAST_YEAR-$it") }
}
