package dev.junta.firmamobile.habiles

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * [confirmedMunicipalClosures] is indexed by complete, explicitly verified years.
 * Missing year = unknown. Only supply an empty set for a year known to have no additional closures.
 */
class AgePlace(val area: AgeArea, confirmedMunicipalClosures: Map<Int, Set<LocalDate>> = emptyMap()) {
    private val local = snapshot(confirmedMunicipalClosures)

    internal fun isClosed(date: LocalDate): Boolean =
        area.isNonWorkingDay(date) == true || date in local[date.year].orEmpty()

    internal fun missingFrom(years: Set<Int>): Set<Int> = years - local.keys
}

sealed class DeadlineCalendar {
    /** Article 30.6: a closure on either side applies. Neither side is inferred from the other. */
    class Ordinary(val residence: AgePlace, val office: AgePlace) : DeadlineCalendar() {
        override fun isClosed(date: LocalDate): Boolean = residence.isClosed(date) || office.isClosed(date)
    }

    /**
     * Article 31.3: single calendar published by this registry, NOT a union with residence.
     * Supply complete annual weekday closure sets including national days, with weekends implicit.
     * No inference of the registry's calendar from the website, geographic area or system clock.
     */
    class ElectronicRegistry(publishedClosures: Map<Int, Set<LocalDate>>) : DeadlineCalendar() {
        private val years = snapshot(publishedClosures)

        init {
            years.forEach { (year, closures) ->
                require(AgeEdition.forYear(year)?.includesNationwideClosures(closures) == true)
            }
        }

        override fun isClosed(date: LocalDate): Boolean? =
            years[date.year]?.let { date.dayOfWeek >= DayOfWeek.SATURDAY || date in it }
    }

    internal abstract fun isClosed(date: LocalDate): Boolean?
}

private fun snapshot(byYear: Map<Int, Set<LocalDate>>): Map<Int, Set<LocalDate>> {
    require(byYear.size <= AgeEdition.entries.size)
    return byYear.mapValues { (year, days) ->
        require(AgeEdition.forYear(year) != null && days.size <= java.time.Year.of(year).length())
        days.toSet().also { dates -> require(dates.all { it.year == year }) }
    }
}
