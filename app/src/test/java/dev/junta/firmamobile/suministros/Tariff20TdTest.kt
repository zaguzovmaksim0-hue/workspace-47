package dev.junta.firmamobile.suministros

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Tariff20TdTest {
    @Test
    fun allWallClockTransitionsIncludingTheLastNanosecond() {
        val weekday = LocalDate.of(2026, 1, 7)
        for (area in SupplyArea.entries) {
            val csv = when (area) {
                SupplyArea.CEUTA, SupplyArea.MELILLA -> "333333332221111222211112"
                else -> "333333332211112222111122"
            }
            csv.forEachIndexed { hour, digit ->
                val start = weekday.atTime(hour, 0).atZone(area.zone).toInstant()
                val expected = EnergyBand.valueOf("P" + digit)
                assertEquals(expected, Tariff20Td.at(start, area))
                assertEquals(expected, Tariff20Td.at(start.plusSeconds(3600).minusNanos(1), area))
            }
        }
        assertEquals(PowerBand.P1, EnergyBand.P1.power)
        assertEquals(PowerBand.P1, EnergyBand.P2.power)
        assertEquals(PowerBand.P2, EnergyBand.P3.power)
    }

    @Test
    fun territorySelectsLocalTimeNotTheDeviceZone() {
        val instant = Instant.parse("2026-07-01T08:30:00Z")
        assertEquals(EnergyBand.P1, Tariff20Td.at(instant, SupplyArea.PENINSULA_BALEARES))
        assertEquals(EnergyBand.P2, Tariff20Td.at(instant, SupplyArea.CANARIAS))
        assertEquals(EnergyBand.P2, Tariff20Td.at(instant, SupplyArea.CEUTA))
        assertEquals(ZoneId.of("Africa/Ceuta"), SupplyArea.MELILLA.zone)
    }

    @Test
    fun epiphanyAndFixedNationalDaysOnlyNotGoodFridayOrRegionalSubstitutions() {
        listOf("01-01", "01-06", "05-01", "10-12", "12-08", "12-25", "01-10", "01-11").forEach {
            assertEquals(EnergyBand.P3, noon("2026-" + it))
        }
        listOf("04-03", "04-06", "11-02", "12-07", "03-19").forEach {
            assertEquals(EnergyBand.P1, noon("2026-" + it))
        }
    }

    @Test
    fun anotherYearNeedsAnExplicitQualifiedCalendarAndItCannotChangeUnderfoot() {
        val start = Instant.parse("2027-01-05T11:00:00Z")
        val area = SupplyArea.PENINSULA_BALEARES
        assertThrows(IllegalArgumentException::class.java) { Tariff20Td.at(start, area) }
        val holidays = mutableSetOf(LocalDate.of(2027, 1, 5))
        val calendar = Tariff20Td(2027, holidays)
        holidays.clear()
        assertEquals(EnergyBand.P3, calendar.periodAt(start, area))
        assertEquals(EnergyBand.P3, calendar.periodAt(start.plusSeconds(86_400), area))
        assertEquals(EnergyBand.P1, calendar.periodAt(start.plusSeconds(172_800), area))
        assertThrows(IllegalArgumentException::class.java) { Tariff20Td(2026, setOf(LocalDate.of(2027, 1, 5))) }
    }

    @Test
    fun everyWeekendIncludingClockChangesIsOffPeak() {
        val random = Random(6002)
        for (area in SupplyArea.entries) {
            listOf("03-29", "10-25", "01-03", "12-26").forEach {
                val day = LocalDate.parse("2026-" + it)
                val first = day.atStartOfDay(area.zone).toEpochSecond()
                val next = day.plusDays(1).atStartOfDay(area.zone).toEpochSecond()
                repeat(80) {
                    val instant = Instant.ofEpochSecond(random.nextLong(first, next))
                    assertEquals(EnergyBand.P3, Tariff20Td.at(instant, area))
                }
            }
        }
    }

    private fun noon(date: String): EnergyBand {
        val area = SupplyArea.PENINSULA_BALEARES
        return Tariff20Td.at(LocalDate.parse(date).atTime(LocalTime.NOON).atZone(area.zone).toInstant(), area)
    }
}
