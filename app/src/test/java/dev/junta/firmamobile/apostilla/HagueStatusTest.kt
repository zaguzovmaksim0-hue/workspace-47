package dev.junta.firmamobile.apostilla

import java.time.LocalDate
import java.util.Locale
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class HagueStatusTest {
    private val today = LocalDate.of(2026, 12, 12)

    @Test
    fun spainResponsesMatterMoreThanTheGlobalListOrItsObjectionMarker() {
        listOf("in", "AL", "DZ", "VN", "CN", "BD", "RU", "UA", "GB", "US").forEach {
            assertEquals(it, HagueStatus.IN_FORCE, hagueStatusForSpain(it, today))
        }
        assertEquals(HagueStatus.SPAIN_OBJECTED, hagueStatusForSpain("XK", today))
        assertEquals(HagueStatus.NOT_YET_IN_FORCE, hagueStatusForSpain("TH", today))
        listOf("CU", "EG", "TM", "IR", "AE", "NG").forEach {
            assertEquals(it, HagueStatus.NON_PARTY, hagueStatusForSpain(it, today))
        }
    }

    @Test
    fun entryIntoForceIsInclusiveAndDependsOnPresentationNotAccession() {
        mapOf("DZ" to "2026-07-09", "VN" to "2026-09-11").forEach { (issuer, since) ->
            val firstDay = LocalDate.parse(since)
            assertEquals(HagueStatus.NOT_YET_IN_FORCE, hagueStatusForSpain(issuer, firstDay.minusDays(1)))
            assertEquals(HagueStatus.IN_FORCE, hagueStatusForSpain(issuer, firstDay))
        }
        assertEquals(HagueStatus.OUTSIDE_SNAPSHOT, hagueStatusForSpain("TH", LocalDate.of(2027, 2, 28)))
        assertEquals(HagueStatus.OUTSIDE_SNAPSHOT, hagueStatusForSpain("US", LocalDate.MIN))
    }

    @Test
    fun futureProjectionNeverConfirmsANewTreatyOrInventsHistory() {
        val mode = SnapshotMode.PROJECT_KNOWN_RULES
        val scheduled = LocalDate.of(2027, 2, 28)
        assertEquals(HagueStatus.NOT_YET_IN_FORCE, hagueStatusForSpain("TH", scheduled.minusDays(1), mode))
        assertEquals(HagueStatus.OUTSIDE_SNAPSHOT, hagueStatusForSpain("TH", scheduled, mode))
        assertEquals(HagueStatus.OUTSIDE_SNAPSHOT, hagueStatusForSpain("TH", scheduled.plusYears(1), mode))
        assertEquals(HagueStatus.OUTSIDE_SNAPSHOT, hagueStatusForSpain("US", LocalDate.of(2025, 12, 31), mode))
        for (first in 'A'..'Z') for (second in 'A'..'Z') {
            val code = "$first$second"
            if (code != "TH") {
                val projected = hagueStatusForSpain(code, scheduled.plusMonths(1), mode)
                assertEquals(code, hagueStatusForSpain(code, today), projected)
            }
        }
    }

    @Test
    fun issuerCodesNormaliseAsciiOnlyEvenInTurkishLocales() {
        assertEquals("IT", issuerCode("it"))
        assertEquals("IN", issuerCode("in"))
        assertEquals("", issuerCode("ıN"))
        assertEquals("", issuerCode("İT"))
    }

    @Test
    fun territoryAndMalformedCodesNeverFallThroughToDiplomaticLegalisation() {
        listOf("", "X", "ESP", "UK", "GI", "HK", "MO", "ZZ", "ıN", "ſE", "RUS", "FR\n", "🇫🇷", "ES").forEach {
            assertEquals(it, HagueStatus.UNKNOWN_ISSUER, hagueStatusForSpain(it, today))
        }
    }

    @Test
    fun everyAlphaPairClassifiesConsistentlyAcrossCaseAndAcrossTheTwoAccessions() {
        val rng = Random(835906L)
        val pairs = ('A'..'Z').flatMap { a -> ('A'..'Z').map { b -> "$a$b" } }
        repeat(48) {
            val day = LocalDate.of(2026, 1, 1).plusDays(rng.nextInt(365).toLong())
            val pending = 1 + listOf("2026-07-09", "2026-09-11").count { day < LocalDate.parse(it) }
            val counts = pairs.groupingBy { code ->
                val result = hagueStatusForSpain(code, day)
                assertEquals(code, result, hagueStatusForSpain(code.lowercase(Locale.ROOT), day))
                result
            }.eachCount()
            // 130 signatories less Spain itself and the non-operative relationship with Kosovo.
            assertEquals(128 - pending, counts[HagueStatus.IN_FORCE])
            assertEquals(pending, counts[HagueStatus.NOT_YET_IN_FORCE])
            assertEquals(1, counts[HagueStatus.SPAIN_OBJECTED])
            assertEquals(66, counts[HagueStatus.NON_PARTY])
            assertEquals(481, counts[HagueStatus.UNKNOWN_ISSUER])
        }
    }
}
