package dev.junta.firmamobile.habiles

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgeEditionTest {
    @Test
    fun eachYearIdentifiesItsActualPublicationAndCoverage() {
        val edition = AgeEdition.AGE_2026
        assertEquals("BOE-A-2025-23702", edition.boeId)
        assertEquals(date("2025-11-24"), edition.publishedOn)
        assertEquals(date("2026-01-01"), edition.firstDay)
        val following = AgeEdition.AGE_2027
        assertEquals("BOE-A-2026-23826", following.boeId)
        assertEquals(date("2026-11-14"), following.publishedOn)
        assertEquals(date("2027-01-01"), following.firstDay)
    }

    @Test
    fun announcedTerritoriesAndAllIndividualDatesMatchBothAnnualBoeAnnexes() {
        assertEquals(19, AgeArea.entries.map { it.regionCode }.toSet().size)
        assertEquals(27, AgeArea.entries.size)
        val first = date("2026-01-01")
        for (area in AgeArea.entries) {
            val expected = expectedHolidays(area)
            repeat(730) { day ->
                val at = first.plusDays(day.toLong())
                val closed = at.dayOfWeek >= DayOfWeek.SATURDAY || at in expected
                assertEquals("$at in $area", closed, area.isNonWorkingDay(at))
            }
        }
    }

    @Test
    fun easterMovesButTheSameAutonomyDoesNotAlwaysObserveTheSameMonday() {
        assertEquals(true, AgeArea.CASTILE_LA_MANCHA.isNonWorkingDay(date("2026-04-06")))
        assertEquals(false, AgeArea.CASTILE_LA_MANCHA.isNonWorkingDay(date("2027-03-29")))
        assertEquals(false, AgeArea.ARAN.isNonWorkingDay(date("2027-03-29")))
        assertEquals(true, AgeArea.CATALONIA_EXCEPT_ARAN.isNonWorkingDay(date("2027-03-29")))
        assertEquals(true, AgeArea.ARAN.isNonWorkingDay(date("2027-06-17")))
        assertEquals(false, AgeArea.CATALONIA_EXCEPT_ARAN.isNonWorkingDay(date("2027-06-17")))
    }

    @Test
    fun anUnknownTerritoryOrYearDoesNotSilentlyFallBackToMainlandDays() {
        assertNull(AgeArea.forUnambiguousRegion("ES-CN"))
        assertNull(AgeArea.forUnambiguousRegion("ES-CT"))
        assertNull(AgeArea.forUnambiguousRegion("ES"))
        assertNull(AgeArea.forUnambiguousRegion("ZZ"))
        assertEquals(AgeArea.MADRID, AgeArea.forUnambiguousRegion("ES-MD"))
        assertNull(AgeArea.ARAN.isNonWorkingDay(date("2028-01-01")))
        assertNull(AgeArea.CEUTA.isNonWorkingDay(date("2025-12-25")))
    }
}

internal fun expectedHolidays(area: AgeArea): Set<LocalDate> {
    val holidays = rows.filter { it.substring(5, 10) == area.regionCode }
        .flatMap { row -> row.substring(11).split(' ').map { date(row.take(4) + "-" + it) } }.toMutableSet()
    when (area) {
        AgeArea.ARAN -> {
            holidays.remove(date("2027-03-29"))
            holidays.add(date("2026-06-17"))
            holidays.add(date("2027-06-17"))
        }
        AgeArea.EL_HIERRO -> holidays.addBoth("09-24")
        AgeArea.FUERTEVENTURA -> holidays.addBoth("09-18", "09-17")
        AgeArea.GRAN_CANARIA -> holidays.addBoth("09-08")
        AgeArea.LA_GOMERA -> holidays.addBoth("10-05", "10-04")
        AgeArea.LA_PALMA -> holidays.addBoth("08-05")
        AgeArea.LANZAROTE, AgeArea.LA_GRACIOSA -> holidays.addBoth("09-15")
        AgeArea.TENERIFE -> holidays.addBoth("02-02")
        else -> Unit
    }
    return holidays
}

private fun MutableSet<LocalDate>.addBoth(first: String, second: String = first) {
    add(date("2026-$first"))
    add(date("2027-$second"))
}

// Transposed BOE-A-2025-23702 and BOE-A-2026-23826 fixtures: weekdays only, without local overlays.
private val rows = listOf(
    "2026 ES-AN 01-01 01-06 04-02 04-03 05-01 10-12 11-02 12-07 12-08 12-25",
    "2026 ES-AR 01-01 01-06 04-02 04-03 04-23 05-01 10-12 11-02 12-07 12-08 12-25",
    "2026 ES-AS 01-01 01-06 04-02 04-03 05-01 09-08 10-12 11-02 12-07 12-08 12-25",
    "2026 ES-IB 01-01 01-06 03-02 04-02 04-03 04-06 05-01 10-12 12-08 12-25",
    "2026 ES-CN 01-01 01-06 04-02 04-03 05-01 10-12 11-02 12-08 12-25",
    "2026 ES-CB 01-01 01-06 04-02 04-03 05-01 07-28 09-15 10-12 12-07 12-08 12-25",
    "2026 ES-CM 01-01 01-06 04-02 04-03 04-06 05-01 06-04 10-12 11-02 12-08 12-25",
    "2026 ES-CL 01-01 01-06 04-02 04-03 04-23 05-01 10-12 11-02 12-07 12-08 12-25",
    "2026 ES-CT 01-01 01-06 04-03 04-06 05-01 06-24 09-11 10-12 12-08 12-25",
    "2026 ES-EX 01-01 01-06 04-02 04-03 05-01 09-08 10-12 11-02 12-07 12-08 12-25",
    "2026 ES-GA 01-01 01-06 03-19 04-02 04-03 05-01 06-24 10-12 12-08 12-25",
    "2026 ES-MC 01-01 01-06 03-19 04-02 04-03 05-01 06-09 10-12 12-07 12-08 12-25",
    "2026 ES-PV 01-01 01-06 03-19 04-02 04-03 04-06 05-01 10-12 12-08 12-25",
    "2026 ES-RI 01-01 01-06 04-02 04-03 04-06 05-01 06-09 10-12 12-07 12-08 12-25",
    "2026 ES-MD 01-01 01-06 04-02 04-03 05-01 10-12 11-02 12-07 12-08 12-25",
    "2026 ES-NC 01-01 01-06 03-19 04-02 04-03 04-06 05-01 10-12 11-02 12-08 12-25",
    "2026 ES-CE 01-01 01-06 04-02 04-03 05-01 05-27 08-05 09-02 10-12 12-08 12-25",
    "2026 ES-ML 01-01 01-06 03-20 04-02 04-03 05-01 05-27 10-12 12-07 12-08 12-25",
    "2026 ES-VC 01-01 01-06 03-19 04-03 04-06 05-01 06-24 10-09 10-12 12-08 12-25",
    "2027 ES-AN 01-01 01-06 03-01 03-25 03-26 08-16 10-12 11-01 12-06 12-08",
    "2027 ES-AR 01-01 01-06 03-25 03-26 04-23 08-16 10-12 11-01 12-06 12-08",
    "2027 ES-AS 01-01 01-06 03-25 03-26 08-16 09-08 10-12 11-01 12-06 12-08",
    "2027 ES-IB 01-01 01-06 03-01 03-25 03-26 03-29 10-12 11-01 12-06 12-08",
    "2027 ES-CN 01-01 01-06 03-25 03-26 08-16 10-12 11-01 12-06 12-08",
    "2027 ES-CB 01-01 01-06 03-25 03-26 07-28 09-15 10-12 11-01 12-06 12-08",
    "2027 ES-CM 01-01 01-06 03-25 03-26 05-27 05-31 10-12 11-01 12-06 12-08",
    "2027 ES-CL 01-01 01-06 03-25 03-26 04-23 08-16 10-12 11-01 12-06 12-08",
    "2027 ES-CT 01-01 01-06 03-26 03-29 06-24 10-12 11-01 12-06 12-08",
    "2027 ES-EX 01-01 01-06 03-25 03-26 09-08 10-11 10-12 11-01 12-06 12-08",
    "2027 ES-GA 01-01 01-06 03-19 03-25 03-26 05-17 10-12 11-01 12-06 12-08",
    "2027 ES-MC 01-01 01-06 03-19 03-25 03-26 06-09 10-12 11-01 12-06 12-08",
    "2027 ES-PV 01-01 01-06 03-25 03-26 03-29 10-07 10-12 11-01 12-06 12-08",
    "2027 ES-RI 01-01 01-06 03-25 03-26 03-29 06-09 10-12 11-01 12-06 12-08",
    "2027 ES-MD 01-01 01-06 03-19 03-25 03-26 08-16 10-12 11-01 12-06 12-08",
    "2027 ES-NC 01-01 01-06 03-19 03-25 03-26 03-29 10-12 11-01 12-06 12-08",
    "2027 ES-CE 01-01 01-06 03-25 03-26 05-17 08-05 10-12 11-01 12-06 12-08",
    "2027 ES-ML 01-01 01-06 03-10 03-25 03-26 05-17 10-12 11-01 12-06 12-08",
    "2027 ES-VC 01-01 01-06 03-19 03-26 03-29 10-12 11-01 12-06 12-08",
)
