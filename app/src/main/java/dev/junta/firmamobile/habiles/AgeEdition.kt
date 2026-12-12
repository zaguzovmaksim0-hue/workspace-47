package dev.junta.firmamobile.habiles

import java.time.LocalDate

/**
 * AGE and its public bodies, point Segundo a–b and annexes, checked 2026-12-12.
 * https://www.boe.es/buscar/doc.php?id=BOE-A-2025-23702
 * https://www.boe.es/buscar/doc.php?id=BOE-A-2026-23826
 * Municipal calendars (Segundo c) must come from the applicable local publication.
 * Holy Week dates are per edition, not a recurrence extrapolated to undocumented years.
 */
enum class AgeEdition(
    val firstDay: LocalDate,
    val publishedOn: LocalDate,
    val boeId: String,
    nationalDates: String,
    regionalDates: Map<String, String>,
) {
    AGE_2026(
        LocalDate.parse("2026-01-01"),
        LocalDate.parse("2025-11-24"),
        "BOE-A-2025-23702",
        "01-01 01-06 04-03 05-01 10-12 12-08 12-25",
        mapOf(
            "03-02" to "IB",
            "03-19" to "GA MC PV NC VC",
            "03-20" to "ML",
            "04-02" to "AN AR AS IB CN CB CM EX GA MC PV RI CL MD NC CE ML",
            "04-06" to "IB CM CT PV RI NC VC",
            "04-23" to "AR CL",
            "05-27" to "CE ML",
            "06-04" to "CM",
            "06-09" to "RI MC",
            "06-24" to "CT GA VC",
            "07-28" to "CB",
            "08-05" to "CE",
            "09-02" to "CE",
            "09-08" to "AS EX",
            "09-11" to "CT",
            "09-15" to "CB",
            "10-09" to "VC",
            "11-02" to "AN AR AS CN CM EX CL MD NC",
            "12-07" to "AN AR AS CB EX MC RI CL MD ML",
        ),
    ),
    AGE_2027(
        LocalDate.parse("2027-01-01"),
        LocalDate.parse("2026-11-14"),
        "BOE-A-2026-23826",
        "01-01 01-06 03-26 10-12 11-01 12-06 12-08",
        mapOf(
            "03-01" to "AN IB",
            "03-10" to "ML",
            "03-19" to "GA MD MC VC NC",
            "03-25" to "AN AR AS IB CN CB CM EX GA MC PV RI CL MD NC CE ML",
            "03-29" to "IB CT PV RI NC VC",
            "04-23" to "AR CL",
            "05-17" to "GA CE ML",
            "05-27" to "CM",
            "05-31" to "CM",
            "06-09" to "RI MC",
            "06-24" to "CT",
            "07-28" to "CB",
            "08-05" to "CE",
            "08-16" to "AN AR AS CN CL MD",
            "09-08" to "AS EX",
            "09-15" to "CB",
            "10-07" to "PV",
            "10-11" to "EX",
        ),
    );

    val year = firstDay.year
    private val national = nationalDates.split(' ').map { LocalDate.parse("$year-$it") }.toSet()
    private val regional = regionalDates.entries.associate { (day, places) ->
        LocalDate.parse("$year-$day") to places.split(' ').map { "ES-$it" }.toSet()
    }

    internal fun isHoliday(date: LocalDate, code: String): Boolean =
        date in national || code in regional[date].orEmpty()

    internal fun includesNationwideClosures(closures: Set<LocalDate>): Boolean = closures.containsAll(national)

    companion object {
        fun forYear(year: Int): AgeEdition? = entries.singleOrNull { it.year == year }
    }
}
