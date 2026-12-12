package dev.junta.firmamobile.habiles

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Geography used by the Administración General del Estado (AGE) calendar, not a workplace timetable.
 * Codes follow the portal catalog. The two ambiguous regions also require the island or Aran choice.
 * Island dates and the Aran substitution are from notes 1 and 2 of both AGE resolutions.
 */
enum class AgeArea(
    val regionCode: String,
    extra2026: String? = null,
    extra2027: String? = extra2026,
) {
    ANDALUSIA("ES-AN"),
    ARAGON("ES-AR"),
    ASTURIAS("ES-AS"),
    BALEARIC_ISLANDS("ES-IB"),
    EL_HIERRO("ES-CN", "09-24"),
    FUERTEVENTURA("ES-CN", "09-18", "09-17"),
    GRAN_CANARIA("ES-CN", "09-08"),
    LA_GOMERA("ES-CN", "10-05", "10-04"),
    LA_PALMA("ES-CN", "08-05"),
    LANZAROTE("ES-CN", "09-15"),
    LA_GRACIOSA("ES-CN", "09-15"),
    TENERIFE("ES-CN", "02-02"),
    CANTABRIA("ES-CB"),
    CASTILE_AND_LEON("ES-CL"),
    CASTILE_LA_MANCHA("ES-CM"),
    CATALONIA_EXCEPT_ARAN("ES-CT"),
    ARAN("ES-CT", "06-17"),
    EXTREMADURA("ES-EX"),
    GALICIA("ES-GA"),
    MADRID("ES-MD"),
    MURCIA("ES-MC"),
    NAVARRE("ES-NC"),
    BASQUE_COUNTRY("ES-PV"),
    LA_RIOJA("ES-RI"),
    VALENCIAN_COMMUNITY("ES-VC"),
    CEUTA("ES-CE"),
    MELILLA("ES-ML");

    private val additionalDays = setOfNotNull(
        extra2026?.let { LocalDate.parse("2026-$it") },
        extra2027?.let { LocalDate.parse("2027-$it") },
    )

    /** National, regional and island/Aran days only. No municipal holidays. Null outside the editions. */
    fun isNonWorkingDay(date: LocalDate): Boolean? {
        val edition = AgeEdition.forYear(date.year) ?: return null
        return when {
            date.dayOfWeek >= DayOfWeek.SATURDAY -> true
            this == ARAN && date == ARAN_REPLACED_MONDAY -> false
            date in additionalDays -> true
            else -> edition.isHoliday(date, regionCode)
        }
    }

    companion object {
        private val ARAN_REPLACED_MONDAY = LocalDate.parse("2027-03-29")

        /** ES-CN and ES-CT have no safe default. */
        fun forUnambiguousRegion(code: String): AgeArea? = entries.singleOrNull { it.regionCode == code }
    }
}
