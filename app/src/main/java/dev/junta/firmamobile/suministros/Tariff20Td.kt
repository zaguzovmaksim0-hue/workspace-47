package dev.junta.firmamobile.suministros

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId

internal enum class SupplyArea(val zone: ZoneId) {
    PENINSULA_BALEARES(ZoneId.of("Europe/Madrid")),
    CANARIAS(ZoneId.of("Atlantic/Canary")),
    CEUTA(ZoneId.of("Africa/Ceuta")),
    MELILLA(ZoneId.of("Africa/Ceuta"))
}

internal enum class PowerBand { P1, P2 }
internal enum class EnergyBand(val power: PowerBand) { P1(PowerBand.P1), P2(PowerBand.P1), P3(PowerBand.P2) }

/**
 * CNMC Circular 3/2020 art. 7.3–4 (BOE-A-2020-1066). These are network tariff
 * periods, not a promise that a retailer or the hourly PVPC will price them that way.
 * Supply only fixed, non-substitutable national holidays for the given local year;
 * Jan 6 is included independently. No automatic extension into an unreviewed year.
 */
internal class Tariff20Td(private val year: Int, fixedNationalHolidays: Set<LocalDate>) {
    private val holidays: Set<LocalDate>

    init {
        require(fixedNationalHolidays.size <= MAX_HOLIDAYS)
        holidays = fixedNationalHolidays.toSet()
        require(holidays.all { it.year == year })
    }

    fun periodAt(instant: Instant, area: SupplyArea): EnergyBand {
        val local = instant.atZone(area.zone)
        val day = local.toLocalDate()
        require(day.year == year) { "Missing 2.0TD holiday calendar for supply year" }
        val shift = if (area == SupplyArea.CEUTA || area == SupplyArea.MELILLA) 1 else 0
        val peakHour = local.hour - shift
        return when {
            local.hour < OFF_PEAK_END || isOffPeakDay(day) -> EnergyBand.P3
            peakHour in MORNING || peakHour in EVENING -> EnergyBand.P1
            else -> EnergyBand.P2
        }
    }

    private fun isOffPeakDay(day: LocalDate): Boolean =
        day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY ||
            day in holidays || MonthDay.from(day) == epiphany

    companion object {
        private const val MAX_HOLIDAYS = 366
        private const val OFF_PEAK_END = 8
        private val MORNING = 10..13
        private val EVENING = 18..21
        private val epiphany = MonthDay.parse("--01-06")

        // BOE-A-2025-21667. Good Friday is movable. Regional days in lieu are not national fixed holidays.
        private const val YEAR = 2026
        private val calendar = Tariff20Td(
            YEAR,
            setOf("01-01", "05-01", "08-15", "10-12", "11-01", "12-06", "12-08", "12-25")
                .mapTo(mutableSetOf()) { LocalDate.parse("$YEAR-$it") }
        )

        fun at(instant: Instant, area: SupplyArea): EnergyBand = calendar.periodAt(instant, area)
    }
}
